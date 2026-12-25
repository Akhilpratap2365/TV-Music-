package com.music.bitchord.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.music.bitchord.data.model.NOTIFICATION_ART_PX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Read-only [ContentProvider] serving downscaled, software-decoded cover art
 * under `content://${applicationId}.artwork/<sha256>` so Android Auto Coolwalk
 * split-screen / dashboard cards (which frequently drop remote `https://` and
 * custom-scheme `localcover:`/`file:`/`smb:` URIs) can open artwork reliably.
 *
 * Security invariants:
 * - Only read-only [openFile] (`"r"`) is supported; `query`/`insert`/`update`/`delete`
 *   are disabled.
 * - Only opaque 64-char lowercase hex SHA-256 keys previously registered by this
 *   process are accepted — arbitrary file paths or unapproved URLs cannot be opened.
 * - Cache files live inside `cacheDir/aa_artwork` with an 8 MiB LRU cap and are
 *   never populated on failed fetches.
 */
class ArtworkContentProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        context?.applicationContext?.let(::init)
        return true
    }

    override fun getType(uri: Uri): String? =
        if (isValidKey(uri.lastPathSegment)) "image/jpeg" else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only provider")
        val key = uri.lastPathSegment?.takeIf(::isValidKey)
            ?: throw FileNotFoundException("Invalid artwork key")
        // Enforce session registration before touching disk so external apps
        // cannot probe stale cache files by hashing guessed local/SMB URLs.
        val source = keyToSource[key]
            ?: throw FileNotFoundException("Unknown artwork key")
        val ctx = context?.applicationContext ?: appContext
            ?: throw FileNotFoundException("Provider context unavailable")
        val cacheDir = cacheDirectory(ctx)
        val cached = File(cacheDir, "$key.jpg")
        if (cached.isFile && cached.length() > 0L) {
            cached.setLastModified(System.currentTimeMillis())
            return ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val written = fetchAndCacheJpeg(ctx, source, cached)
            ?: throw FileNotFoundException("Artwork fetch failed")
        return ParcelFileDescriptor.open(written, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        private const val DIR_NAME = "aa_artwork"
        private const val MAX_KEY_ENTRIES = 1_024
        private const val MAX_DISK_BYTES = 8L * 1024L * 1024L
        private const val FETCH_TIMEOUT_MS = 10_000L
        private const val JPEG_QUALITY = 90
        private val KEY_REGEX = Regex("^[0-9a-f]{64}$")

        @Volatile
        private var appContext: Context? = null

        @Volatile
        private var authority: String? = null

        private val trimExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ReChord-ArtworkProviderTrim").apply { isDaemon = true }
        }

        private val keyToSource: MutableMap<String, String> = Collections.synchronizedMap(
            object : LinkedHashMap<String, String>(MAX_KEY_ENTRIES, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
                    size > MAX_KEY_ENTRIES
            },
        )

        fun init(context: Context) {
            val app = context.applicationContext
            appContext = app
            authority = "${app.packageName}.artwork"
        }

        internal fun isValidKey(key: String?): Boolean =
            key != null && KEY_REGEX.matches(key)

        internal fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            val out = CharArray(digest.size * 2)
            val hex = "0123456789abcdef"
            for (i in digest.indices) {
                val b = digest[i].toInt() and 0xFF
                out[i * 2] = hex[b ushr 4]
                out[i * 2 + 1] = hex[b and 0x0F]
            }
            return String(out)
        }

        /**
         * Returns a `content://<pkg>.artwork/<sha256>` proxy URI for [rawUri]
         * when running inside Android, or parses [rawUri] directly in unit tests
         * where [init] has not been called.
         */
        fun proxyUriOrOriginal(rawUri: String?): Uri? {
            val trimmed = rawUri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val auth = authority ?: return Uri.parse(trimmed)
            val prefix = "content://$auth/"
            if (trimmed.startsWith(prefix)) return Uri.parse(trimmed)
            val key = sha256Hex(trimmed)
            keyToSource[key] = trimmed
            return Uri.parse("$prefix$key")
        }

        /** True when [uri] points at this app's [ArtworkContentProvider]. */
        fun isProxyUri(uri: Uri?): Boolean {
            val auth = authority ?: return false
            return uri != null && uri.scheme == "content" && uri.authority == auth
        }

        /**
         * Unwraps a proxy URI back to the original artwork URL/URI for in-app UI,
         * Google Cast, Wear OS, Discord RPC, and queue persistence.
         */
        fun resolveOriginal(uri: Uri?): String? {
            if (uri == null) return null
            if (isProxyUri(uri)) {
                val key = uri.lastPathSegment?.takeIf(::isValidKey) ?: return null
                return keyToSource[key]
            }
            return uri.toString()
        }

        /**
         * Unwraps [uri], preferring a live non-proxy URI directly and using
         * [fallbackExtra] only when [uri] is a proxy URI whose in-memory key
         * was evicted or lost across a process restart. If [uri] is null (e.g.
         * artwork was explicitly cleared), returns null rather than resurrecting
         * a stale extra.
         */
        fun resolveOriginal(uri: Uri?, fallbackExtra: String?): String? {
            if (uri == null) return null
            if (!isProxyUri(uri)) return uri.toString()
            return resolveOriginal(uri) ?: fallbackExtra?.takeIf { it.isNotBlank() }?.also { recovered ->
                // Re-register the key for this session so external Android Auto
                // openFile() calls can resolve it after a warm process restart.
                uri.lastPathSegment?.takeIf(::isValidKey)?.let { key ->
                    if (sha256Hex(recovered) == key) keyToSource[key] = recovered
                }
            }
        }

        /** Clears cached Android Auto artwork files on memory pressure. */
        fun trimCache(context: Context) {
            val dir = File(context.cacheDir, DIR_NAME)
            trimExecutor.execute {
                runCatching {
                    dir.listFiles()?.forEach { it.delete() }
                }
            }
        }

        private fun cacheDirectory(context: Context): File =
            File(context.cacheDir, DIR_NAME).apply { mkdirs() }

        private fun fetchAndCacheJpeg(context: Context, source: String, target: File): File? {
            val bitmap = runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                    runCatching {
                        val request = ImageRequest.Builder(context)
                            .data(source)
                            .size(NOTIFICATION_ART_PX)
                            .allowHardware(false)
                            .build()
                        val result = SingletonImageLoader.get(context).execute(request)
                        (result as? SuccessResult)?.image?.toBitmap()
                    }.getOrNull()
                }
            } ?: return null

            val software = if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else {
                bitmap
            }
            val tmp = File(target.parentFile, "${target.name}.${Thread.currentThread().id}.tmp")
            return try {
                val ok = tmp.outputStream().use { out ->
                    software.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                }
                if (!ok || tmp.length() <= 0L) {
                    tmp.delete()
                    null
                } else {
                    // POSIX rename(2) replaces target atomically without a delete-then-rename
                    // window where concurrent Binder openFile() calls could hit FileNotFoundException.
                    if (tmp.renameTo(target)) {
                        evictLruIfNeeded(target.parentFile)
                        target
                    } else {
                        tmp.delete()
                        null
                    }
                }
            } catch (_: Throwable) {
                tmp.delete()
                null
            } finally {
                if (software !== bitmap) software.recycle()
            }
        }

        private fun evictLruIfNeeded(dir: File?) {
            val files = dir?.listFiles()?.filter { it.isFile && it.name.endsWith(".jpg") } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_DISK_BYTES) return
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= MAX_DISK_BYTES) break
                val size = file.length()
                if (file.delete()) total -= size
            }
        }
    }
}
