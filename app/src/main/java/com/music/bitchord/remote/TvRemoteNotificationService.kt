package com.music.bitchord.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import com.music.bitchord.MainActivity
import com.music.bitchord.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Native Android foreground notification & lock-screen media controller while paired with TV Music+.
 * Uses platform MediaSession + Notification.MediaStyle so Play/Pause, Prev, Next, Seek, and Disconnect
 * work directly from Android's notification shade and lock screen on phones and tablets.
 */
class TvRemoteNotificationService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val artHttp = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private var mediaSession: MediaSession? = null
    @Volatile
    private var cachedArtUrl: String? = null
    @Volatile
    private var cachedArtBitmap: Bitmap? = null
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        mediaSession = MediaSession(this, "MusicPlusTvRemote").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = TvRemoteClient.sendAction("play")
                    override fun onPause() = TvRemoteClient.sendAction("pause")
                    override fun onSkipToNext() = TvRemoteClient.sendAction("next")
                    override fun onSkipToPrevious() = TvRemoteClient.sendAction("prev")
                    override fun onSeekTo(pos: Long) = TvRemoteClient.sendAction("seek", pos)
                    override fun onStop() = TvRemoteClient.disconnect(applicationContext)
                },
            )
            isActive = true
        }
        serviceScope.launch {
            var lastKey = ""
            TvRemoteClient.state.collectLatest { st ->
                if (!st.connected) {
                    if (foregroundStarted) stopSelf()
                    return@collectLatest
                }
                val artUrl = st.artworkUrl
                if (!artUrl.isNullOrBlank() && artUrl != cachedArtUrl) {
                    cachedArtUrl = artUrl
                    val bmp = fetchBitmap(artUrl)
                    if (bmp != null && cachedArtUrl == artUrl) {
                        cachedArtBitmap = bmp
                    }
                }
                val key = "${st.title}|${st.artist}|${st.isPlaying}|${st.tvSource.id}|${st.durationMs}|${cachedArtUrl.orEmpty()}"
                if (key != lastKey || !foregroundStarted) {
                    lastKey = key
                    publishNotification(st)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> TvRemoteClient.sendAction("prev")
            ACTION_TOGGLE -> TvRemoteClient.sendAction("toggle")
            ACTION_NEXT -> TvRemoteClient.sendAction("next")
            ACTION_DISCONNECT -> {
                TvRemoteClient.disconnect(applicationContext)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val state = TvRemoteClient.state.value
        if (!state.connected) {
            stopSelf()
            return START_NOT_STICKY
        }
        publishNotification(state)
        val artUrl = state.artworkUrl
        if (!artUrl.isNullOrBlank() && artUrl != cachedArtUrl) {
            cachedArtUrl = artUrl
            serviceScope.launch {
                val bmp = fetchBitmap(artUrl)
                if (bmp != null && cachedArtUrl == artUrl) {
                    cachedArtBitmap = bmp
                    val latest = TvRemoteClient.state.value
                    if (latest.connected) {
                        publishNotification(latest)
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        foregroundStarted = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun publishNotification(state: TvRemoteState) {
        val title = state.title.ifBlank { "TV Music+ Connected" }
        val subtitle = buildString {
            if (state.artist.isNotBlank()) {
                append(state.artist)
                append(" · ")
            }
            append(state.tvSource.label)
            append(" on TV")
        }

        val session = mediaSession
        if (session != null) {
            val metadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs.coerceAtLeast(0L))
                .apply { cachedArtBitmap?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .build()
            session.setMetadata(metadata)

            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
            val playbackState = PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    state.positionMs.coerceAtLeast(0L),
                    if (state.isPlaying) 1f else 0f,
                )
                .build()
            session.setPlaybackState(playbackState)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val prevIntent = servicePendingIntent(ACTION_PREV, 11)
        val toggleIntent = servicePendingIntent(ACTION_TOGGLE, 12)
        val nextIntent = servicePendingIntent(ACTION_NEXT, 13)
        val disconnectIntent = servicePendingIntent(ACTION_DISCONNECT, 14)

        val style = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
            .apply { session?.sessionToken?.let { setMediaSession(it) } }

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv_music_plus_fg)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevIntent)
            .addAction(
                if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (state.isPlaying) "Pause" else "Play",
                toggleIntent,
            )
            .addAction(android.R.drawable.ic_media_next, "Next", nextIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", disconnectIntent)
            .apply { cachedArtBitmap?.let { setLargeIcon(it) } }

        val notification = builder.build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!foregroundStarted) {
            foregroundStarted = true
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }.onFailure {
                nm.notify(NOTIFICATION_ID, notification)
            }
        } else {
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TvRemoteNotificationService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "TV Music+ Remote Controller",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Controls TV Music+ playback from your notification panel and lock screen"
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun fetchBitmap(url: String): Bitmap? = runCatching {
        val req = Request.Builder().url(url).get().build()
        artHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull()

    companion object {
        private const val CHANNEL_ID = "tv_music_plus_remote_ctrl"
        private const val NOTIFICATION_ID = 9421
        private const val ACTION_PREV = "com.music.musicplus.remote.PREV"
        private const val ACTION_TOGGLE = "com.music.musicplus.remote.TOGGLE"
        private const val ACTION_NEXT = "com.music.musicplus.remote.NEXT"
        private const val ACTION_DISCONNECT = "com.music.musicplus.remote.DISCONNECT"

        fun startOrUpdate(context: Context) {
            val intent = Intent(context.applicationContext, TvRemoteNotificationService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, TvRemoteNotificationService::class.java),
                )
            }
        }
    }
}
