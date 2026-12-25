package com.music.bitchord.data

import android.net.Uri
import com.music.bitchord.data.model.Song
import java.io.File
import java.util.Locale

/**
 * Pure sidecar cover matching and `localcover:` source-chain decoration rules
 * for local songs and folders.
 */
internal object LocalArtworkDecoration {
    val coverBaseNames = listOf("cover", "folder", "front", "albumart", "album", "artwork")
    val coverExtensions = setOf("jpg", "jpeg", "png", "webp")
    val artworkSubfolderNames = setOf("artwork", "art", "covers", "cover", "scans")
    val discSubfolderRegex = Regex(
        "^(?:cd|disc|disk)[\\s._-]*0*[1-9]\\d?(?:$|\\s*[-–—_:(\\[].*)$",
        RegexOption.IGNORE_CASE,
    )
    private val discouragedArtworkNames = listOf(
        "back", "rear", "booklet", "inside", "disc", "disk", "cd", "logo", "artist", "banner",
    )

    fun isDiscSubfolderName(name: String): Boolean = discSubfolderRegex.matches(name.trim())

    fun isArtworkSubfolderName(name: String): Boolean =
        name.trim().lowercase(Locale.ROOT) in artworkSubfolderNames

    fun isStorageRootDirectory(directory: File): Boolean =
        directory.parentFile == null || isStorageRootPath(directory.path)

    fun isStorageRootPath(rawPath: String): Boolean {
        val norm = rawPath.replace('\\', '/').trimEnd('/').lowercase(Locale.ROOT)
        if (norm.isEmpty() || norm == "/" || norm == "/sdcard" || norm == "/storage" ||
            norm == "/storage/emulated" || norm == "/storage/emulated/0" ||
            norm == "/mnt" || norm == "/mnt/media_rw" || norm == "/mnt/usb" ||
            norm == "/mnt/usb_storage" || norm == "/mnt/usbhost"
        ) {
            return true
        }
        val mountPrefixes = arrayOf(
            "/storage/",
            "/mnt/media_rw/",
            "/mnt/usb/",
            "/mnt/usb_storage/",
            "/mnt/usbhost/",
        )
        for (prefix in mountPrefixes) {
            if (norm.startsWith(prefix)) {
                val rest = norm.removePrefix(prefix)
                if ('/' !in rest) return true
            }
        }
        return false
    }

    fun isCoverFileName(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return false
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return ext in coverExtensions
    }

    fun coverSortOrder(name: String): Int {
        val base = name.substringBeforeLast('.').lowercase(Locale.ROOT)
        val preferred = coverBaseNames.indexOf(base)
        if (preferred >= 0) return preferred
        return if (discouragedArtworkNames.any { token -> base.contains(token) }) 1_000 else 100
    }

    fun artworkRevisionToken(
        modifiedMs: Long,
        sizeBytes: Long,
        sidecars: List<LocalArtwork.SidecarCover>,
    ): String = localArtworkRevisionToken(modifiedMs, sizeBytes, sidecars.map { it.signature })

