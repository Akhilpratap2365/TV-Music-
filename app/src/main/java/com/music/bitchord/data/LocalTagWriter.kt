package com.music.bitchord.data

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LocalTagOverride
import com.music.bitchord.data.tags.AudioTagCodecRegistry
import com.music.bitchord.data.tags.CoverArtSpec
import com.music.bitchord.data.tags.FlacTagCodec
import com.music.bitchord.data.tags.Id3TagCodec
import com.music.bitchord.data.tags.LocalTagStorage
import com.music.bitchord.data.tags.Mp4StreamingTagCodec
import com.music.bitchord.data.tags.TagSaveResult
import com.music.bitchord.data.tags.TagWriteFailureReason
import com.music.bitchord.download.Downloads
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Single write owner for local audio tag & artwork edits.
 *
 * Delegates container tag rewriting to pure-Kotlin streaming codecs in `data.tags.*`
 * (covering FLAC, MP3, MP4/M4A/ALAC/M4B, AAC, Ogg Vorbis/Opus, WAV, AIFF, DSF, DFF,
 * WavPack, Monkey's Audio, and WebM/MKA) and Android storage commits to [LocalTagStorage].
 *
 * Never silently hides a failed file write behind an app-only save: file-backed tracks either
 * update the file on disk or report an explicit permission/error result so the UI can recover
 * honestly. Split `.cue` tracks remain explicitly app-only to protect shared container files.
 */
object LocalTagWriter {

    typealias EditableTags = com.music.bitchord.data.tags.EditableTags
    typealias SaveResult = TagSaveResult

    sealed class BatchArtworkResult {
        data class Saved(
            val updatedSongs: List<Song>,
            val embeddedCount: Int,
            val appOnlyCount: Int,
        ) : BatchArtworkResult()
        data class NeedsWritePermission(val mediaUris: List<Uri>) : BatchArtworkResult()
        data class Error(val message: String) : BatchArtworkResult()
    }

    private val ARTWORK_EMBED_EXTS = setOf("flac", "mp3", "m4a", "mp4")
    private const val MAX_TAG_REGION_BYTES = 24 * 1024 * 1024

    /** True when [song] is a standalone audio file in a container that supports embedded tag writing. */
    fun supportsDirectFileWrite(song: Song): Boolean {
        if (song.clipStartMs != null) return false
        return AudioTagCodecRegistry.supportsExtension(songExtension(song))
    }

    fun songExtension(song: Song): String? =
        song.localPath?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
            ?: song.localUri?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotBlank() && it.length <= 6 && '/' !in it }
            ?: song.localFormat?.lowercase(Locale.ROOT)?.let { fmt ->
                val mapped = if (fmt == "alac") "m4a" else fmt
                mapped.takeIf { AudioTagCodecRegistry.supportsExtension(it) }
            }

    private fun buildUpdatedSong(song: Song, tags: EditableTags): Song = song.copy(
        title = tags.title.trim().ifBlank { song.title },
        artist = tags.artist.trim().ifBlank { "Unknown Artist" },
        albumName = tags.album.trim().ifBlank { null },
        localAlbumArtist = tags.albumArtist.trim().ifBlank { null },
        trackNumber = tags.trackNumber,
        localDiscNumber = tags.discNumber,
        localGenre = tags.genre.trim().ifBlank { null },
        localYear = FastAudioTagReader.parseYear(tags.year),
    )

    suspend fun saveTags(
        context: Context,
        song: Song,
        tags: EditableTags,
        afterSystemGrant: Boolean = false,
    ): SaveResult = withContext(Dispatchers.IO) {
        val updatedSong = buildUpdatedSong(song, tags)

        // Split .cue tracks share one physical image file; never clobber sibling tracks on disk.
        if (song.clipStartMs != null || !supportsDirectFileWrite(song)) {
            return@withContext saveAppOnlyInternal(context, updatedSong, tags, reason = null)
        }

        val ext = songExtension(song)
        when (val commit = LocalTagStorage.rewriteAndCommit(context, song, ext, tags, afterSystemGrant)) {
            is LocalTagStorage.CommitResult.Committed -> {
                val synced = updatedSong.copy(
                    localFileSizeBytes = commit.sizeBytes.takeIf { it > 0L } ?: updatedSong.localFileSizeBytes,
                    localDateModifiedSeconds = (commit.lastModifiedMs / 1_000L).takeIf { it > 0L }
                        ?: updatedSong.localDateModifiedSeconds,
                )
                // File on disk is already updated; never let UI teardown/rotation cancel index & metadata sync.
                withContext(NonCancellable) {
                    val key = synced.localUri ?: synced.videoId
                    clearTextOverridesPreservingArtwork(key, synced.videoId)
                    LocalLibraryIndex.updateSongInPlace(
                        context = context,
                        updated = synced,
                        newLastModifiedMs = commit.lastModifiedMs,
                        newSizeBytes = commit.sizeBytes,
                    )
                    Downloads.updateSavedSongMetadata(synced)
                    OfflinePlaylists.updateSongMetadata(synced)
                }
                TagSaveResult.SavedToFile(synced)
            }
            is LocalTagStorage.CommitResult.NeedsWritePermission -> {
                TagSaveResult.NeedsWritePermission(commit.intentSender)
            }
            is LocalTagStorage.CommitResult.Failed -> {
                TagSaveResult.Error(
                    message = commit.message,
                    reason = commit.reason,
                    canOfferAllFilesSettings = commit.canOfferAllFilesSettings,
                    canOfferAppOnlyFallback = true,
                )
            }
        }
    }

    /** Explicit app-only save used for split `.cue` tracks or when the user chooses app-only fallback. */
    suspend fun saveTagsAppOnly(
        context: Context,
        song: Song,
        tags: EditableTags,
        reason: TagWriteFailureReason? = null,
    ): TagSaveResult.SavedAppOnly = withContext(Dispatchers.IO) {
        saveAppOnlyInternal(context, buildUpdatedSong(song, tags), tags, reason)
    }

    private suspend fun saveAppOnlyInternal(
        context: Context,
        updatedSong: Song,
        tags: EditableTags,
        reason: TagWriteFailureReason?,
    ): TagSaveResult.SavedAppOnly {
        val key = if (updatedSong.clipStartMs != null) updatedSong.videoId else (updatedSong.localUri ?: updatedSong.videoId)
        val existing = AppSettings.localMusicTagOverrides.value[key]
            ?: AppSettings.localMusicTagOverrides.value[updatedSong.videoId]
        val cleared = buildSet {
            if (updatedSong.albumName == null) add(LocalTagOverride.FIELD_ALBUM)
            if (updatedSong.localAlbumArtist == null) add(LocalTagOverride.FIELD_ALBUM_ARTIST)
            if (updatedSong.trackNumber == null) add(LocalTagOverride.FIELD_TRACK_NUMBER)
            if (updatedSong.localDiscNumber == null) add(LocalTagOverride.FIELD_DISC_NUMBER)
            if (updatedSong.localGenre == null) add(LocalTagOverride.FIELD_GENRE)
            if (updatedSong.localYear == null) add(LocalTagOverride.FIELD_YEAR)
        }
        AppSettings.setLocalTagOverride(
            key,
            LocalTagOverride(
                title = updatedSong.title,
                artist = updatedSong.artist,
                albumName = updatedSong.albumName,
                albumArtist = updatedSong.localAlbumArtist,
                trackNumber = tags.trackNumber,
                discNumber = tags.discNumber,
                genre = updatedSong.localGenre,
                year = updatedSong.localYear,
                customArtworkPath = existing?.customArtworkPath,
                preferEmbeddedCover = existing?.preferEmbeddedCover == true,
                clearedFields = cleared,
            ),
        )
        LocalLibraryIndex.updateSongInPlace(context, updatedSong)
        Downloads.updateSavedSongMetadata(updatedSong)
        OfflinePlaylists.updateSongMetadata(updatedSong)
        return TagSaveResult.SavedAppOnly(updatedSong, reason)
    }

    private fun clearTextOverridesPreservingArtwork(vararg keys: String) {
        val current = AppSettings.localMusicTagOverrides.value
        val existingArt = keys.firstNotNullOfOrNull { current[it] }
            ?.takeIf { !it.customArtworkPath.isNullOrBlank() || it.preferEmbeddedCover }
        AppSettings.removeLocalTagOverrides(keys.toList())
        if (existingArt != null) {
            AppSettings.setLocalTagOverride(
                keys.first(),
                LocalTagOverride(
                    customArtworkPath = existingArt.customArtworkPath,
                    preferEmbeddedCover = existingArt.preferEmbeddedCover,
                ),
            )
        }
    }

    // ── Legacy / Test Delegation Entry Points ─────────────────────────────

    internal fun rewriteFlacStream(input: InputStream, output: OutputStream, tags: EditableTags): Boolean =
        FlacTagCodec.rewriteStream(input, output, tags)

    internal fun rewriteMp3Stream(input: InputStream, output: OutputStream, tags: EditableTags): Boolean =
        Id3TagCodec.rewriteStream(input, output, tags)

    // ── Artwork-only batch embedding & app-only fallback ──────────────────

    fun hasCustomArtworkOverride(song: Song): Boolean {
        val overrides = AppSettings.localMusicTagOverrides.value
        val key = if (song.clipStartMs != null) song.videoId else (song.localUri ?: song.videoId)
        val ov = overrides[key] ?: overrides[song.videoId] ?: return false
        return !ov.customArtworkPath.isNullOrBlank()
    }

    suspend fun clearCustomArtworkOverrides(
        context: Context,
        songs: List<Song>,
    ): BatchArtworkResult = withContext(Dispatchers.IO) {
        if (songs.isEmpty()) return@withContext BatchArtworkResult.Saved(emptyList(), 0, 0)
        val appContext = context.applicationContext
        val updatedList = ArrayList<Song>(songs.size)
        val staleUrls = HashSet<String>()
        for (song in songs) {
            song.thumbnailUrl?.let(staleUrls::add)
            song.localAlbumArtwork?.let(staleUrls::add)
            val key = if (song.clipStartMs != null) song.videoId else (song.localUri ?: song.videoId)
            val existing = AppSettings.localMusicTagOverrides.value[key]
                ?: AppSettings.localMusicTagOverrides.value[song.videoId]
            val oldCustomPath = existing?.customArtworkPath
            val merged = (existing ?: LocalTagOverride()).copy(customArtworkPath = null)
            if (isEmptyOverride(merged)) {
                AppSettings.removeLocalTagOverrides(listOf(key, song.videoId))
            } else {
                AppSettings.setLocalTagOverride(key, merged)
            }
            deleteCustomFileIfUnused(oldCustomPath, excludeKey = key)
            val file = song.localPath?.let(::File)?.takeIf { it.exists() && it.isFile }
            val decorated = decorateAfterArtworkChange(
                song = song,
                modifiedMs = file?.lastModified()?.takeIf { it > 0L } ?: System.currentTimeMillis(),
                sizeBytes = file?.length() ?: (song.localFileSizeBytes ?: 0L),
                preferEmbedded = merged.preferEmbeddedCover,
            )
            decorated.thumbnailUrl?.let(staleUrls::add)
            decorated.localAlbumArtwork?.let(staleUrls::add)
            updatedList.add(decorated)
        }
        withContext(NonCancellable) {
            LocalArtwork.invalidateCoversFor(appContext, staleUrls)
            LocalLibraryIndex.updateSongsInPlace(appContext, updatedList)
            Downloads.updateSavedSongsMetadata(updatedList, includeArtwork = true)
            OfflinePlaylists.updateSongsMetadata(updatedList, includeArtwork = true)
            LocalGroups.clearCaches()
        }
        BatchArtworkResult.Saved(updatedSongs = updatedList, embeddedCount = 0, appOnlyCount = updatedList.size)
    }

    suspend fun saveArtworkBatch(
        context: Context,
        songs: List<Song>,
        jpeg: NormalizedJpeg,
        afterSystemGrant: Boolean = false,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BatchArtworkResult = withContext(Dispatchers.IO) {
        if (songs.isEmpty()) return@withContext BatchArtworkResult.Saved(emptyList(), 0, 0)
        val appContext = context.applicationContext

        if (!afterSystemGrant && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            !LocalFileOps.hasAllFilesAccess()
        ) {
            val needUris = songs.mapNotNull { song ->
                val ext = songExtension(song)
                val directSupported = song.clipStartMs == null && ext in ARTWORK_EMBED_EXTS
                val isSaf = LocalSafSupport.isSafDocumentUri(song.localUri)
                if (!directSupported || isSaf) null else LocalFileOps.resolveMediaStoreUri(appContext, song)
            }.distinct()
            if (needUris.isNotEmpty()) {
                return@withContext BatchArtworkResult.NeedsWritePermission(needUris)
            }
        }

        val updatedList = ArrayList<Song>(songs.size)
        val modifiedByKey = HashMap<String, Long>(songs.size)
        val sizeByKey = HashMap<String, Long>(songs.size)
        val scanPaths = ArrayList<String>()
        val staleUrls = HashSet<String>()
        var embeddedCount = 0
        var appOnlyCount = 0

        var sharedCustomPath: String? = null
        fun ensureCustomArtFile(): String? {
            sharedCustomPath?.let { return it }
            val dir = File(appContext.filesDir, "custom_art").apply { mkdirs() }
            val digest = MessageDigest.getInstance("SHA-256").digest(jpeg.bytes)
                .take(12).joinToString("") { "%02x".format(it) }
            val out = File(dir, "art_${digest}_${System.currentTimeMillis()}.jpg")
            return runCatching {
                out.writeBytes(jpeg.bytes)
                out.absolutePath.also { sharedCustomPath = it }
            }.getOrNull()
        }

        for ((index, song) in songs.withIndex()) {
            onProgress(index, songs.size)
            song.thumbnailUrl?.let(staleUrls::add)
            song.localAlbumArtwork?.let(staleUrls::add)

            val ext = songExtension(song)
            val file = song.localPath?.let(::File)?.takeIf { it.exists() && it.isFile }
            val directSupported = song.clipStartMs == null && ext in ARTWORK_EMBED_EXTS
            val key = if (song.clipStartMs != null) song.videoId else (song.localUri ?: song.videoId)
            val existingOverride = AppSettings.localMusicTagOverrides.value[key]
                ?: AppSettings.localMusicTagOverrides.value[song.videoId]

            var embedded = false
            var newModMs = System.currentTimeMillis()
            var newSizeBytes = file?.length() ?: (song.localFileSizeBytes ?: 0L)

            if (directSupported && ext != null) {
                val canDirectFileWrite = file != null && file.canWrite() && LocalFileOps.hasAllFilesAccess()
                if (canDirectFileWrite && file != null) {
                    embedded = runCatching { writeArtworkFile(file, ext, jpeg) }.getOrDefault(false)
                    if (embedded) {
                        newModMs = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                        newSizeBytes = file.length()
                        scanPaths.add(file.path)
                    }
                }
                if (!embedded) {
                    val safUri = song.localUri
                        ?.takeIf { LocalSafSupport.isSafDocumentUri(it) }
                        ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                    val targetUri = safUri ?: LocalFileOps.resolveMediaStoreUri(appContext, song)
                    if (targetUri != null) {
                        val writtenSize = runCatching {
                            writeArtworkViaContentUri(appContext, targetUri, ext, jpeg)
                        }.getOrNull()
                        if (writtenSize != null && writtenSize > 0L) {
                            embedded = true
                            newModMs = file?.lastModified()?.takeIf { it > 0L }
                                ?: safUri?.let { LocalSafSupport.queryDocumentLastModified(appContext, it) }
                                ?: System.currentTimeMillis()
                            newSizeBytes = writtenSize
                            file?.path?.let(scanPaths::add)
                        }
                    }
                }
            }

            if (embedded) {
                embeddedCount++
                val mergedOverride = (existingOverride ?: LocalTagOverride()).copy(
                    customArtworkPath = null,
                    preferEmbeddedCover = true,
                )
                AppSettings.setLocalTagOverride(key, mergedOverride)
                deleteCustomFileIfUnused(existingOverride?.customArtworkPath, excludeKey = key)
                val decorated = decorateAfterArtworkChange(
                    song = song,
                    modifiedMs = newModMs,
                    sizeBytes = newSizeBytes,
                    preferEmbedded = true,
                )
                decorated.thumbnailUrl?.let(staleUrls::add)
                decorated.localAlbumArtwork?.let(staleUrls::add)
                updatedList.add(decorated)
                modifiedByKey[key] = newModMs
                sizeByKey[key] = newSizeBytes
            } else {
                val customPath = ensureCustomArtFile()
                    ?: return@withContext BatchArtworkResult.Error("Could not save custom artwork")
                appOnlyCount++
                val mergedOverride = (existingOverride ?: LocalTagOverride()).copy(
                    customArtworkPath = customPath,
                    preferEmbeddedCover = false,
                )
                AppSettings.setLocalTagOverride(key, mergedOverride)
                if (existingOverride?.customArtworkPath != customPath) {
                    deleteCustomFileIfUnused(existingOverride?.customArtworkPath, excludeKey = key)
                }
                val fileUrl = "file://$customPath"
                val updated = song.copy(thumbnailUrl = fileUrl, localAlbumArtwork = fileUrl)
                updated.thumbnailUrl?.let(staleUrls::add)
                updated.localAlbumArtwork?.let(staleUrls::add)
                updatedList.add(updated)
            }
        }
        onProgress(songs.size, songs.size)

        if (scanPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(appContext, scanPaths.toTypedArray(), null, null)
        }
        withContext(NonCancellable) {
            LocalArtwork.invalidateCoversFor(appContext, staleUrls)
            LocalLibraryIndex.updateSongsInPlace(appContext, updatedList, modifiedByKey, sizeByKey)
            Downloads.updateSavedSongsMetadata(updatedList, includeArtwork = true)
            OfflinePlaylists.updateSongsMetadata(updatedList, includeArtwork = true)
            LocalGroups.clearCaches()
        }

        BatchArtworkResult.Saved(
            updatedSongs = updatedList,
            embeddedCount = embeddedCount,
            appOnlyCount = appOnlyCount,
        )
    }

    private fun decorateAfterArtworkChange(
        song: Song,
        modifiedMs: Long,
        sizeBytes: Long,
        preferEmbedded: Boolean,
    ): Song {
        val folder = song.localPath?.let { File(it).parentFile }
        val posixSidecars = folder?.let(LocalArtwork::scanDirectoryCovers).orEmpty()
        val sidecars = if (posixSidecars.isNotEmpty() || !LocalSafSupport.isSafDocumentUri(song.localUri)) {
            posixSidecars
        } else {
            LocalSafSupport.extractExistingSidecarCovers(song)
        }
        val decorated = LocalArtwork.decorateOne(
            song = song,
            sidecars = sidecars,
            mediaRevision = LocalArtwork.FileRevisionToken(modifiedMs, sizeBytes),
        )
        return if (preferEmbedded && decorated.localAlbumArtwork != null) {
            decorated.copy(localAlbumArtwork = LocalArtwork.promoteEmbeddedCover(decorated.localAlbumArtwork!!))
        } else {
            decorated
        }
    }

    private fun isEmptyOverride(ov: LocalTagOverride): Boolean =
        ov.title == null && ov.artist == null && ov.albumName == null && ov.albumArtist == null &&
            ov.trackNumber == null && ov.discNumber == null && ov.genre == null && ov.year == null &&
            ov.customArtworkPath == null && !ov.preferEmbeddedCover && ov.clearedFields.isEmpty()

    private fun deleteCustomFileIfUnused(path: String?, excludeKey: String) {
        if (path.isNullOrBlank()) return
        val stillReferenced = AppSettings.localMusicTagOverrides.value.any { (k, ov) ->
            k != excludeKey && ov.customArtworkPath == path
        }
        if (!stillReferenced) {
            runCatching { File(path).delete() }
        }
    }

    private fun writeArtworkFile(file: File, ext: String, jpeg: NormalizedJpeg?): Boolean {
        if (ext == "m4a" || ext == "mp4") {
            val tmp = File(file.parentFile ?: return false, ".${file.name}.rechord.tmp")
            val cover = jpeg?.let { CoverArtSpec(bytes = it.bytes, mimeType = "image/jpeg", isPng = false) }
            return try {
                val ok = Mp4StreamingTagCodec.replaceCoverStreaming(file, tmp, cover)
                if (!ok) {
                    tmp.delete()
                    return false
                }
                replaceAtomically(tmp, file)
            } catch (_: Exception) {
                runCatching { tmp.delete() }
                false
            }
        }
        val tmp = File(file.parentFile ?: return false, ".${file.name}.rechord.tmp")
        return try {
            val ok = BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
                BufferedOutputStream(FileOutputStream(tmp), 64 * 1024).use { output ->
                    when (ext) {
                        "flac" -> rewriteFlacArtworkOnly(input, output, jpeg)
                        "mp3" -> rewriteMp3ArtworkOnly(input, output, jpeg)
                        else -> false
                    }
                }
            }
            if (!ok) {
                tmp.delete()
                return false
            }
            replaceAtomically(tmp, file)
        } catch (_: Exception) {
            runCatching { tmp.delete() }
            false
        }
    }

    private fun writeArtworkViaContentUri(
        context: Context,
        uri: Uri,
        ext: String,
        jpeg: NormalizedJpeg?,
    ): Long? {
        val tmpIn = File.createTempFile("rechord-art-in-", ".$ext", context.cacheDir)
        val tmpOut = File.createTempFile("rechord-art-out-", ".$ext", context.cacheDir)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpIn).use { output -> input.copyTo(output) }
            } ?: return null
            val ok = when (ext) {
                "flac" -> FileInputStream(tmpIn).use { i -> FileOutputStream(tmpOut).use { o -> rewriteFlacArtworkOnly(i, o, jpeg) } }
                "mp3" -> FileInputStream(tmpIn).use { i -> FileOutputStream(tmpOut).use { o -> rewriteMp3ArtworkOnly(i, o, jpeg) } }
                "m4a", "mp4" -> {
                    val cover = jpeg?.let { CoverArtSpec(bytes = it.bytes, mimeType = "image/jpeg", isPng = false) }
                    Mp4StreamingTagCodec.replaceCoverStreaming(tmpIn, tmpOut, cover)
                }
                else -> false
            }
            if (!ok) return null
            when (val res = LocalTagStorage.writeTempToContentUri(context, uri, tmpOut, backup = tmpIn)) {
                is LocalTagStorage.ContentWriteOutcome.Ok -> res.bytesWritten
                else -> null
            }
        } finally {
            runCatching { tmpIn.delete() }
            runCatching { tmpOut.delete() }
        }
    }

    internal fun rewriteFlacArtworkOnly(
        input: InputStream,
        output: OutputStream,
        jpeg: NormalizedJpeg?,
    ): Boolean {
        val magic = readExact(input, 4) ?: return false
        if (String(magic, Charsets.ISO_8859_1) != "fLaC") return false

        val blocks = ArrayList<Pair<Int, ByteArray>>()
        var totalBlockBytes = 0
        while (true) {
            val hdr = readExact(input, 4) ?: return false
            val isLast = (hdr[0].toInt() and 0x80) != 0
            val type = hdr[0].toInt() and 0x7F
            val len = ((hdr[1].toInt() and 0xFF) shl 16) or
                ((hdr[2].toInt() and 0xFF) shl 8) or
                (hdr[3].toInt() and 0xFF)
            totalBlockBytes += len
            if (len < 0 || totalBlockBytes > MAX_TAG_REGION_BYTES) return false
            val payload = readExact(input, len) ?: return false
            if (type != 6) blocks.add(type to payload)
            if (isLast) break
        }

        if (jpeg != null && jpeg.bytes.isNotEmpty()) {
            blocks.add(6 to encodeFlacPictureBlock(jpeg))
        }

        output.write(magic)
        for (i in blocks.indices) {
            val (type, payload) = blocks[i]
            val lastBit = if (i == blocks.lastIndex) 0x80 else 0
            val len = payload.size
            output.write(lastBit or (type and 0x7F))
            output.write((len ushr 16) and 0xFF)
            output.write((len ushr 8) and 0xFF)
            output.write(len and 0xFF)
            output.write(payload)
        }
        input.copyTo(output, bufferSize = 64 * 1024)
        output.flush()
        return true
    }

    private fun encodeFlacPictureBlock(jpeg: NormalizedJpeg): ByteArray {
        val mime = "image/jpeg".toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream(32 + mime.size + jpeg.bytes.size)
        writeBe32(out, 3)
        writeBe32(out, mime.size)
        out.write(mime)
        writeBe32(out, 0)
        writeBe32(out, jpeg.width)
        writeBe32(out, jpeg.height)
        writeBe32(out, 24)
        writeBe32(out, 0)
        writeBe32(out, jpeg.bytes.size)
        out.write(jpeg.bytes)
        return out.toByteArray()
    }

    internal fun rewriteMp3ArtworkOnly(
        input: InputStream,
        output: OutputStream,
        jpeg: NormalizedJpeg?,
    ): Boolean {
        val preservedFrames = ArrayList<Triple<String, ByteArray, ByteArray>>()
        val prefix = ByteArray(10)
        val firstRead = readUpTo(input, prefix)
        var pendingPrefix: ByteArray? = null
        var targetMajor = 3

        if (firstRead == 10 && prefix[0] == 'I'.code.toByte() && prefix[1] == 'D'.code.toByte() && prefix[2] == '3'.code.toByte()) {
            val major = prefix[3].toInt() and 0xFF
            val flags = prefix[5].toInt() and 0xFF
            if ((flags and 0x80) != 0) return false
            if (major != 3 && major != 4) return false
            targetMajor = major

            val tagSize = ((prefix[6].toInt() and 0x7F) shl 21) or
                ((prefix[7].toInt() and 0x7F) shl 14) or
                ((prefix[8].toInt() and 0x7F) shl 7) or
                (prefix[9].toInt() and 0x7F)
            if (tagSize < 0 || tagSize > MAX_TAG_REGION_BYTES) return false
            val tagBody = readExact(input, tagSize) ?: return false

            var pos = 0
            if ((flags and 0x40) != 0 && tagBody.size >= 4) {
                pos = if (major == 4) {
                    ((tagBody[0].toInt() and 0x7F) shl 21) or
                        ((tagBody[1].toInt() and 0x7F) shl 14) or
                        ((tagBody[2].toInt() and 0x7F) shl 7) or
                        (tagBody[3].toInt() and 0x7F)
                } else {
                    4 + (((tagBody[0].toInt() and 0xFF) shl 24) or
                        ((tagBody[1].toInt() and 0xFF) shl 16) or
                        ((tagBody[2].toInt() and 0xFF) shl 8) or
                        (tagBody[3].toInt() and 0xFF))
                }
                if (pos < 0 || pos > tagBody.size) return false
            }

            while (pos + 10 <= tagBody.size) {
                if (tagBody[pos] == 0.toByte()) break
                val id = String(tagBody, pos, 4, Charsets.ISO_8859_1)
                val frameSize = if (major == 4) {
                    ((tagBody[pos + 4].toInt() and 0x7F) shl 21) or
                        ((tagBody[pos + 5].toInt() and 0x7F) shl 14) or
                        ((tagBody[pos + 6].toInt() and 0x7F) shl 7) or
                        (tagBody[pos + 7].toInt() and 0x7F)
                } else {
                    ((tagBody[pos + 4].toInt() and 0xFF) shl 24) or
                        ((tagBody[pos + 5].toInt() and 0xFF) shl 16) or
                        ((tagBody[pos + 6].toInt() and 0xFF) shl 8) or
                        (tagBody[pos + 7].toInt() and 0xFF)
                }
                val frameFlags = byteArrayOf(tagBody[pos + 8], tagBody[pos + 9])
                pos += 10
                if (frameSize < 0 || pos + frameSize > tagBody.size) break
                if (frameSize == 0) continue
                if (id != "APIC") {
                    preservedFrames.add(Triple(id, frameFlags, tagBody.copyOfRange(pos, pos + frameSize)))
                }
                pos += frameSize
            }
            if (major == 4 && (flags and 0x10) != 0) {
                readExact(input, 10) ?: return false
            }
        } else if (firstRead > 0) {
            pendingPrefix = prefix.copyOf(firstRead)
            if (jpeg == null || jpeg.bytes.isEmpty()) {
                output.write(pendingPrefix)
                input.copyTo(output, bufferSize = 64 * 1024)
                output.flush()
                return true
            }
        }

        val framesOut = ByteArrayOutputStream()
        fun writeFrame(id: String, frameFlags: ByteArray, payload: ByteArray) {
            framesOut.write(id.toByteArray(Charsets.ISO_8859_1))
            val sz = payload.size
            if (targetMajor == 4) {
                framesOut.write((sz ushr 21) and 0x7F)
                framesOut.write((sz ushr 14) and 0x7F)
                framesOut.write((sz ushr 7) and 0x7F)
                framesOut.write(sz and 0x7F)
            } else {
                framesOut.write((sz ushr 24) and 0xFF)
                framesOut.write((sz ushr 16) and 0xFF)
                framesOut.write((sz ushr 8) and 0xFF)
                framesOut.write(sz and 0xFF)
            }
            framesOut.write(frameFlags)
            framesOut.write(payload)
        }

        for ((id, frameFlags, payload) in preservedFrames) {
            writeFrame(id, frameFlags, payload)
        }
        if (jpeg != null && jpeg.bytes.isNotEmpty()) {
            val mime = "image/jpeg".toByteArray(Charsets.ISO_8859_1)
            val apic = ByteArrayOutputStream(mime.size + 4 + jpeg.bytes.size).apply {
                write(0)
                write(mime)
                write(0)
                write(3)
                write(0)
                write(jpeg.bytes)
            }.toByteArray()
            writeFrame("APIC", byteArrayOf(0, 0), apic)
        }

        val bodyBytes = framesOut.toByteArray()
        val sz = bodyBytes.size
        output.write(
            byteArrayOf(
                'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
                targetMajor.toByte(), 0, 0,
                ((sz ushr 21) and 0x7F).toByte(),
                ((sz ushr 14) and 0x7F).toByte(),
                ((sz ushr 7) and 0x7F).toByte(),
                (sz and 0x7F).toByte(),
            ),
        )
        output.write(bodyBytes)
        if (pendingPrefix != null) output.write(pendingPrefix)
        input.copyTo(output, bufferSize = 64 * 1024)
        output.flush()
        return true
    }

    private fun writeBe32(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    /**
     * Puts [tmp] in [target]'s place without ever leaving [target] half-written.
     *
     * A same-directory rename is atomic. Where that fails — SD cards and Android
     * FUSE file systems can refuse it — the bytes are copied to a second
     * `.part` file in the same directory and flushed. That complete copy is
     * renamed over the target; if the storage refuses that rename too, the
     * complete copy is written through to the target as a last resort. An
     * interrupted last write leaves the `.part` file in place, so the new
     * bytes are never the copy that is lost.
     */
    internal fun replaceAtomically(
        tmp: File,
        target: File,
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
        copy: (File, File) -> Unit = { from, to -> copyAndSync(from, to) },
    ): Boolean {
        if (rename(tmp, target)) return true
        val parent = target.parentFile ?: run {
            runCatching { tmp.delete() }
            return false
        }
        val staged = File(parent, ".${target.name}.rechord.part")
        val stagedOk = try {
            copy(tmp, staged)
            true
        } catch (_: Exception) {
            runCatching { staged.delete() }
            runCatching { tmp.delete() }
            false
        }
        if (!stagedOk) return false

        if (rename(staged, target)) {
            runCatching { tmp.delete() }
            return true
        }

        return try {
            copy(staged, target)
            runCatching { staged.delete() }
            runCatching { tmp.delete() }
            true
        } catch (_: Exception) {
            // Keep the complete staged copy: the target write may have been cut off.
            runCatching { tmp.delete() }
            false
        }
    }

    private fun copyAndSync(source: File, target: File) {
        FileInputStream(source).use { input ->
            FileOutputStream(target, false).use { output ->
                input.copyTo(output, 64 * 1024)
                output.fd.sync()
            }
        }
    }

    private fun readExact(stream: InputStream, count: Int): ByteArray? {
        if (count == 0) return ByteArray(0)
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = stream.read(buf, off, count - off)
            if (n <= 0) return null
            off += n
        }
        return buf
    }

    private fun readUpTo(stream: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = stream.read(buf, off, buf.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }
    private const val ORPHAN_CUSTOM_ART_MIN_AGE_MS = 24L * 60L * 60L * 1000L

    /**
     * Deletes superseded `art_<sha256>_<ts>.jpg` custom cover files older than
     * 24 hours that are no longer referenced by any song's tag override. Never
     * touches `playlist_*.jpg` files owned by [OfflinePlaylists].
     */
    fun reclaimOrphanedCustomArt(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val referenced = AppSettings.localMusicTagOverrides.value.values
            .mapNotNullTo(HashSet()) { it.customArtworkPath }
        reclaimOrphanedCustomArtInDir(
            dir = File(context.filesDir, "custom_art"),
            referencedPaths = referenced,
            nowMs = nowMs,
        )
    }

    internal fun reclaimOrphanedCustomArtInDir(
        dir: File,
        referencedPaths: Set<String>,
        nowMs: Long = System.currentTimeMillis(),
        minAgeMs: Long = ORPHAN_CUSTOM_ART_MIN_AGE_MS,
    ) {
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (!file.isFile) continue
            if (!file.name.startsWith("art_") || !file.name.endsWith(".jpg")) continue
            if (nowMs - file.lastModified() <= minAgeMs) continue
            if (file.absolutePath in referencedPaths) continue
            file.delete()
        }
    }
}
