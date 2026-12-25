package com.music.bitchord.data

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.music.bitchord.data.model.Song
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles sharing local audio files via Android's system share sheet,
 * staging temporary FileProvider copies under `cacheDir/shared/` on IO threads
 * whenever a track resides on an SD/USB path outside FileProvider roots.
 */
internal object LocalSongSharer {
    private const val SHARED_CACHE_DIR = "shared"
    private const val MAX_STAGED_SHARE_BYTES = 250L * 1024L * 1024L
    private const val STAGED_SHARE_TTL_MS = 2L * 60L * 60L * 1000L

    private val shareIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun shareLocalSongs(context: Context, songs: List<Song>) {
        if (songs.isEmpty()) return
        val needsDiskStaging = songs.any { song ->
            val raw = song.localUri
            raw.isNullOrBlank() || !raw.startsWith("content://")
        }
        if (!needsDiskStaging) {
            val entries = buildShareEntries(context, songs, stagingSubDir = null)
            launchShareChooser(context, entries)
            return
        }
        val appContext = context.applicationContext
        val activityRef = WeakReference(context as? Activity)
        shareIoScope.launch {
            val batchDir = File(
                File(appContext.cacheDir, SHARED_CACHE_DIR),
                "s_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}",
            )
            val entries = buildShareEntries(appContext, songs, stagingSubDir = batchDir)
            if (entries.isEmpty()) {
                runCatching { batchDir.deleteRecursively() }
                return@launch
            }
            withContext(Dispatchers.Main) {
                val targetContext: Context = activityRef.get()
                    ?.takeUnless { it.isFinishing || it.isDestroyed }
                    ?: appContext
                launchShareChooser(targetContext, entries)
            }
        }
    }

    fun trimStagedShareCache(context: Context) {
        val shareRoot = File(context.applicationContext.cacheDir, SHARED_CACHE_DIR)
        val cutoff = System.currentTimeMillis() - STAGED_SHARE_TTL_MS
        shareRoot.listFiles()?.forEach { old ->
            if (old.lastModified() < cutoff) runCatching { old.deleteRecursively() }
        }
    }

    fun trimStagedShareCacheAsync(context: Context) {
        val appContext = context.applicationContext
        shareIoScope.launch { runCatching { trimStagedShareCache(appContext) } }
    }

    fun shareDisplayName(song: Song): String {
        val fromPath = song.localPath?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
        if (fromPath != null) return fromPath
        val ext = song.localFormat?.lowercase(Locale.ROOT)?.let { fmt ->
            val mapped = if (fmt == "alac") "m4a" else fmt
            mapped.takeIf { it in AudioFileFormats.SCAN_EXTENSIONS }
        }
        val base = song.title.trim().ifEmpty { "audio" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return if (ext != null) "$base.$ext" else base
    }

    fun uniqueStagedShareName(rawName: String, usedNames: MutableSet<String>): String {
        val clean = rawName.ifBlank { "audio" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (usedNames.add(clean.lowercase(Locale.ROOT))) return clean
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = "$stem ($n)$ext"
            if (usedNames.add(candidate.lowercase(Locale.ROOT))) return candidate
            n++
        }
    }

    private fun buildShareEntries(
        context: Context,
        songs: List<Song>,
        stagingSubDir: File?,
    ): List<Pair<Uri, String>> {
        val usedNames = HashSet<String>(songs.size)
        val entries = ArrayList<Pair<Uri, String>>(songs.size)
        if (stagingSubDir != null) {
            trimStagedShareCache(context)
        }
        for (song in songs) {
            val resolved = resolveShareUri(context, song, usedNames, stagingSubDir) ?: continue
            val displayName = shareDisplayName(song)
            entries.add(resolved to displayName)
        }
        return entries
    }

    private fun launchShareChooser(context: Context, entries: List<Pair<Uri, String>>) {
        if (entries.isEmpty()) return
        val uris = ArrayList<Uri>(entries.size)
        entries.mapTo(uris) { it.first }
        val shareTitle = if (entries.size == 1) {
            entries.first().second
        } else {
            "${entries.first().second} (+${entries.size - 1})"
        }
        val clip = ClipData.newUri(context.contentResolver, shareTitle, uris.first()).apply {
            for (i in 1 until uris.size) {
                addItem(ClipData.Item(uris[i]))
            }
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = shareMimeType(entries.first().second)
                putExtra(Intent.EXTRA_STREAM, uris.first())
                putExtra(Intent.EXTRA_TITLE, shareTitle)
                putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "audio/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_TITLE, shareTitle)
                putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val chooser = Intent.createChooser(intent, shareTitle).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        runCatching {
            context.startActivity(chooser)
        }
    }

    private fun shareMimeType(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "m4a", "mp4", "alac", "aac" -> "audio/mp4"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            "aiff", "aif" -> "audio/aiff"
            else -> "audio/*"
        }

    private fun resolveShareUri(
        context: Context,
        song: Song,
        usedNames: MutableSet<String>,
        stagingSubDir: File?,
    ): Uri? {
        val raw = song.localUri
        if (!raw.isNullOrBlank() && raw.startsWith("content://")) {
            return runCatching { Uri.parse(raw) }.getOrNull()
        }
        val file = song.localPath?.let(::File)?.takeIf { it.exists() && it.isFile && it.canRead() } ?: return null
        val directProvider = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (directProvider != null) return directProvider
        // Raw SD/USB path outside FileProvider roots: stage a temporary copy inside cache/shared/<batch>/
        // with the real filename so Android 7+ never throws FileUriExposedException and parallel shares don't collide.
        if (file.length() > MAX_STAGED_SHARE_BYTES) return null
        val dir = (stagingSubDir ?: File(context.cacheDir, SHARED_CACHE_DIR)).apply { mkdirs() }
        val safeName = uniqueStagedShareName(file.name.ifBlank { shareDisplayName(song) }, usedNames)
        val staged = File(dir, safeName)
        return runCatching {
            file.inputStream().use { input ->
                staged.outputStream().use { output -> input.copyTo(output) }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", staged)
        }.onFailure {
            runCatching { staged.delete() }
        }.getOrNull()
    }
}
