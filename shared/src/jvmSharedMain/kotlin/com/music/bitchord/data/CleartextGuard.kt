package com.music.bitchord.data

import okhttp3.HttpUrl
import okhttp3.Interceptor
import java.io.IOException
import java.util.Locale

/**
 * Enforces ReChord's cleartext HTTP policy on the shared OkHttp transports
 * ([Http], Coil artwork, and Listen Together). Release builds enable
 * `usesCleartextTraffic` in the manifest only because Android's XML
 * network-security config cannot express CIDR ranges (such as RFC 1918 LANs
 * or Tailscale's `100.64.0.0/10`); this guard restricts plain HTTP in `prod`
 * to private, Tailscale, loopback, and local-DNS hosts while keeping public
 * internet hosts HTTPS-only.
 */
object CleartextGuard {

    /** Set to `true` by the `dev` flavor at app startup; `false` by default. */
    @Volatile
    var allowAllCleartext: Boolean = false

    fun isAllowed(url: HttpUrl): Boolean =
        url.isHttps || allowAllCleartext || isPrivateOrLocalHost(url.host)

    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (!isAllowed(request.url)) {
            throw IOException("Cleartext HTTP to ${request.url.host} is blocked by network policy")
        }
        chain.proceed(request)
    }

    /**
     * Returns `true` when [rawHost] is a private LAN, Tailscale/CGNAT,
     * loopback, link-local, or local-network hostname, using pure parsing with
     * zero DNS lookups.
     */
    fun isPrivateOrLocalHost(rawHost: String): Boolean {
        val trimmed = rawHost.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .substringBefore('%')
            .lowercase(Locale.ROOT)
        val hadTrailingDot = trimmed.endsWith('.')
        val host = trimmed.trimEnd('.')
        if (host.isEmpty()) return false
        if (host == "localhost") return true

        parseIpv4Octets(host)?.let { return isPrivateIpv4(it) }

        if (':' in host) {
            if (host.startsWith("::ffff:")) {
                val tail = host.removePrefix("::ffff:")
                parseIpv4Octets(tail)?.let { return isPrivateIpv4(it) }
                parseMappedIpv4Hex(tail)?.let { return isPrivateIpv4(it) }
            }
            if (host == "::1" || host == "0:0:0:0:0:0:0:1") return true
            val first = host.substringBefore(':').takeIf { it.isNotEmpty() }?.toIntOrNull(16) ?: return false
            return (first and 0xfe00) == 0xfc00 || (first and 0xffc0) == 0xfe80
        }

        if ('.' !in host) {
            if (hadTrailingDot) return false
            // Reject integer/hex IP encodings (e.g. 134744072 or 0x08080808).
            if (host.all { it in '0'..'9' } || host.startsWith("0x")) return false
            return true
        }
        return LOCAL_SUFFIXES.any { host.endsWith(it) }
    }

    private fun isPrivateIpv4(octets: List<Int>): Boolean {
        val (a, b, _, _) = octets
        return a == 127 ||
            a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127)
    }

    private fun parseIpv4Octets(host: String): List<Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        return parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toInt()
            if (value !in 0..255) return null
            value
        }
    }

    private fun parseMappedIpv4Hex(tail: String): List<Int>? {
        val parts = tail.split(':')
        if (parts.size != 2) return null
        val hi = parts[0].toIntOrNull(16)?.takeIf { it in 0..0xffff } ?: return null
        val lo = parts[1].toIntOrNull(16)?.takeIf { it in 0..0xffff } ?: return null
        return listOf(hi ushr 8, hi and 0xff, lo ushr 8, lo and 0xff)
    }

    internal val LOCAL_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".lan",
        ".home",
        ".home.arpa",
        ".internal",
        ".localdomain",
        ".ts.net",
    )
}
