package com.music.bitchord.data

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.FileObserver
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Watches MediaStore audio/image tables, persisted SAF folder trees, and a bounded
 * set of local directory [FileObserver]s to emit [LocalLibraryIndex.MediaChange]
 * notifications whenever local files or cover images change.
 */
internal object LocalLibraryWatcher {
    private const val MAX_DIRECTORY_FILE_OBSERVERS = 128

    private val WATCHED_MEDIA_EXTENSIONS = AudioFileFormats.WATCHED_MEDIA_EXTENSIONS

    fun changes(
        context: Context,
        songs: StateFlow<List<Song>>,
    ) = callbackFlow {
        val resolver = context.contentResolver
        fun observer(reason: LocalLibraryIndex.RefreshReason) = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(LocalLibraryIndex.MediaChange(reason, null))
            }
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                trySend(LocalLibraryIndex.MediaChange(reason, uri))
            }
        }
        val audio = observer(LocalLibraryIndex.RefreshReason.AUDIO_CHANGED)
        val images = observer(LocalLibraryIndex.RefreshReason.IMAGE_CHANGED)
        runCatching { resolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, audio) }
        runCatching { resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, images) }

        val dynamicLock = Any()
        var closed = false
        val treeObservers = mutableListOf<ContentObserver>()
        val directoryObservers = mutableListOf<FileObserver>()

        fun stopTreeObserversLocked() {
            treeObservers.forEach { runCatching { resolver.unregisterContentObserver(it) } }
            treeObservers.clear()
        }

        fun stopDirectoryObserversLocked() {
            directoryObservers.forEach { runCatching { it.stopWatching() } }
            directoryObservers.clear()
        }

        val treeWatcherJob = launch(Dispatchers.IO) {
            AppSettings.localMusicFolders
                .map { folders -> folders.filter { it.isTreeUri }.map { it.id }.distinct().sorted() }
                .distinctUntilChanged()
                .collect { treeUris ->
                    synchronized(dynamicLock) {
                        stopTreeObserversLocked()
                        if (closed) return@synchronized
                        treeUris.forEach { rawUri ->
                            val parsedTree = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return@forEach
                            val watchUri = runCatching {
                                val rootDocId = DocumentsContract.getTreeDocumentId(parsedTree)
                                DocumentsContract.buildChildDocumentsUriUsingTree(parsedTree, rootDocId)
                            }.getOrNull() ?: parsedTree
                            // Keep IMAGE_CHANGED so silent refreshes also re-verify SAF cover.jpg edits.
                            val treeObserver = observer(LocalLibraryIndex.RefreshReason.IMAGE_CHANGED)
                            val registered = runCatching {
                                resolver.registerContentObserver(watchUri, true, treeObserver)
                                true
                            }.getOrDefault(false)
                            if (registered) treeObservers += treeObserver
                        }
                    }
                }
        }

        val directoryWatcherJob = launch(Dispatchers.IO) {
            songs.map { indexedSongs ->
                indexedSongs.mapNotNull { it.localPath?.let(::File)?.parentFile?.path }
                    .distinct()
                    .sorted()
            }.distinctUntilChanged().collect { directories ->
                // Cap inotify watches at MAX_DIRECTORY_FILE_OBSERVERS: for large libraries,
                // watch configured non-SAF roots + parent directories instead of dropping
                // auto-refresh completely.
                val watchedDirs = if (directories.size <= MAX_DIRECTORY_FILE_OBSERVERS) {
                    directories
                } else {
                    val roots = LinkedHashSet<String>(MAX_DIRECTORY_FILE_OBSERVERS)
                    AppSettings.localMusicFolders.value
                        .filter { !it.isTreeUri }
                        .map { it.id }
                        .forEach { if (roots.size < MAX_DIRECTORY_FILE_OBSERVERS) roots += it }
                    directories.mapNotNull { File(it).parentFile?.path }
                        .distinct()
                        .sorted()
                        .forEach { if (roots.size < MAX_DIRECTORY_FILE_OBSERVERS) roots += it }
                    roots.toList()
                }
                synchronized(dynamicLock) {
                    stopDirectoryObserversLocked()
                    if (closed) return@synchronized
                    watchedDirs.forEach { directoryPath ->
                        runCatching {
                            @Suppress("DEPRECATION")
                            object : FileObserver(
                                directoryPath,
                                FileObserver.CREATE or FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or
                                    FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.ATTRIB or
                                    FileObserver.DELETE_SELF or FileObserver.MOVE_SELF,
                            ) {
                                override fun onEvent(event: Int, path: String?) {
                                    val baseEvent = event and FileObserver.ALL_EVENTS
                                    val selfEvent = baseEvent == FileObserver.DELETE_SELF ||
                                        baseEvent == FileObserver.MOVE_SELF
                                    val isCover = path != null && LocalArtwork.isCoverFileName(path)
                                    val ext = path?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
                                    val isPlaylistOrAudio = ext in WATCHED_MEDIA_EXTENSIONS
                                    if (selfEvent || isCover || isPlaylistOrAudio) {
                                        val uri = path?.let { Uri.fromFile(File(directoryPath, it)) }
                                        val reason = if (isPlaylistOrAudio) {
                                            LocalLibraryIndex.RefreshReason.AUDIO_CHANGED
                                        } else {
                                            LocalLibraryIndex.RefreshReason.IMAGE_CHANGED
                                        }
                                        trySend(LocalLibraryIndex.MediaChange(reason, uri))
                                    }
                                }
                            }.also { it.startWatching() }
                        }.getOrNull()?.let { watcher -> directoryObservers += watcher }
                    }
                }
            }
        }
        val volumeWatcherJob = launch(Dispatchers.IO) {
            LocalStorageVolumes.volumeChanges(context).collect {
                trySend(LocalLibraryIndex.MediaChange(LocalLibraryIndex.RefreshReason.SETTINGS_OR_PERMISSION, null))
            }
        }
        awaitClose {
            treeWatcherJob.cancel()
            directoryWatcherJob.cancel()
            volumeWatcherJob.cancel()
            synchronized(dynamicLock) {
                closed = true
                stopTreeObserversLocked()
                stopDirectoryObserversLocked()
            }
            runCatching { resolver.unregisterContentObserver(audio) }
            runCatching { resolver.unregisterContentObserver(images) }
        }
    }
}
