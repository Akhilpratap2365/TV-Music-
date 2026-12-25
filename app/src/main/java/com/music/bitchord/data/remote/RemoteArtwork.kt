package com.music.bitchord.data.remote

import com.music.bitchord.data.LocalArtworkDecoration
import java.net.URLDecoder
import java.util.Locale

/**
 * Picks a track's cover from the pictures filed beside it, inside child artwork
 * subfolders (`Artwork`, `Covers`, `Scans`, `Art`), or in the parent album folder
 * for multi-disc layouts (`CD 01`, `Disc 1`, `Disk 02`, ...). Shared by every
 * remote file library (WebDAV, SMB).
 */
object RemoteArtwork {

    private val preferredStems = listOf("cover", "folder", "front", "albumart", "album", "artwork")
    private val discouragedTokens = listOf(
        "back", "rear", "booklet", "inside", "disc", "disk", "cd", "logo", "artist", "banner",
    )
    private val artworkSubfolders = listOf("artwork", "art", "covers", "cover", "scans")

    fun pick(siblingUrls: List<String>): String? {
        if (siblingUrls.isEmpty()) return null
        return siblingUrls.sortedWith(
            compareBy(
                { url -> rank(stem(url)) },
                { stem(it) },
            ),
        ).first()
    }

    /**
     * Normalizes a remote directory key (SMB or WebDAV) to a lowercase,
     * forward-slash-delimited path without trailing slashes so case-insensitive
     * artwork subfolder and parent lookups stay O(1) without double-decoding
     * literal `%` sequences in folder names.
     */
    fun normalizeDirKey(rawDirKey: String, decodePercent: Boolean = false): String {
        val slashNorm = rawDirKey.replace('\\', '/').trimEnd('/')
        val base = if (decodePercent) decodePathSafe(slashNorm) else slashNorm
        return base.lowercase(Locale.ROOT)
    }

    /**
     * Resolves the best folder cover for a track residing in [dirKey] from [artByDir]:
     * 1. Direct directory (`artByDir[dirKey]`)
     * 2. Direct child artwork subfolders (`Artwork`, `Art`, `Covers`, `Cover`, `Scans`)
     * 3. When the leaf folder is a disc subfolder (`CD 01`, `Disc 1`, `Disk 02`, ...),
     *    the parent album folder and its artwork subfolders.
     */
    fun pickForTrack(dirKey: String, artByDir: Map<String, List<String>>): String? {
        if (artByDir.isEmpty()) return null
        val exactDir = dirKey.replace('\\', '/').trimEnd('/')
        val normDir = exactDir.lowercase(Locale.ROOT)

        lookupDir(exactDir, normDir, artByDir)?.let { return it }
        lookupArtworkSubfolders(exactDir, normDir, artByDir)?.let { return it }

        val rawLeaf = exactDir.substringAfterLast('/')
        val isDisc = rawLeaf.isNotEmpty() && (
            LocalArtworkDecoration.isDiscSubfolderName(rawLeaf) ||
                ('%' in rawLeaf && LocalArtworkDecoration.isDiscSubfolderName(decodePathSafe(rawLeaf)))
            )
        if (!isDisc) {
            return null
        }

        val hasSlash = '/' in exactDir
        val parentExact = if (hasSlash) exactDir.substringBeforeLast('/') else ""
        val parentNorm = parentExact.lowercase(Locale.ROOT)
        lookupDir(parentExact, parentNorm, artByDir)?.let { return it }
        return lookupArtworkSubfolders(parentExact, parentNorm, artByDir)
    }

    private fun lookupDir(
        exactDir: String,
        normDir: String,
        artByDir: Map<String, List<String>>,
    ): String? {
        val urls = artByDir[normDir] ?: artByDir[exactDir]
        return if (urls.isNullOrEmpty()) null else pick(urls)
    }

    private fun lookupArtworkSubfolders(
        exactDir: String,
        normDir: String,
        artByDir: Map<String, List<String>>,
    ): String? {
        val candidates = mutableListOf<String>()
        for (sub in artworkSubfolders) {
            val normChild = if (normDir.isEmpty()) sub else "$normDir/$sub"
            artByDir[normChild]?.let(candidates::addAll)
            if (exactDir != normDir) {
                val exactChildLower = if (exactDir.isEmpty()) sub else "$exactDir/$sub"
                if (exactChildLower != normChild) {
                    artByDir[exactChildLower]?.let(candidates::addAll)
                }
                val titleSub = sub.replaceFirstChar { it.uppercase(Locale.ROOT) }
                val exactChildTitle = if (exactDir.isEmpty()) titleSub else "$exactDir/$titleSub"
                artByDir[exactChildTitle]?.let(candidates::addAll)
            }
        }
        return pick(candidates)
    }

    private fun rank(stem: String): Int {
        val exactPreferred = preferredStems.indexOf(stem)
        if (exactPreferred >= 0) return exactPreferred
        if (discouragedTokens.any { token -> stem.contains(token) }) return 1_000
        val prefixPreferred = preferredStems.indexOfFirst { stem.startsWith(it) }
        if (prefixPreferred >= 0) return 10 + prefixPreferred
        return 100
    }

    private fun decodePathSafe(value: String): String = runCatching {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(value)

    private fun stem(fileUrl: String): String =
        decodePathSafe(fileUrl.trimEnd('/').substringAfterLast('/'))
            .substringBeforeLast('.')
            .lowercase(Locale.ROOT)
}
