package com.music.bitchord.data.sources

import android.security.NetworkSecurityPolicy
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.CleartextGuard
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Whether Android and ReChord's build policy allow plain HTTP to [url]'s host.
 *
 * Delegates host classification to [CleartextGuard.isPrivateOrLocalHost] so
 * UI validation and OkHttp network enforcement share one source of truth.
 */
internal fun cleartextPermitted(url: String): Boolean {
    val trimmed = url.trim()
    val host = trimmed.toHttpUrlOrNull()?.host
        ?: return !trimmed.startsWith("http://", ignoreCase = true)
    val osPermitted = runCatching {
        NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)
    }.getOrDefault(true)
    if (!osPermitted) return false
    if (BuildConfig.FLAVOR == "dev") return true
    return CleartextGuard.isPrivateOrLocalHost(host)
}

internal fun isPrivateOrTailscaleHost(rawHost: String): Boolean =
    CleartextGuard.isPrivateOrLocalHost(rawHost)
