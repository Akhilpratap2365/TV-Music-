package com.music.bitchord.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Active music streaming source for Music+ on Android phone and tablet.
 * Order matches TV Music+ exactly: YouTube Music -> Spotify -> Apple Music -> YouTube Music.
 * Always starts on YouTube Music by default on app launch.
 */
enum class AppMusicSource(val id: String, val label: String, val shortLabel: String) {
    YOUTUBE_MUSIC("yt_music", "YouTube Music", "YT Music"),
    SPOTIFY("spotify", "Spotify", "Spotify"),
    APPLE_MUSIC("apple_music", "Apple Music", "Apple");

    fun next(): AppMusicSource = when (this) {
        YOUTUBE_MUSIC -> SPOTIFY
        SPOTIFY -> APPLE_MUSIC
        APPLE_MUSIC -> YOUTUBE_MUSIC
    }

    companion object {
        fun fromId(raw: String?): AppMusicSource = when (raw?.trim()?.lowercase()) {
            "spotify" -> SPOTIFY
            "apple_music", "apple" -> APPLE_MUSIC
            else -> YOUTUBE_MUSIC
        }
    }
}

object AppMusicSourceStore {
    private val _activeSource = MutableStateFlow(AppMusicSource.YOUTUBE_MUSIC)
    val activeSource: StateFlow<AppMusicSource> = _activeSource.asStateFlow()

    fun setSource(source: AppMusicSource) {
        _activeSource.value = source
    }

    fun toggleSource(): AppMusicSource {
        val next = _activeSource.value.next()
        _activeSource.value = next
        return next
    }
}
