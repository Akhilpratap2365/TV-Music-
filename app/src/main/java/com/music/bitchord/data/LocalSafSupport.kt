package com.music.bitchord.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.music.bitchord.data.model.Song
import java.net.URLDecoder
import java.util.Locale

/**
 * Shared Storage Access Framework (SAF) helpers for non-POSIX document trees
 * (removable SD cards, USB OTG/MTP mounts, and third-party [android.provider.DocumentsProvider]s).
 */
internal object LocalSafSupport {

    /**
     * True when [uri] is a SAF `DocumentsProvider` URI (e.g. `com.android.externalstorage.documents`,
     * USB/MTP document providers, or any `content://<authority>/tree/...` or `/document/...`),
     * explicitly excluding MediaStore (`media`, `<userId>@media`) and generic non-SAF content
     * providers such as `downloads`.
     */
    fun isSafDocumentUri(uri: String?): Boolean {
        if (uri.isNullOrBlank() || !uri.startsWith("content://")) return false
        val afterScheme = uri.removePrefix("content://")
        val authority = afterScheme.substringBefore('/').lowercase(Locale.ROOT)
        if (authority.isEmpty() || authority == "media" || authority.endsWith("@media")) return false
        val path = afterScheme.substringAfter('/', "")
        return authority.endsWith(".documents") ||
            path.startsWith("tree/") ||
            path.startsWith("document/") ||
            path.contains("/document/")
    }

    /**
     * Queries [DocumentsContract.Document.COLUMN_LAST_MODIFIED] for [uri], returning
     * `null` if unavailable or zero so callers can fall back safely.
     */
    fun queryDocumentLastModified(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                cursor.getLong(0).takeIf { it > 0L }
            } else {
                null
            }
        }
    }.getOrNull()

    /**
     * True when this app already holds a persisted writable SAF grant covering
     * [documentUri] (never opens an `"rw"` descriptor probe, avoiding side effects
     * on MTP/USB providers).
     */
    fun hasWritableSafGrantFor(context: Context, documentUri: Uri): Boolean {
        if (!isSafDocumentUri(documentUri.toString())) return false
        val resolver = context.contentResolver
        val raw = documentUri.toString()
        return runCatching {
            val docId = runCatching { DocumentsContract.getDocumentId(documentUri) }.getOrNull()
            resolver.persistedUriPermissions.any { perm ->
                if (!perm.isWritePermission) return@any false
                val granted = perm.uri
                if (granted == documentUri) return@any true
                if (granted.authority != documentUri.authority) return@any false
                val grantedStr = granted.toString()
                if (raw.startsWith("$grantedStr/")) return@any true
                val treeId = runCatching { DocumentsContract.getTreeDocumentId(granted) }.getOrNull()
                if (treeId != null && docId != null) {
                    docId == treeId || docId.startsWith("$treeId/") ||
                        (treeId.endsWith(":") && docId.startsWith(treeId))
                } else {
                    false
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Extracts previously discovered sidecar cover sources (`content://...` or `file:...`)
     * from an existing `localcover:` artwork URL on [song], preserving SAF folder covers
     * after tag/artwork rewrites when [Song.localPath] is non-POSIX (`/saf/...`).
     *
     * Uses pure-JVM percent decoding so it works identically in JVM unit tests and Android.
     */
    fun extractExistingSidecarCovers(song: Song): List<LocalArtwork.SidecarCover> {
        val raw = song.localAlbumArtwork?.takeIf { it.startsWith(LocalArtwork.PREFIX) }
            ?: song.thumbnailUrl?.takeIf { it.startsWith(LocalArtwork.PREFIX) }
            ?: return emptyList()
        return extractSidecarCoversFromUrl(raw)
    }

    internal fun extractSidecarCoversFromUrl(localCoverUrl: String): List<LocalArtwork.SidecarCover> {
        if (!localCoverUrl.startsWith(LocalArtwork.PREFIX)) return emptyList()
        val encodedParts = localCoverUrl.removePrefix(LocalArtwork.PREFIX).split('|')
        if (encodedParts.size < 2) return emptyList()
        val revDecoded = percentDecode(encodedParts[0])
        val parsedSignatures = parseRevisionSignatures(revDecoded)
        val remainingSignatures = parsedSignatures.toMutableList()
        val sidecarSources = encodedParts.drop(1)
            .map(::percentDecode)
            .filter { src ->
                src.isNotBlank() &&
                    !src.startsWith("embedded:") &&
                    !src.startsWith("mediastore:") &&
                    (src.startsWith("content://") || src.startsWith("file:"))
            }
            .distinct()
        if (sidecarSources.isEmpty()) return emptyList()
        return sidecarSources.map { source ->
            val fileName = source.substringAfterLast('/').substringAfterLast(':').ifBlank { "cover.jpg" }
            val matchedIdx = remainingSignatures.indexOfFirst { sig ->
                sig.substringBefore(':').equals(fileName, ignoreCase = true)
            }
            val signature = if (matchedIdx >= 0) {
                remainingSignatures.removeAt(matchedIdx)
            } else {
                "$fileName:0:0"
            }
            LocalArtwork.SidecarCover(source = source, signature = signature)
        }
    }

    private fun parseRevisionSignatures(revDecoded: String): List<String> {
        // Format: "r<version>:<modifiedMs>:<sizeBytes>:<sig1>, <sig2>, ..."
        var colonCount = 0
        var idx = -1
        for (i in revDecoded.indices) {
            if (revDecoded[i] == ':') {
                colonCount++
                if (colonCount == 3) {
                    idx = i + 1
                    break
                }
            }
        }
        if (idx < 0 || idx >= revDecoded.length) return emptyList()
        val tail = revDecoded.substring(idx).trim()
        if (tail.isEmpty()) return emptyList()
        return tail.split(", ").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun percentDecode(value: String): String = runCatching {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(value)
}
