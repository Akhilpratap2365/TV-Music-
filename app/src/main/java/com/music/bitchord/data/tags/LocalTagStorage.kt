package com.music.bitchord.data.tags

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.LocalFileOps
import com.music.bitchord.data.model.Song
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Resilient Android storage commit layer for audio tag & artwork edits.
 *
 * Handles every Android 10–16 storage path safely:
 * 1. Direct atomic file replace for app-owned files (`filesDir` / `externalFilesDir`),
 *    All-Files access, or API <= 29 writable files (never requires `MANAGE_EXTERNAL_STORAGE`
 *    when the app already owns the file).
 * 2. SAF document URI (`content://com.android.externalstorage.documents/...`) write with
 *    automatic fallback to `MediaStore.getMediaUri` bridge when an older SAF tree is read-only.
 * 3. MediaStore Scoped Storage write with 0-byte permission probe, API 30+ `createWriteRequest`,
 *    and API 29 `RecoverableSecurityException` support.
 * 4. Multi-mode `content://` commit (`ParcelFileDescriptor("rwt")` -> `"rw"` + `truncate` ->
 *    `openOutputStream("wt")` -> `"w"`) verifying exact byte count written before reporting success.
 */
internal object LocalTagStorage {

    private const val TAG = "BitChord"

    sealed class CommitResult {
        data class Committed(val lastModifiedMs: Long, val sizeBytes: Long) : CommitResult()
        data class NeedsWritePermission(val intentSender: IntentSender) : CommitResult()
        data class Failed(
            val reason: TagWriteFailureReason,
            val message: String,
            val canOfferAllFilesSettings: Boolean,
        ) : CommitResult()
    }

    sealed class ContentWriteOutcome {
        data class Ok(val bytesWritten: Long) : ContentWriteOutcome()
        data class SecurityDenied(val error: SecurityException) : ContentWriteOutcome()
        data class Failed(val error: Throwable) : ContentWriteOutcome()
    }

