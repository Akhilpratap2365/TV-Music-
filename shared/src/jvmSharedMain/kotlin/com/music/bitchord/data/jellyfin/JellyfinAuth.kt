package com.music.bitchord.data.jellyfin

/**
 * In-memory credentials for [com.music.bitchord.data.Http]'s interceptor and
 * Coil cover loads.
 *
 * Held outside SharedPreferences so the network layer never touches storage:
 * [com.music.bitchord.data.settings.AppSettings] publishes here on init and
 * on every Jellyfin edit. Stored as a single immutable snapshot so concurrent
 * server switches can never pair one server's host/port with another's token.
 */
object JellyfinAuth {

    private data class Credentials(
        val isHttps: Boolean,
        val host: String,
        val port: Int,
        val token: String,
        val userId: String?,
    )

    @Volatile private var state: Credentials? = null

    val isHttps: Boolean? get() = state?.isHttps
    val host: String? get() = state?.host
    val port: Int? get() = state?.port
    val token: String? get() = state?.token
    val userId: String? get() = state?.userId

    fun update(host: String?, port: Int?, isHttps: Boolean = true, token: String?, userId: String?) {
        val cleanToken = token?.trim()?.takeIf { isValidHeaderToken(it) }
        state = if (host != null && port != null && cleanToken != null) {
            Credentials(isHttps = isHttps, host = host, port = port, token = cleanToken, userId = userId)
        } else {
            null
        }
    }

    private fun isValidHeaderToken(value: String): Boolean =
        value.isNotEmpty() && value.all { ch -> ch.code in 0x21..0x7E }

    /** Atomically checks scheme+host+port and returns the matching session token, or null. */
    fun tokenFor(requestHost: String, requestPort: Int, requestIsHttps: Boolean): String? {
        val current = state ?: return null
        if (current.isHttps != requestIsHttps) return null
        val normalizedHost = requestHost.removePrefix("[").removeSuffix("]")
        return if (normalizedHost.equals(current.host, ignoreCase = true) && requestPort == current.port) {
            current.token
        } else {
            null
        }
    }

    fun shouldAuthorize(requestHost: String, requestPort: Int, requestIsHttps: Boolean): Boolean =
        tokenFor(requestHost, requestPort, requestIsHttps) != null
}
