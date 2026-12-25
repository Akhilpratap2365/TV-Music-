package com.music.bitchord.data.jellyfin

import coil3.intercept.Interceptor
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageResult
import java.net.URI

/**
 * Attaches the Jellyfin session token (`X-Emby-Token`) to cover loads aimed
 * at the configured server host and port.
 *
 * Sibling to [com.music.bitchord.data.webdav.WebDavCoilAuth]: Coil uses its
 * own transport and does not pass through [com.music.bitchord.data.Http]'s
 * interceptor.
 */
class JellyfinCoilAuth : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val token = tokenFor(request.data, request.httpHeaders) ?: return chain.proceed()
        val headers = NetworkHeaders.Builder(request.httpHeaders)
            .set("X-Emby-Token", token)
            .build()
        return chain.withRequest(request.newBuilder().httpHeaders(headers).build()).proceed()
    }

    companion object {
        fun tokenFor(data: Any?, headers: NetworkHeaders = NetworkHeaders.EMPTY): String? {
            if (headers["X-Emby-Token"] != null) return null
            val url = when (data) {
                is String -> data
                is coil3.Uri -> data.toString()
                is android.net.Uri -> data.toString()
                is URI -> data.toString()
                else -> return null
            }.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
                ?: return null
            val parsed = runCatching { URI(url) }.getOrNull() ?: return null
            val host = parsed.host ?: return null
            val port = if (parsed.port in 1..65535) parsed.port else JellyfinConfig.defaultPort(parsed.scheme)
            val isHttps = parsed.scheme.equals("https", ignoreCase = true)
            return JellyfinAuth.tokenFor(host, port, isHttps)
        }
    }
}
