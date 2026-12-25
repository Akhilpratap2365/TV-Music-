package com.music.bitchord.data.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import com.music.bitchord.BuildConfig
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Anonymous active-device ping, throttled to at most once per UTC day with failure backoff.
 * Sends only a one-way salted SHA-256 of the app-scoped Android ID so
 * reinstalls are not double-counted and no personal information leaves the device.
 */
object AppTelemetry {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var engine: AppTelemetryEngine? = null

    fun pingIfDue(context: Context) {
        val baseUrl = httpsUrl(BuildConfig.STATS_API_URL) ?: return
        val instance = engine ?: synchronized(this) {
            engine ?: AppTelemetryEngine(
                store = PrefsTelemetryStore(
                    context = context.applicationContext,
                    prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                ),
                sendPing = { id -> postPing(baseUrl, id) },
                now = System::currentTimeMillis,
            ).also { engine = it }
        }
        scope.launch {
            runCatching { instance.pingIfDue() }
        }
    }

    internal fun hashDeviceSeed(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((SALT + seed).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun httpsUrl(raw: String): URL? = runCatching {
        val uri = URI(raw.trim())
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null)
        uri.toURL()
    }.getOrNull()

    private fun postPing(baseUrl: URL, id: String): PingOutcome = runCatching {
        val endpoint = URL(baseUrl.toString().trimEnd('/') + "/api/stats/ping")
        val connection = endpoint.openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("id", id).toString().toByteArray(Charsets.UTF_8)
            connection.outputStream.use { it.write(body) }
            if (connection.responseCode in 200..299) PingOutcome.SUCCESS else PingOutcome.SERVER_ERROR
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(PingOutcome.NETWORK_ERROR)

    private class PrefsTelemetryStore(
        private val context: Context,
        private val prefs: SharedPreferences,
    ) : TelemetryStore {
        override var lastPingMs: Long
            get() = prefs.getLong(KEY_LAST_PING_MS, 0L)
            set(value) = prefs.edit().putLong(KEY_LAST_PING_MS, value).apply()

        override var retryAfterMs: Long
            get() = prefs.getLong(KEY_RETRY_AFTER_MS, 0L)
            set(value) = prefs.edit().putLong(KEY_RETRY_AFTER_MS, value).apply()

        @SuppressLint("HardwareIds")
        override fun deviceId(): String {
            val androidId = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            val seed = androidId ?: run {
                val existing = prefs.getString(KEY_FALLBACK_ID, null)?.takeIf { it.isNotBlank() }
                existing ?: UUID.randomUUID().toString().also {
                    prefs.edit().putString(KEY_FALLBACK_ID, it).apply()
                }
            }
            return hashDeviceSeed(seed)
        }
    }

    private const val PREFS_NAME = "bitchord_settings"
    private const val SALT = "rechord-stats-v1:"
    internal const val KEY_LAST_PING_MS = "telemetry_last_ping_ms"
    internal const val KEY_RETRY_AFTER_MS = "telemetry_retry_after_ms"
    internal const val KEY_FALLBACK_ID = "telemetry_fallback_id"
}

internal enum class PingOutcome {
    SUCCESS,
    SERVER_ERROR,
    NETWORK_ERROR,
}

internal interface TelemetryStore {
    var lastPingMs: Long
    var retryAfterMs: Long
    fun deviceId(): String
}

internal class AppTelemetryEngine(
    private val store: TelemetryStore,
    private val sendPing: (String) -> PingOutcome,
    private val now: () -> Long,
) {
    private val mutex = Mutex()
    private var networkRetryAfterMs: Long = 0L

    suspend fun pingIfDue(): Boolean = mutex.withLock {
        val current = now()
        val last = store.lastPingMs
        val sameUtcDay = last > 0L && (current / DAY_MS) == (last / DAY_MS)
        if (sameUtcDay) return false
        val serverRetryAfter = store.retryAfterMs
        if (serverRetryAfter > current && serverRetryAfter <= current + SERVER_ERROR_BACKOFF_MS) {
            return false
        }
        if (networkRetryAfterMs > current && networkRetryAfterMs <= current + NETWORK_ERROR_BACKOFF_MS) {
            return false
        }
        return when (sendPing(store.deviceId())) {
            PingOutcome.SUCCESS -> {
                store.lastPingMs = current
                if (store.retryAfterMs != 0L) store.retryAfterMs = 0L
                networkRetryAfterMs = 0L
                true
            }
            PingOutcome.SERVER_ERROR -> {
                store.retryAfterMs = current + SERVER_ERROR_BACKOFF_MS
                false
            }
            PingOutcome.NETWORK_ERROR -> {
                networkRetryAfterMs = current + NETWORK_ERROR_BACKOFF_MS
                false
            }
        }
    }

    internal companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val SERVER_ERROR_BACKOFF_MS = 6L * 60 * 60 * 1000
        const val NETWORK_ERROR_BACKOFF_MS = 15L * 60 * 1000
    }
}