    fun decorate(
        songs: List<Song>,
        prediscoveredCovers: Map<String, List<LocalArtwork.SidecarCover>> = emptyMap(),
    ): List<Song> {
        val directories = songs.groupBy { it.localPath?.let { path -> File(path).parentFile?.path } }
        val covers: Map<String?, List<LocalArtwork.SidecarCover>> = directories.mapValues { (dirPath, tracks) ->
            // Suppress a shared folder cover when a directory mixes multiple distinct albums
            // or holds multiple untagged loose files, while allowing compilation albums whose
            // tracks share one album name across differing guest artists to keep cover.jpg.
            val distinctAlbums = tracks.mapNotNull {
                it.albumName?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)
            }.distinct()
            val mixedLooseUntagged = tracks.size > 1 && tracks.any { it.albumName.isNullOrBlank() }
            if (dirPath == null || distinctAlbums.size > 1 || mixedLooseUntagged) {
                emptyList()
            } else {
                prediscoveredCovers[dirPath] ?: scanDirectoryCoversWithFallback(File(dirPath))
            }
        }
        return songs.map { song ->
            decorateOne(song, covers[song.localPath?.let { File(it).parentFile?.path }].orEmpty())
        }
    }

    fun decorateOne(
        song: Song,
        sidecars: List<LocalArtwork.SidecarCover>,
        mediaRevision: LocalArtwork.FileRevisionToken? = null,
    ): Song {
        val media = song.localUri ?: return song
        val embedded = if (song.localPath != null) "embedded:$media|path:${song.localPath}" else "embedded:$media"
        val preferredSidecars = sidecars.filter { coverSortOrder(it.signature.substringBefore(':')) < 100 }
        val otherSidecars = sidecars - preferredSidecars.toSet()
        val preferredSources = preferredSidecars.map { it.source }
        val otherSources = otherSidecars.map { it.source }
        val mediaStoreThumb = if (media.startsWith("content://media/")) "mediastore:$media" else null
        val fallback = song.thumbnailUrl?.takeUnless { it.startsWith(LocalArtwork.PREFIX) }
        val localFile = song.localPath?.let(::File)
        val revision = mediaRevision?.let {
            artworkRevisionToken(it.modifiedMs, it.sizeBytes, sidecars)
        } ?: artworkRevisionToken(
            modifiedMs = localFile?.let { runCatching { it.lastModified() }.getOrDefault(0L) }
                ?.takeIf { it > 0L }
                ?: (song.localDateModifiedSeconds ?: 0L) * 1_000L,
            sizeBytes = localFile?.let { runCatching { it.length() }.getOrDefault(0L) } ?: 0L,
            sidecars = sidecars,
        )
        fun url(vararg sources: String?) = LocalArtwork.PREFIX +
            (listOf(revision) + sources.filterNotNull()).joinToString("|") { Uri.encode(it) }
        return song.copy(
            // A row and Now Playing belong to one exact file, so its embedded
            // sleeve wins. Album/folder tiles prefer an explicitly named shared
            // cover, then the representative track's embedded sleeve. Arbitrary
            // directory images, MediaStore thumbnails, and legacy fallbacks finish the chain.
            thumbnailUrl = url(
                embedded,
                *preferredSources.toTypedArray(),
                *otherSources.toTypedArray(),
                mediaStoreThumb,
                fallback,
            ),
            localAlbumArtwork = url(
                *preferredSources.toTypedArray(),
                embedded,
                *otherSources.toTypedArray(),
                mediaStoreThumb,
                fallback,
            ),
        )
    }

    fun scanDirectoryCovers(directory: File): List<LocalArtwork.SidecarCover> =
        scanDirectoryCoversWithFallback(directory)

    fun scanDirectoryCoversDirect(directory: File): List<LocalArtwork.SidecarCover> = runCatching {
        if (!directory.isDirectory || !directory.canRead()) return emptyList()
        directory.listFiles()?.filter {
            it.isFile && isCoverFileName(it.name)
        }?.sortedWith(
            compareBy<File> { coverSortOrder(it.name) }
                .thenByDescending { it.length() }
                .thenBy { it.name.lowercase(Locale.ROOT) },
        )?.map { file ->
            LocalArtwork.SidecarCover(
                source = "file:${file.path}",
                signature = "${file.name}:${file.lastModified()}:${file.length()}",
            )
        }.orEmpty()
    }.getOrDefault(emptyList())

    fun scanArtworkSubfolders(directory: File): List<LocalArtwork.SidecarCover> = runCatching {
        if (!directory.isDirectory || !directory.canRead()) return emptyList()
        val artDirs = directory.listFiles()?.filter {
            it.isDirectory && !it.name.startsWith(".") && it.canRead() && isArtworkSubfolderName(it.name)
        }?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()
        if (artDirs.isEmpty()) return emptyList()
        artDirs.flatMap { sub ->
            sub.listFiles()?.filter { it.isFile && isCoverFileName(it.name) }.orEmpty()
        }.sortedWith(
            compareBy<File> { coverSortOrder(it.name) }
                .thenByDescending { it.length() }
                .thenBy { it.name.lowercase(Locale.ROOT) },
        ).map { file ->
            LocalArtwork.SidecarCover(
                source = "file:${file.path}",
                signature = "${file.name}:${file.lastModified()}:${file.length()}",
            )
        }
    }.getOrDefault(emptyList())

    fun scanParentAlbumCovers(discDirectory: File): List<LocalArtwork.SidecarCover> {
        if (!isDiscSubfolderName(discDirectory.name)) return emptyList()
        val parent = discDirectory.parentFile ?: return emptyList()
        if (isStorageRootDirectory(parent)) return emptyList()
        val parentDirect = scanDirectoryCoversDirect(parent)
        if (parentDirect.isNotEmpty()) return parentDirect
        return scanArtworkSubfolders(parent)
    }

    /**
     * Multi-tier folder cover discovery:
     * 1. Images directly inside [directory]
     * 2. Images inside child artwork subfolders (`Artwork`, `Covers`, `Cover`, `Scans`, `Art`)
     * 3. When [directory] is a multi-disc subfolder (`CD 01`, `Disc 1`, `Disk 02`, ...),
     *    images inside its parent album folder (and parent artwork subfolders), guarded
     *    against storage/system roots.
     */
    fun scanDirectoryCoversWithFallback(directory: File): List<LocalArtwork.SidecarCover> {
        val direct = scanDirectoryCoversDirect(directory)
        if (direct.isNotEmpty()) return direct
        val childArt = scanArtworkSubfolders(directory)
        if (childArt.isNotEmpty()) return childArt
        return scanParentAlbumCovers(directory)
    }

    fun decorateSingle(song: Song): Song {
        val folder = song.localPath?.let { File(it).parentFile }
        val covers = folder?.let(::scanDirectoryCoversWithFallback).orEmpty()
            .filter { coverSortOrder(it.signature.substringBefore(':')) < 100 }
        return decorateOne(song, covers)
    }

    fun albumCover(tracks: List<Song>): String? =
        tracks.firstNotNullOfOrNull {
            it.localAlbumArtwork?.takeIf { u -> u.startsWith(LocalArtwork.PREFIX) || u.startsWith("file://") }
        } ?: tracks.firstNotNullOfOrNull { it.thumbnailUrl }

    fun promoteEmbeddedCover(url: String): String {
        if (!url.startsWith(LocalArtwork.PREFIX)) return url
        val parts = url.removePrefix(LocalArtwork.PREFIX).split('|')
        if (parts.size < 3) return url
        val embeddedIdx = parts.indexOfFirst { it.startsWith("embedded%3A") || it.startsWith("embedded:") }
        if (embeddedIdx <= 1) return url
        val reordered = ArrayList<String>(parts.size)
        reordered.add(parts[0]) // revision token
        reordered.add(parts[embeddedIdx])
        for (i in 1 until parts.size) {
            if (i != embeddedIdx) reordered.add(parts[i])
        }
        return LocalArtwork.PREFIX + reordered.joinToString("|")
    }
}
