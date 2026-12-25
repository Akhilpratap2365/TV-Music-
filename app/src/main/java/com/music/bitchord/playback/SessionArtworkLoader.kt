package com.music.bitchord.playback

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import coil3.SingletonImageLoader
import com.music.bitchord.data.Http
import com.music.bitchord.data.jellyfin.JellyfinAuth
import com.music.bitchord.data.jellyfin.JellyfinConfig
import com.music.bitchord.data.model.NOTIFICATION_ART_PX
import com.music.bitchord.data.webdav.WebDavAuth
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.future

/**
 * Routes local, SMB, cached file, Android Auto proxy, and authenticated WebDAV
 * covers through Coil (with software bitmaps so system/Android Auto Binder IPC
 * never chokes on `HARDWARE` bitmaps), delegating direct public artwork URLs
 * to Media3's loader backed by our OkHttp client (redirects + Secure DNS).
 */
@UnstableApi
internal class SessionArtworkLoader(
    private val context: Context,
    private val scope: CoroutineScope,
    private val delegate: BitmapLoader = DataSourceBitmapLoader.Builder(context)
        .setDataSourceFactory(DefaultDataSource.Factory(context, OkHttpDataSource.Factory(Http.client)))
        .setMaximumOutputDimension(NOTIFICATION_ART_PX)
        .build(),
) : BitmapLoader by delegate {

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val proxySource = if (ArtworkContentProvider.isProxyUri(uri)) {
            ArtworkContentProvider.resolveOriginal(uri)
        } else {
            null
        }
        val effectiveUri = proxySource?.let(Uri::parse) ?: uri
        if (proxySource == null && !shouldLoadWithCoil(effectiveUri)) {
            return delegate.loadBitmap(effectiveUri)
        }
        return scope.future(Dispatchers.IO) {
            val request = ImageRequest.Builder(context)
                .data(effectiveUri.toString())
                .size(NOTIFICATION_ART_PX)
                .allowHardware(false)
                .build()
            val result = SingletonImageLoader.get(context).execute(request)
            val loaded = (result as? SuccessResult)?.image?.toBitmap()
                ?: error("Session artwork could not be loaded: ${effectiveUri.scheme}")
            ensureSoftwareBitmap(loaded)
        }
    }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        val uri = metadata.artworkUri
        if (metadata.artworkData == null && uri != null) {
            if (ArtworkContentProvider.isProxyUri(uri)) {
                val resolved = ArtworkContentProvider.resolveOriginal(
                    uri,
                    metadata.extras?.getString(EXTRA_ORIGINAL_ARTWORK_URI),
                )
                return loadBitmap(resolved?.let(Uri::parse) ?: uri)
            }
            if (shouldLoadWithCoil(uri)) {
                return loadBitmap(uri)
            }
        }
        return delegate.loadBitmapFromMetadata(metadata)
    }

    companion object {
        internal fun ensureSoftwareBitmap(bitmap: Bitmap): Bitmap =
            if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
            } else {
                bitmap
            }

        internal fun shouldLoadWithCoil(uri: Uri): Boolean {
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "localcover" || scheme == "smb" || scheme == "file" || scheme == "content") return true
            if (scheme == "http" || scheme == "https") {
                val host = uri.host ?: return false
                val port = if (uri.port in 1..65535) uri.port else JellyfinConfig.defaultPort(scheme)
                val isHttps = scheme.equals("https", ignoreCase = true)
                return WebDavAuth.shouldAuthorize(host) || JellyfinAuth.shouldAuthorize(host, port, isHttps)
            }
            return false
        }
    }
}
