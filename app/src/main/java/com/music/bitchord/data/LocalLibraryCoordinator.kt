package com.music.bitchord.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.music.bitchord.data.model.Song
import com.music.bitchord.download.Downloads
import java.io.File
import java.net.URI
import java.net.URLDecoder

/**
 * Single write/delete coordinator across Local Music stores and caches.
 *
 * Routes permanent deletions and hide actions from both Local Music (`LocalFileOps`) and
 * Downloads (`Downloads`) through one fan-out owner so `LocalLibraryIndex`, `LocalGroups`
 * caches, `OfflinePlaylists` (including Liked), `LocalArtwork`, and `Downloads` never drift.
 */
internal object LocalLibraryCoordinator {

    /**
     * Propagates permanent deletion of [deleted] local audio tracks across every local store.
     *
     * When [notifyDownloads] is `true`, also notifies [Downloads] so deleting a downloaded file
     * from Local Music immediately clears its saved download copy without waiting for a rescan.
     */
    suspend fun onLocalSongsDeleted(
        context: Context,
        deleted: Collection<Song>,
        notifyDownloads: Boolean = true,
        extraUris: Collection<String> = emptyList(),
    ) {
        if (deleted.isEmpty()) return
        val appContext = context.applicationContext

        LocalLibraryIndex.removeSongs(appContext, deleted)
        OfflinePlaylists.removeSongsEverywhere(deleted)

        val coverUrls = deleted.mapNotNull { it.thumbnailUrl?.takeIf(String::isNotBlank) }
        if (coverUrls.isNotEmpty()) {
            LocalArtwork.invalidateCoversFor(appContext, coverUrls)
        }

        if (notifyDownloads) {
            val candidateUris = LinkedHashSet<String>(expandUriKeys(deleted))
            candidateUris.addAll(expandRawUriKeys(extraUris))
            if (candidateUris.isNotEmpty()) {
                Downloads.forgetDeletedLocalUris(candidateUris)
            }
        }
    }

    /**
     * Resolves a MediaStore `content://` URI's filesystem path BEFORE deleting the row, so
     * [onDownloadsDeleted] can match filesystem-mode Local Music entries (`file://...` / `localPath`).
     */
    fun resolveMediaStorePath(context: Context, uriString: String?): String? {
        if (uriString.isNullOrBlank() || !uriString.startsWith("content://")) return null
        return runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media.DATA),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                    if (col >= 0) cursor.getString(col)?.takeIf(String::isNotBlank) else null
                } else null
            }
        }.getOrNull()
    }

    /**
     * Propagates permanent deletion of downloaded file URIs from [Downloads] into Local Music
     * (`LocalLibraryIndex`, `LocalGroups` caches, `OfflinePlaylists`, and `LocalArtwork`).
     */
    suspend fun onDownloadsDeleted(context: Context, deletedUris: Collection<String>) {
        if (deletedUris.isEmpty()) return
        val appContext = context.applicationContext
        val expanded = expandRawUriKeys(deletedUris)
        if (expanded.isEmpty()) return

        val removedCovers = LocalLibraryIndex.removeSongsByUris(appContext, expanded)
        OfflinePlaylists.removeUrisEverywhere(expanded)
        if (removedCovers.isNotEmpty()) {
            LocalArtwork.invalidateCoversFor(appContext, removedCovers)
        }
    }

    /**
     * Hides [songs] from Local Music without deleting audio files or stripping reversible
     * playlist entries, while immediately clearing `LocalGroups` caches so albums/artists/folders
     * reflect the change without waiting for a rescan.
     */
    fun onLocalSongsHidden(songs: Collection<Song>) {
        if (songs.isEmpty()) return
        LocalLibraryIndex.hideSongs(songs)
    }

    private fun expandUriKeys(songs: Collection<Song>): Set<String> {
        val out = HashSet<String>(songs.size * 4)
        for (song in songs) {
            song.localUri?.takeIf(String::isNotBlank)?.let { uri ->
                out.add(uri)
                addNormalizedFileVariants(uri, out)
            }
            song.localPath?.takeIf(String::isNotBlank)?.let { path ->
                addPathVariants(path, out)
            }
        }
        return out
    }

    internal fun expandRawUriKeys(uris: Collection<String>): Set<String> {
        val out = HashSet<String>(uris.size * 4)
        for (raw in uris) {
            if (raw.isBlank()) continue
            out.add(raw)
            if (raw.startsWith("file://")) {
                addNormalizedFileVariants(raw, out)
            } else if (!raw.contains("://")) {
                addPathVariants(raw, out)
            }
        }
        return out
    }

    private fun addNormalizedFileVariants(uri: String, out: MutableSet<String>) {
        if (!uri.startsWith("file://")) return
        val parsedPath = runCatching { Uri.parse(uri)?.path }.getOrNull()
            ?: runCatching { URI(uri).path }.getOrNull()
            ?: runCatching { URLDecoder.decode(uri.removePrefix("file://"), "UTF-8") }.getOrNull()
            ?: uri.removePrefix("file://")
        if (parsedPath.isNotBlank()) {
            addPathVariants(parsedPath, out)
        }
        val rawTail = uri.removePrefix("file://")
        if (rawTail.isNotBlank() && rawTail != parsedPath) {
            out.add(rawTail)
        }
    }

    private fun addPathVariants(path: String, out: MutableSet<String>) {
        out.add(path)
        out.add("file://$path")
        runCatching { Uri.fromFile(File(path))?.toString() }.getOrNull()?.let(out::add)
        runCatching { File(path).toURI().toString() }.getOrNull()?.let { javaUri ->
            out.add(javaUri)
            if (javaUri.startsWith("file:/") && !javaUri.startsWith("file:///")) {
                out.add("file://" + javaUri.removePrefix("file:"))
            }
        }
        runCatching { File(path).canonicalPath }.getOrNull()?.takeIf { it != path }?.let { canonical ->
            out.add(canonical)
            out.add("file://$canonical")
            runCatching { Uri.fromFile(File(canonical))?.toString() }.getOrNull()?.let(out::add)
        }
    }
}