    fun rewriteAndCommit(
        context: Context,
        song: Song,
        extHint: String?,
        tags: EditableTags,
        afterSystemGrant: Boolean,
    ): CommitResult {
        val appContext = context.applicationContext
        val directFile = song.localPath?.let(::File)?.takeIf { it.exists() && it.isFile }
        val rawUri = song.localUri?.takeIf { it.startsWith("content://") }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val safUri = rawUri?.takeIf { !it.toString().startsWith("content://media/") }
        val mediaUri = resolveMediaStoreUriWithBridge(appContext, song, safUri)
        val canDirectFile = directFile != null && canAttemptDirectFileWrite(appContext, directFile)
        val canOfferAllFiles = !LocalFileOps.hasAllFilesAccess() && LocalFileOps.allFilesSettingsIntent(appContext) != null

        // Fast 0-byte permission probe on Android 11+ MediaStore before rewriting huge lossless files.
        if (!canDirectFile && !afterSystemGrant && safUri == null && mediaUri != null) {
            val probe = probeWritable(appContext, mediaUri)
            if (probe is ContentWriteOutcome.SecurityDenied) {
                val sender = buildPermissionSender(appContext, mediaUri, probe.error)
                if (sender != null) return CommitResult.NeedsWritePermission(sender)
            }
        }

        val tmpIn = if (directFile != null && directFile.canRead()) {
            null
        } else {
            val srcUri = rawUri ?: mediaUri ?: return CommitResult.Failed(
                reason = TagWriteFailureReason.IO_ERROR,
                message = "Source audio file is not readable",
                canOfferAllFilesSettings = canOfferAllFiles,
            )
            val staged = File.createTempFile("rechord-tag-in-", ".${extHint ?: "bin"}", appContext.cacheDir)
            val copied = runCatching {
                appContext.contentResolver.openInputStream(srcUri)?.use { input ->
                    FileOutputStream(staged).use { output -> input.copyTo(output, TagCodecLimits.COPY_BUFFER_BYTES) }
                }
            }.getOrNull()
            if (copied == null || staged.length() <= 0L) {
                runCatching { staged.delete() }
                return CommitResult.Failed(
                    reason = TagWriteFailureReason.IO_ERROR,
                    message = "Could not read audio file for tag edit",
                    canOfferAllFilesSettings = canOfferAllFiles,
                )
            }
            staged
        }

        val inputFile = tmpIn ?: directFile!!
        val codec = AudioTagCodecRegistry.resolve(inputFile, extHint)
        if (codec == null) {
            tmpIn?.let { runCatching { it.delete() } }
            return CommitResult.Failed(
                reason = TagWriteFailureReason.UNSUPPORTED_LAYOUT,
                message = "Unsupported audio container for tag editing",
                canOfferAllFilesSettings = false,
            )
        }

        // Prefer staging in the target folder for atomic same-FS rename when direct file write is allowed.
        val sameDirTmp = if (canDirectFile && directFile?.parentFile?.canWrite() == true) {
            File(directFile.parentFile, ".${directFile.name}.rechord.${System.nanoTime()}.tmp")
        } else {
            null
        }
        val tmpOut = sameDirTmp ?: File.createTempFile("rechord-tag-out-", ".${extHint ?: "bin"}", appContext.cacheDir)

        try {
            val rewritten = runCatching { codec.rewrite(inputFile, tmpOut, tags) }
                .onFailure { Log.w(TAG, "tag codec ${codec.name} failed for ${song.title}: ${it.message}") }
                .getOrDefault(false)
            val inputLen = inputFile.length()
            val outLen = tmpOut.length()
            // Defense-in-depth: tag rewrites only alter the metadata region (bounded by MAX_METADATA_BYTES),
            // never audio payload. Reject unexpected drastic shrinkage before touching the destination file.
            val suspiciousShrink = inputLen > TagCodecLimits.MAX_METADATA_BYTES.toLong() &&
                outLen < inputLen - TagCodecLimits.MAX_METADATA_BYTES.toLong()
            if (!rewritten || !tmpOut.exists() || outLen <= 0L || suspiciousShrink) {
                Log.w(TAG, "tag codec ${codec.name} rejected layout for ${song.localPath ?: song.localUri} (in=$inputLen out=$outLen)")
                return CommitResult.Failed(
                    reason = TagWriteFailureReason.UNSUPPORTED_LAYOUT,
                    message = "Container layout cannot be rewritten safely (${codec.name})",
                    canOfferAllFilesSettings = false,
                )
            }

            // Prepare a rollback backup lazily before any non-atomic in-place overwrite.
            var backupFile: File? = tmpIn
            fun ensureBackup(): File? {
                backupFile?.takeIf { it.exists() && it.length() == inputLen }?.let { return it }
                return runCatching {
                    val bak = File.createTempFile("rechord-tag-bak-", ".${extHint ?: "bin"}", appContext.cacheDir)
                    FileInputStream(inputFile).use { src ->
                        FileOutputStream(bak).use { dst -> src.copyTo(dst, TagCodecLimits.COPY_BUFFER_BYTES) }
                    }
                    bak.also { backupFile = it }
                }.getOrNull()
            }

            try {
                // 1. Direct atomic file replace when writable (app-owned, All-Files, or API <= 29).
                if (canDirectFile && directFile != null) {
                    if (replaceDirectFile(tmpOut, directFile, ::ensureBackup)) {
                        MediaScannerConnection.scanFile(appContext, arrayOf(directFile.path), null, null)
                        val mtime = directFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                        return CommitResult.Committed(lastModifiedMs = mtime, sizeBytes = directFile.length())
                    }
                    Log.w(TAG, "direct file replace failed for ${directFile.path}; trying content URI fallback")
                }

                var sawPermissionError = false

                // 2. SAF document URI write (when the user granted a writable document tree).
                if (safUri != null) {
                    when (val outcome = writeTempToContentUri(appContext, safUri, tmpOut, backup = ensureBackup())) {
                        is ContentWriteOutcome.Ok -> {
                            if (directFile != null) {
                                MediaScannerConnection.scanFile(appContext, arrayOf(directFile.path), null, null)
                            }
                            val mtime = directFile?.lastModified()?.takeIf { it > 0L }
                                ?: com.music.bitchord.data.LocalSafSupport.queryDocumentLastModified(appContext, safUri)
                                ?: System.currentTimeMillis()
                            return CommitResult.Committed(lastModifiedMs = mtime, sizeBytes = outcome.bytesWritten)
                        }
                        is ContentWriteOutcome.SecurityDenied -> {
                            sawPermissionError = true
                            Log.w(TAG, "SAF write denied for $safUri; trying MediaStore bridge: ${outcome.error.message}")
                        }
                        is ContentWriteOutcome.Failed -> {
                            Log.w(TAG, "SAF write failed for $safUri: ${outcome.error.message}")
                        }
                    }
                }

                // 3. MediaStore Scoped Storage write (also acts as bridge for read-only SAF trees).
                if (mediaUri != null) {
                    when (val outcome = writeTempToContentUri(appContext, mediaUri, tmpOut, backup = ensureBackup())) {
                        is ContentWriteOutcome.Ok -> {
                            if (directFile != null) {
                                MediaScannerConnection.scanFile(appContext, arrayOf(directFile.path), null, null)
                            }
                            val mtime = directFile?.lastModified()?.takeIf { it > 0L } ?: System.currentTimeMillis()
                            return CommitResult.Committed(lastModifiedMs = mtime, sizeBytes = outcome.bytesWritten)
                        }
                        is ContentWriteOutcome.SecurityDenied -> {
                            sawPermissionError = true
                            if (!afterSystemGrant) {
                                val sender = buildPermissionSender(appContext, mediaUri, outcome.error)
                                if (sender != null) return CommitResult.NeedsWritePermission(sender)
                            }
                            Log.w(TAG, "MediaStore write denied for $mediaUri (afterGrant=$afterSystemGrant): ${outcome.error.message}")
                        }
                        is ContentWriteOutcome.Failed -> {
                            Log.w(TAG, "MediaStore write failed for $mediaUri: ${outcome.error.message}")
                        }
                    }
                }

                return CommitResult.Failed(
                    reason = if (sawPermissionError) TagWriteFailureReason.PERMISSION_DENIED else TagWriteFailureReason.READ_ONLY_STORAGE,
                    message = if (sawPermissionError) {
                        "Storage write permission is required to modify this file"
                    } else {
                        "File storage is read-only or unavailable for direct writing"
                    },
                    canOfferAllFilesSettings = canOfferAllFiles,
                )
            } finally {
                backupFile?.takeIf { it !== tmpIn }?.let { runCatching { it.delete() } }
            }
        } finally {
            tmpIn?.let { runCatching { it.delete() } }
            runCatching { tmpOut.delete() }
        }
    }

