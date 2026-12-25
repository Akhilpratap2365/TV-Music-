package com.music.bitchord.data.discord

import android.os.Build
import com.my.kizzy.gateway.entities.Properties
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.UUID

/**
 * The `X-Super-Properties` header and client identity matching Discord's own
 * Android client, used on OkHttp gateway and `/external-assets` calls.
 *
 * Android OkHttp speaks native Android/Conscrypt TLS with no browser cookies or
 * `Origin` header — matching Discord's native Android client transport rather
 * than Chrome Web. Spoofing Chrome Web headers/properties over OkHttp trips
 * Discord's anti-abuse session checks seconds after `READY`.
 *
 * The UUIDs are generated once per process and cached: rotating them per
 * request is exactly what a real client never does.
 */
object SuperProperties {
    private const val CLIENT_VERSION = "314.13 - Stable"
    private const val CLIENT_BUILD_NUMBER = 314013
    private const val RELEASE_CHANNEL = "googleRelease"

    val device: String
        get() = Build.DEVICE?.takeIf { it.isNotBlank() } ?: "Generic Android Device"

    const val userAgent: String = Properties.DEFAULT_ANDROID_USER_AGENT

    val gatewayProperties: Properties
        get() = Properties(
            os = "Android",
            browser = "Discord Android",
            device = device,
        )

    // Lazy loaded properties to avoid re-generating UUIDs per request.
    val superProperties: JSONObject by lazy {
        JSONObject().apply {
            put("os", "Android")
            put("browser", "Discord Android")
            put("device", device)
            put("system_locale", Locale.getDefault().toString())
            put("client_version", CLIENT_VERSION)
            put("release_channel", RELEASE_CHANNEL)
            put("device_vendor_id", UUID.randomUUID().toString())
            put("client_uuid", UUID.randomUUID().toString())
            put("client_launch_id", UUID.randomUUID().toString())
            put("os_version", Build.VERSION.RELEASE.orEmpty())
            put("os_sdk_version", Build.VERSION.SDK_INT.toString())
            put("client_build_number", CLIENT_BUILD_NUMBER)
            put("client_event_source", JSONObject.NULL)
            put("design_id", 0)
        }
    }

    val superPropertiesBase64: String by lazy {
        Base64.getEncoder().encodeToString(
            superProperties.toString().toByteArray(StandardCharsets.UTF_8),
        )
    }
}
