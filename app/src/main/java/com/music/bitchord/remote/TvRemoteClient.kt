package com.music.bitchord.remote

import android.content.Context
import android.net.Uri
import android.os.Build
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppMusicSource
import com.music.bitchord.data.settings.AppMusicSourceStore
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class TvQueueTrack(
    val index: Int,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
)

data class TvRemoteState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val baseUrl: String = "",
    val token: String = "",
    val tvIp: String = "",
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: Int = 0,
    val shuffleEnabled: Boolean = false,
    val tvSource: AppMusicSource = AppMusicSource.YOUTUBE_MUSIC,
    val upNext: List<TvQueueTrack> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Native Wi-Fi remote client for TV Music+.
 * - Instant 1-scan QR connect with zero copying and zero "Session Expired" lockouts.
 * - Exclusive single-device lock: if another device is already connected to TV, refuses with a clear message.
 * - Auto-syncs phone's active music source to match the TV's running source right when connecting.
 * - Streams downloaded & local phone songs directly to TV over home Wi-Fi via PhoneMediaBridgeServer.
 * - Runs TvRemoteNotificationService for native Android notification shade & lock-screen controls.
 */
object TvRemoteClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    private val clientId: String = UUID.randomUUID().toString().replace("-", "").take(16)
    private val clientName: String = (Build.MODEL ?: "Android Device").trim().ifBlank { "Android Device" }

    private val _state = MutableStateFlow(TvRemoteState())
    val state: StateFlow<TvRemoteState> = _state.asStateFlow()

    val isConnected: Boolean get() = _state.value.connected

    private var pollJob: Job? = null
    private var settingsSyncJob: Job? = null
    @Volatile
    private var appContext: Context? = null

    private sealed class ConnectResult {
        data class Ok(val token: String, val tvSource: AppMusicSource, val tvIp: String) : ConnectResult()
        data class Locked(val message: String) : ConnectResult()
        data class Failed(val message: String) : ConnectResult()
    }

    fun connectFromInput(context: Context, rawInput: String) {
        appContext = context.applicationContext
        val parsed = parseTarget(rawInput)
        if (parsed == null) {
            _state.update {
                it.copy(
                    connecting = false,
                    errorMessage = "Invalid TV QR code or address. Make sure you scanned the QR from TV Music+.",
                )
            }
            return
        }
        val (baseUrl, token) = parsed
        pollJob?.cancel()
        _state.update {
            it.copy(
                connecting = true,
                errorMessage = null,
                statusMessage = "Connecting to TV...",
            )
        }
        scope.launch {
            when (val handshake = performConnectHandshake(baseUrl, token)) {
                is ConnectResult.Locked -> {
                    _state.update {
                        it.copy(
                            connected = false,
                            connecting = false,
                            statusMessage = null,
                            errorMessage = handshake.message,
                        )
                    }
                    return@launch
                }
                is ConnectResult.Failed -> {
                    _state.update {
                        it.copy(
                            connected = false,
                            connecting = false,
                            statusMessage = null,
                            errorMessage = handshake.message,
                        )
                    }
                    return@launch
                }
                is ConnectResult.Ok -> {
                    val activeToken = handshake.token.ifBlank { token }
                    val initialStatus = fetchStatus(baseUrl, activeToken)
                    val tvSource = initialStatus?.tvSource ?: handshake.tvSource
                    // Sync phone's active source to match TV's current source immediately upon connect
                    AppMusicSourceStore.setSource(tvSource)
                    appContext?.let { PhoneMediaBridgeServer.ensureStarted(it) }
                    _state.value = (initialStatus ?: TvRemoteState(
                        connected = true,
                        baseUrl = baseUrl,
                        token = activeToken,
                        tvIp = handshake.tvIp,
                        tvSource = tvSource,
                    )).copy(
                        connected = true,
                        connecting = false,
                        baseUrl = baseUrl,
                        token = initialStatus?.token?.ifBlank { activeToken } ?: activeToken,
                        statusMessage = "Connected to TV Music+",
                        errorMessage = null,
                    )
                    appContext?.let { TvRemoteNotificationService.startOrUpdate(it) }
                    startPolling()
                    startSettingsSync()
                }
            }
        }
    }

    fun disconnect(context: Context? = appContext) {
        val snap = _state.value
        pollJob?.cancel()
        pollJob = null
        settingsSyncJob?.cancel()
        settingsSyncJob = null
        _state.value = TvRemoteState()
        PhoneMediaBridgeServer.stop()
        (context ?: appContext)?.let { TvRemoteNotificationService.stop(it) }
        if (snap.connected && snap.baseUrl.isNotBlank()) {
            scope.launch {
                val form = FormBody.Builder()
                    .add("clientId", clientId)
                    .apply { if (snap.token.isNotBlank()) add("token", snap.token) }
                    .build()
                postForm(snap.baseUrl, snap.token, "/api/disconnect", form)
            }
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun sendAction(action: String, seekMs: Long? = null) {
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) return
        scope.launch {
            val form = FormBody.Builder()
                .add("action", action)
                .apply {
                    if (seekMs != null) add("ms", seekMs.coerceAtLeast(0L).toString())
                    if (snap.token.isNotBlank()) add("token", snap.token)
                }
                .build()
            postForm(snap.baseUrl, snap.token, "/api/action", form)
            delay(180)
            refreshOnce()
        }
    }

    fun setTvSource(source: AppMusicSource) {
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) return
        scope.launch {
            val form = FormBody.Builder()
                .add("source", source.id)
                .apply { if (snap.token.isNotBlank()) add("token", snap.token) }
                .build()
            if (postForm(snap.baseUrl, snap.token, "/api/source", form)) {
                _state.update { it.copy(tvSource = source) }
            }
        }
    }

    fun playOnTv(song: Song, onResult: ((Boolean) -> Unit)? = null) {
        sendTrackCommand("/api/play", song, onResult)
    }

    fun playQueueOnTv(
        songs: List<Song>,
        startIndex: Int,
        shuffle: Boolean = false,
        sourceTitle: String? = null,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        if (songs.isEmpty()) {
            onResult?.invoke(false)
            return
        }
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) {
            onResult?.invoke(false)
            return
        }
        val capped = songs.take(200)
        val safeStart = startIndex.coerceIn(0, capped.lastIndex)
        scope.launch {
            val arr = JSONArray()
            for (song in capped) {
                val bridgeUrl = resolveBridgeStreamUrl(song)
                val safeVideoId = song.videoId.ifBlank { "local:${song.title.hashCode()}" }
                val obj = JSONObject().apply {
                    put("videoId", safeVideoId)
                    put("title", song.title.take(200))
                    put("artist", song.artist.take(200))
                    song.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { put("thumbnailUrl", it) }
                    if (!bridgeUrl.isNullOrBlank()) put("streamUrl", bridgeUrl)
                }
                arr.put(obj)
            }
            val form = FormBody.Builder()
                .add("tracksJson", arr.toString())
                .add("startIndex", safeStart.toString())
                .add("shuffle", if (shuffle) "1" else "0")
                .apply {
                    sourceTitle?.takeIf { it.isNotBlank() }?.let { add("sourceTitle", it.take(200)) }
                    if (snap.token.isNotBlank()) add("token", snap.token)
                }
                .build()
            var ok = postForm(snap.baseUrl, snap.token, "/api/play_queue", form)
            if (!ok) {
                // Backwards-compatible fallback if TV app is on an older build without /api/play_queue
                val fallbackSong = capped[safeStart]
                val bridgeUrl = resolveBridgeStreamUrl(fallbackSong)
                val safeVideoId = fallbackSong.videoId.ifBlank { "local:${fallbackSong.title.hashCode()}" }
                val fallbackForm = FormBody.Builder()
                    .add("videoId", safeVideoId)
                    .add("title", fallbackSong.title.take(200))
                    .add("artist", fallbackSong.artist.take(200))
                    .apply {
                        fallbackSong.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { add("thumbnailUrl", it) }
                        if (!bridgeUrl.isNullOrBlank()) add("streamUrl", bridgeUrl)
                        if (snap.token.isNotBlank()) add("token", snap.token)
                    }
                    .build()
                ok = postForm(snap.baseUrl, snap.token, "/api/play", fallbackForm)
            }
            if (ok) {
                delay(250)
                refreshOnce()
            }
            if (onResult != null) {
                withContext(Dispatchers.Main) { onResult(ok) }
            }
        }
    }

    fun playNextOnTv(song: Song, onResult: ((Boolean) -> Unit)? = null) {
        sendTrackCommand("/api/play_next", song, onResult)
    }

    fun addToQueueOnTv(song: Song, onResult: ((Boolean) -> Unit)? = null) {
        sendTrackCommand("/api/add_queue", song, onResult)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex) return
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) return
        val reordered = snap.upNext.toMutableList()
        val fromPos = reordered.indexOfFirst { it.index == fromIndex }
        val toPos = reordered.indexOfFirst { it.index == toIndex }
        if (fromPos >= 0 && toPos >= 0) {
            val moved = reordered.removeAt(fromPos)
            reordered.add(toPos, moved)
            _state.update { it.copy(upNext = reordered) }
        }
        sendQueueCommand("move", fromIndex, toIndex)
    }

    fun removeQueueItem(index: Int) {
        sendQueueCommand("remove", index, index)
    }

    fun jumpQueueItem(index: Int) {
        sendQueueCommand("jump", index, index)
    }

    private fun resolveBridgeStreamUrl(song: Song): String? {
        val ctx = appContext ?: return null
        val localSource = song.localPath?.takeIf { it.isNotBlank() }
            ?: song.localUri?.takeIf { it.isNotBlank() }
            ?: Downloads.saved.value[song.videoId]?.takeIf { it.isNotBlank() }
            ?: return null
        return PhoneMediaBridgeServer.registerTrack(ctx, localSource)
    }

    private fun sendTrackCommand(path: String, song: Song, onResult: ((Boolean) -> Unit)?) {
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) {
            onResult?.invoke(false)
            return
        }
        scope.launch {
            val bridgeUrl = resolveBridgeStreamUrl(song)
            val safeVideoId = song.videoId.ifBlank { "local:${song.title.hashCode()}" }
            val form = FormBody.Builder()
                .add("videoId", safeVideoId)
                .add("title", song.title.take(200))
                .add("artist", song.artist.take(200))
                .apply {
                    song.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { add("thumbnailUrl", it) }
                    if (!bridgeUrl.isNullOrBlank()) add("streamUrl", bridgeUrl)
                    if (snap.token.isNotBlank()) add("token", snap.token)
                }
                .build()
            val ok = postForm(snap.baseUrl, snap.token, path, form)
            if (ok) {
                delay(250)
                refreshOnce()
            }
            if (onResult != null) {
                withContext(Dispatchers.Main) { onResult(ok) }
            }
        }
    }

    private fun sendQueueCommand(op: String, from: Int, to: Int) {
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) return
        scope.launch {
            val form = FormBody.Builder()
                .add("op", op)
                .add("from", from.toString())
                .add("to", to.toString())
                .apply { if (snap.token.isNotBlank()) add("token", snap.token) }
                .build()
            postForm(snap.baseUrl, snap.token, "/api/queue", form)
            delay(200)
            refreshOnce()
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var consecutiveFailures = 0
            while (isActive && _state.value.connected) {
                delay(1_500L)
                val ok = refreshOnce()
                if (ok) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= 6) {
                        _state.update {
                            it.copy(
                                statusMessage = "Reconnecting to TV...",
                                errorMessage = "TV connection paused. Make sure TV Music+ is open on the same Wi-Fi.",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun buildSettingsPairs(): List<Pair<String, String>> = listOf(
        "smartFadeEnabled" to if (AppSettings.smartFadeEnabled.value) "1" else "0",
        "crossfadeSeconds" to AppSettings.crossfadeSeconds.value.toString(),
        "automixPerformanceMode" to AppSettings.automixPerformanceMode.value.name,
        "autoplay" to if (AppSettings.autoplay.value) "1" else "0",
        "autoplayMode" to AppSettings.autoplayMode.value.name,
        "skipSilence" to if (AppSettings.skipSilence.value) "1" else "0",
        "audioQuality" to AppSettings.audioQualityWifi.value.name,
        "outputPcmMode" to AppSettings.outputPcmMode.value.name,
        "dolbyAtmos" to if (AppSettings.dolbyAtmos.value) "1" else "0",
        "equalizerEnabled" to if (AppSettings.equalizerEnabled.value) "1" else "0",
        "spatialAudio" to if (AppSettings.spatialAudio.value) "1" else "0",
        "loudnessNormalization" to if (AppSettings.loudnessNormalization.value) "1" else "0",
        "replayGainMode" to AppSettings.replayGainMode.value.name,
        "replayGainPreampDb" to AppSettings.replayGainPreampDb.value.toString(),
        "syncedLyrics" to if (AppSettings.syncedLyrics.value) "1" else "0",
        "lyricsStyle" to AppSettings.lyricsStyle.value.name,
        "autoTranslateLyrics" to if (AppSettings.autoTranslateLyrics.value) "1" else "0",
        "autoRomanizeLyrics" to if (AppSettings.autoRomanizeLyrics.value) "1" else "0",
        "swapTranslatedLyrics" to if (AppSettings.swapTranslatedLyrics.value) "1" else "0",
        "animatedCanvas" to if (AppSettings.animatedCanvas.value) "1" else "0",
        "showNerdStats" to if (AppSettings.showNerdStats.value) "1" else "0",
    )

    private fun startSettingsSync() {
        settingsSyncJob?.cancel()
        settingsSyncJob = scope.launch {
            var lastSentSignature: String? = null
            suspend fun pushIfChanged() {
                val snap = _state.value
                if (!snap.connected || snap.baseUrl.isBlank()) return
                val pairs = buildSettingsPairs()
                val sig = pairs.joinToString("&") { "${it.first}=${it.second}" }
                if (sig == lastSentSignature) return
                val form = FormBody.Builder()
                    .apply {
                        for ((k, v) in pairs) add(k, v)
                        if (snap.token.isNotBlank()) add("token", snap.token)
                    }
                    .build()
                if (postForm(snap.baseUrl, snap.token, "/api/sync-settings", form)) {
                    lastSentSignature = sig
                }
            }
            pushIfChanged()
            merge(
                AppSettings.smartFadeEnabled,
                AppSettings.crossfadeSeconds,
                AppSettings.automixPerformanceMode,
                AppSettings.autoplay,
                AppSettings.autoplayMode,
                AppSettings.skipSilence,
                AppSettings.audioQualityWifi,
                AppSettings.outputPcmMode,
                AppSettings.dolbyAtmos,
                AppSettings.equalizerEnabled,
                AppSettings.spatialAudio,
                AppSettings.loudnessNormalization,
                AppSettings.replayGainMode,
                AppSettings.replayGainPreampDb,
                AppSettings.syncedLyrics,
                AppSettings.lyricsStyle,
                AppSettings.autoTranslateLyrics,
                AppSettings.autoRomanizeLyrics,
                AppSettings.swapTranslatedLyrics,
                AppSettings.animatedCanvas,
                AppSettings.showNerdStats,
            ).collectLatest {
                delay(120L)
                pushIfChanged()
            }
        }
    }

    private fun performConnectHandshake(baseUrl: String, token: String): ConnectResult {
        return runCatching {
            val form = FormBody.Builder()
                .add("clientId", clientId)
                .add("clientName", clientName)
                .apply { if (token.isNotBlank()) add("token", token) }
                .build()
            val req = Request.Builder()
                .url("$baseUrl/api/connect")
                .header("X-Client-Id", clientId)
                .header("X-Client-Name", clientName)
                .apply { if (token.isNotBlank()) header("X-Auth-Token", token) }
                .post(form)
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 409) {
                    val msg = runCatching { JSONObject(body).optString("error") }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "Another device is already connected to TV Music+. Disconnect it first."
                    return ConnectResult.Locked(msg)
                }
                if (!resp.isSuccessful) {
                    return ConnectResult.Failed("Could not connect to TV Music+. Make sure both devices are on the same Wi-Fi.")
                }
                val json = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                ConnectResult.Ok(
                    token = json.optString("sessionToken", token),
                    tvSource = AppMusicSource.fromId(json.optString("source")),
                    tvIp = json.optString("tvIp", ""),
                )
            }
        }.getOrElse {
            ConnectResult.Failed("Could not reach TV Music+. Make sure your TV and mobile device are on the same Wi-Fi.")
        }
    }

    private fun refreshOnce(): Boolean {
        val snap = _state.value
        if (!snap.connected || snap.baseUrl.isBlank()) return false
        val fresh = fetchStatus(snap.baseUrl, snap.token) ?: return false
        if (fresh.tvSource != snap.tvSource) {
            AppMusicSourceStore.setSource(fresh.tvSource)
        }
        _state.value = fresh.copy(
            connected = true,
            connecting = false,
            baseUrl = snap.baseUrl,
            token = fresh.token.ifBlank { snap.token },
            statusMessage = "Connected to TV Music+",
            errorMessage = null,
        )
        return true
    }

    private fun fetchStatus(baseUrl: String, token: String): TvRemoteState? {
        return runCatching {
            val url = if (token.isNotBlank()) "$baseUrl/api/status?token=$token" else "$baseUrl/api/status"
            val req = Request.Builder()
                .url(url)
                .header("X-Client-Id", clientId)
                .header("X-Client-Name", clientName)
                .apply { if (token.isNotBlank()) header("X-Auth-Token", token) }
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return null
                val json = JSONObject(body)
                val queueArr = json.optJSONArray("upNext")
                val queue = buildList {
                    if (queueArr != null) {
                        for (i in 0 until queueArr.length()) {
                            val o = queueArr.optJSONObject(i) ?: continue
                            add(
                                TvQueueTrack(
                                    index = o.optInt("index", i),
                                    videoId = o.optString("videoId"),
                                    title = o.optString("title", "Track"),
                                    artist = o.optString("artist", ""),
                                    thumbnailUrl = o.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                                ),
                            )
                        }
                    }
                }
                TvRemoteState(
                    connected = true,
                    baseUrl = baseUrl,
                    token = json.optString("sessionToken", token),
                    tvIp = json.optString("tvIp", ""),
                    isPlaying = json.optBoolean("isPlaying", false),
                    title = json.optString("title", ""),
                    artist = json.optString("artist", ""),
                    artworkUrl = json.optString("artworkUrl").takeIf { it.isNotBlank() },
                    positionMs = json.optLong("currentPositionMs", 0L),
                    durationMs = json.optLong("durationMs", 0L),
                    repeatMode = json.optInt("repeatMode", 0),
                    shuffleEnabled = json.optBoolean("shuffleEnabled", false),
                    tvSource = AppMusicSource.fromId(json.optString("source")),
                    upNext = queue,
                )
            }
        }.getOrNull()
    }

    private fun postForm(baseUrl: String, token: String, path: String, form: FormBody): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url("$baseUrl$path")
                .header("X-Client-Id", clientId)
                .header("X-Client-Name", clientName)
                .apply { if (token.isNotBlank()) header("X-Auth-Token", token) }
                .post(form)
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun parseTarget(rawInput: String): Pair<String, String>? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null
        val normalized = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "http://$trimmed"
        }
        val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val scheme = uri.scheme?.takeIf { it == "http" || it == "https" } ?: "http"
        val port = uri.port
        val baseUrl = if (port > 0) "$scheme://$host:$port" else "$scheme://$host"
        val token = uri.getQueryParameter("token").orEmpty().trim()
        return baseUrl to token
    }
}