    /**
     * Commits [tmpOut] to [uri] via Android `ContentResolver` with resilient OEM fallbacks:
     * `"rwt"` ParcelFileDescriptor -> `"rw"` + explicit `truncate(expectedLen)` -> `"wt"` stream -> `"w"` stream.
     * Propagates `SecurityException` immediately so callers can launch `MediaStore.createWriteRequest`.
     */
    fun writeTempToContentUri(
        context: Context,
        uri: Uri,
        tmpOut: File,
        backup: File? = null,
    ): ContentWriteOutcome {
        val expectedBytes = tmpOut.length()
        if (expectedBytes <= 0L) return ContentWriteOutcome.Failed(IllegalArgumentException("Empty staged tag file"))
        val resolver = context.contentResolver
        var destinationTouched = false

        // Attempt 1: ParcelFileDescriptor "rwt" (truncates atomically on FUSE/SAF and supports fsync).
        try {
            resolver.openFileDescriptor(uri, "rwt")?.use { pfd ->
                destinationTouched = true
                FileOutputStream(pfd.fileDescriptor).use { fos ->
                    runCatching { fos.channel.truncate(0L) }
                    val written = copyFileToStream(tmpOut, fos)
                    fos.flush()
                    runCatching { pfd.fileDescriptor.sync() }
                    if (written == expectedBytes) return ContentWriteOutcome.Ok(written)
                    throw IllegalStateException("Short write ($written != $expectedBytes)")
                }
            }
        } catch (sec: SecurityException) {
            return ContentWriteOutcome.SecurityDenied(sec)
        } catch (_: Throwable) {
            // Fall through to "rw" / stream modes for OEM providers that reject "rwt".
        }

        // Attempt 2: ParcelFileDescriptor "rw" with explicit seek(0) + copy + mandatory truncate(expectedBytes).
        try {
            resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                destinationTouched = true
                FileOutputStream(pfd.fileDescriptor).use { fos ->
                    fos.channel.position(0L)
                    val written = copyFileToStream(tmpOut, fos)
                    fos.flush()
                    fos.channel.truncate(written)
                    runCatching { pfd.fileDescriptor.sync() }
                    if (written == expectedBytes) return ContentWriteOutcome.Ok(written)
                    throw IllegalStateException("Short write ($written != $expectedBytes)")
                }
            }
        } catch (sec: SecurityException) {
            return ContentWriteOutcome.SecurityDenied(sec)
        } catch (_: Throwable) {
            // Fall through to truncating OutputStream mode.
        }

        // Attempt 3: truncating openOutputStream("wt"). Never fall back to non-truncating "w",
        // which leaves stale trailing bytes / old APEv2 trailers when a rewritten file shrinks.
        var lastError: Throwable? = null
        try {
            val out = resolver.openOutputStream(uri, "wt")
            if (out != null) {
                destinationTouched = true
                out.use { stream ->
                    val written = copyFileToStream(tmpOut, stream)
                    stream.flush()
                    if (written == expectedBytes) return ContentWriteOutcome.Ok(written)
                    lastError = IllegalStateException("Short write ($written != $expectedBytes)")
                }
            }
        } catch (sec: SecurityException) {
            return ContentWriteOutcome.SecurityDenied(sec)
        } catch (t: Throwable) {
            lastError = t
        }

        // If any mode opened/truncated the destination before failing, restore original bytes from backup.
        if (destinationTouched && backup != null && backup.exists() && backup.length() > 0L) {
            restoreContentUriFromBackup(context, uri, backup)
        }
        return ContentWriteOutcome.Failed(lastError ?: IllegalStateException("Could not open $uri for writing"))
    }

    private fun restoreContentUriFromBackup(context: Context, uri: Uri, backup: File) {
        val resolver = context.contentResolver
        val expectedBytes = backup.length()
        if (expectedBytes <= 0L) return

        // Try each mode independently so an OEM throwing on "rwt" still falls through to "rw"/"wt".
        val restoredRwt = runCatching {
            resolver.openFileDescriptor(uri, "rwt")?.use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { fos ->
                    runCatching { fos.channel.truncate(0L) }
                    val written = copyFileToStream(backup, fos)
                    fos.flush()
                    runCatching { pfd.fileDescriptor.sync() }
                    written == expectedBytes
                }
            } ?: false
        }.getOrDefault(false)
        if (restoredRwt) return

        val restoredRw = runCatching {
            resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { fos ->
                    fos.channel.position(0L)
                    val written = copyFileToStream(backup, fos)
                    fos.flush()
                    fos.channel.truncate(written)
                    runCatching { pfd.fileDescriptor.sync() }
                    written == expectedBytes
                }
            } ?: false
        }.getOrDefault(false)
        if (restoredRw) return

        runCatching {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                val written = copyFileToStream(backup, out)
                out.flush()
                if (written != expectedBytes) error("Short rollback ($written != $expectedBytes)")
            } ?: error("Could not open $uri for rollback")
        }.onFailure {
            Log.w(TAG, "rollback restore failed for $uri: ${it.message}")
        }
    }

    private fun probeWritable(context: Context, uri: Uri): ContentWriteOutcome {
        return try {
            // "rw" checks write permission without truncating any bytes.
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
            if (pfd != null) {
                pfd.close()
                ContentWriteOutcome.Ok(0L)
            } else {
                ContentWriteOutcome.Failed(IllegalStateException("Null descriptor"))
            }
        } catch (sec: SecurityException) {
            ContentWriteOutcome.SecurityDenied(sec)
        } catch (t: Throwable) {
            ContentWriteOutcome.Failed(t)
        }
    }

    private fun buildPermissionSender(
        context: Context,
        mediaUri: Uri,
        securityError: SecurityException,
    ): IntentSender? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            LocalFileOps.createWriteRequestIntent(context, mediaUri)?.let { return it.intentSender }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && securityError is RecoverableSecurityException) {
            return securityError.userAction.actionIntent.intentSender
        }
        return null
    }

    private fun resolveMediaStoreUriWithBridge(context: Context, song: Song, safUri: Uri?): Uri? {
        LocalFileOps.resolveMediaStoreUri(context, song)?.let { return it }
        if (safUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStore.getMediaUri(context, safUri) }.getOrNull()?.let { return it }
        }
        return null
    }

    /**
     * Returns true when editing [song] on disk would trigger Android's per-file Scoped Storage
     * write prompt because All Files access is not granted and this app does not own the file.
     * Must be called off the main thread.
     */
    fun needsAllFilesAccessForEdit(context: Context, song: Song): Boolean {
        if (!com.music.bitchord.data.LocalTagWriter.supportsDirectFileWrite(song)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        if (LocalFileOps.hasAllFilesAccess()) return false
        val appContext = context.applicationContext
        if (LocalFileOps.allFilesSettingsIntent(appContext) == null) return false
        val file = song.localPath?.let(::File)
        if (file != null && isAppOwnedFile(appContext, file) && file.canWrite()) return false
        val safUri = song.localUri
            ?.takeIf { com.music.bitchord.data.LocalSafSupport.isSafDocumentUri(it) }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (safUri != null && com.music.bitchord.data.LocalSafSupport.hasWritableSafGrantFor(appContext, safUri)) {
            return false
        }
        val mediaUri = LocalFileOps.resolveMediaStoreUri(appContext, song)
        if (mediaUri != null && isOwnedByThisApp(appContext, mediaUri)) return false
        return true
    }

    private fun isOwnedByThisApp(context: Context, mediaUri: Uri): Boolean = runCatching {
        context.contentResolver.query(
            mediaUri,
            arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == context.packageName
        } ?: false
    }.getOrDefault(false)

    private fun canAttemptDirectFileWrite(context: Context, file: File): Boolean {
        if (isAppOwnedFile(context, file) && file.canWrite()) return true
        if (LocalFileOps.hasAllFilesAccess() && file.canWrite()) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && file.canWrite()) return true
        return false
    }

    private fun isAppOwnedFile(context: Context, file: File): Boolean {
        val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return false
        val roots = buildList {
            runCatching { context.filesDir.canonicalPath }.getOrNull()?.let(::add)
            runCatching { context.cacheDir.canonicalPath }.getOrNull()?.let(::add)
            context.getExternalFilesDirs(null).forEach { dir ->
                dir?.let { runCatching { it.canonicalPath }.getOrNull() }?.let(::add)
            }
        }
        return roots.any { root -> canonical == root || canonical.startsWith("$root${File.separator}") }
    }

    /**
     * Puts [tmp] in [target]'s place without truncating [target] before a complete copy of
     * the new bytes exists.
     *
     * A same-directory rename is atomic. Where the storage refuses it — SD cards and Android
     * FUSE file systems can refuse rename — the bytes are staged to a hidden `.part` file in
     * the same directory and flushed, then that complete copy is renamed into place. If the
     * storage refuses that rename too, the complete copy is written through as a last resort;
     * an interrupted last write keeps the staged `.part` copy and restores [target] from its
     * backup so neither version is lost.
     */
    internal fun replaceDirectFile(
        tmp: File,
        target: File,
        ensureBackup: () -> File?,
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
        copy: (File, File) -> Unit = { from, to -> copyFileAndSync(from, to) },
    ): Boolean {
        val expectedBytes = tmp.length()
        if (expectedBytes <= 0L) return false
        if (tmp.parentFile == target.parentFile && rename(tmp, target)) {
            return target.length() == expectedBytes
        }
        val parent = target.parentFile ?: return false
        val staged = File(parent, ".${target.name}.rechord.part")
        val stagedOk = try {
            copy(tmp, staged)
            true
        } catch (e: Exception) {
            Log.w(TAG, "staging direct write failed for ${target.path}: ${e.message}")
            runCatching { staged.delete() }
            false
        }
        if (!stagedOk) return false

        if (rename(staged, target)) {
            runCatching { tmp.delete() }
            return target.length() == expectedBytes
        }

        // The storage refused even the staged rename: write the complete copy through, keeping
        // the staged copy if this last write is cut off, and restore the backup on failure.
        val backup = ensureBackup()
        return try {
            copy(staged, target)
            if (target.length() != expectedBytes) {
                throw IllegalStateException("Short direct write (${target.length()} != $expectedBytes)")
            }
            runCatching { staged.delete() }
            runCatching { tmp.delete() }
            true
        } catch (e: Exception) {
            Log.w(TAG, "in-place file copy failed for ${target.path}: ${e.message}")
            if (backup != null && backup.exists() && backup.length() > 0L) {
                runCatching { copyFileAndSync(backup, target) }
                    .onFailure { Log.w(TAG, "direct rollback failed for ${target.path}: ${it.message}") }
            }
            runCatching { tmp.delete() }
            false
        }
    }

    private fun copyFileAndSync(source: File, target: File) {
        val expectedBytes = source.length()
        FileOutputStream(target, false).use { fos ->
            val written = copyFileToStream(source, fos)
            fos.flush()
            runCatching { fos.fd.sync() }
            if (written != expectedBytes) {
                throw IllegalStateException("Short direct write ($written != $expectedBytes)")
            }
        }
    }

    private fun copyFileToStream(source: File, out: java.io.OutputStream): Long {
        var total = 0L
        val buf = ByteArray(TagCodecLimits.COPY_BUFFER_BYTES)
        FileInputStream(source).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
        }
        return total
    }
}
