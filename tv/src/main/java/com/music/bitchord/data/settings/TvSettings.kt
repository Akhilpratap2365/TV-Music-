package com.music.bitchord.data.settings

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.flow.MutableStateFlow

/** What Now Playing draws behind the song. */
enum class TvPlayerStyle(val label: String) {
    /** The moving mesh of the artwork's colours. */
    DEFAULT("Default"),

    /** Pure black, so an OLED panel's pixels stay off around the cover and lyrics. */
    AMOLED("AMOLED"),
}

/** Exclusive active music service on TV Music+ (only one active at a time). */
enum class TvMusicSource(val id: String, val label: String) {
    YOUTUBE_MUSIC("yt_music", "YouTube Music"),
    SPOTIFY("spotify", "Spotify"),
    APPLE_MUSIC("apple_music", "Apple Music");

    companion object {
        fun fromId(raw: String?): TvMusicSource = when (raw?.lowercase()) {
            "apple_music", "apple" -> APPLE_MUSIC
            "spotify" -> SPOTIFY
            else -> YOUTUBE_MUSIC
        }
    }
}

/** Which lyrics presentation is shown on the right side of TV Now Playing. */
enum class TvLyricsMode(val label: String) {
    /** Classic scrolling synced lyrics. */
    NORMAL("Normal"),

    /** Large expressive interactive lyrics scaled to fit each verse line. */
    INTERACTIVE("Interactive"),
}

/**
 * Resolves the active TV lyrics mode for [layout].
 * When [explicitMode] is null (unset), Poster defaults to [TvLyricsMode.INTERACTIVE]
 * while Default and Vinyl default to [TvLyricsMode.NORMAL]. An explicit selection applies to all skins.
 */
fun effectiveTvLyricsMode(layout: NowPlayingLayout, explicitMode: TvLyricsMode?): TvLyricsMode =
    explicitMode ?: TvLyricsMode.INTERACTIVE

fun tvVinylAppearance(colorMode: VinylColorMode, finish: VinylFinish): VinylAppearance =
    VinylAppearance(
        colorMode = if (colorMode == VinylColorMode.ALBUM) VinylColorMode.ALBUM else VinylColorMode.BLACK,
        finish = finish,
    )

fun vinylFinishLabel(finish: VinylFinish): String = when (finish) {
    VinylFinish.PLAIN -> "Plain"
    VinylFinish.TRANSLUCENT -> "Translucent"
    VinylFinish.SMOKED -> "Smoked"
    VinylFinish.MARBLED -> "Marbled"
    VinylFinish.SWIRL -> "Swirl"
    VinylFinish.GALAXY -> "Galaxy"
    VinylFinish.SPLATTER -> "Splatter"
    VinylFinish.SPLIT -> "Split"
    VinylFinish.COLOR_IN_COLOR -> "Color-in-Color"
    VinylFinish.SHIMMER -> "Shimmer"
    VinylFinish.METALLIC -> "Metallic"
    VinylFinish.GLITTER -> "Glitter"
    VinylFinish.PICTURE_DISC -> "Picture Disc"
    VinylFinish.PINWHEEL -> "Pinwheel"
    VinylFinish.TRI_COLOR -> "Tri-Color"
    VinylFinish.GOLD_RECORD -> "Gold Record"
}

fun tvTapeDeckAppearance(
    finish: ReelFinish,
    colorMode: ReelColorMode,
    tape: TapeColor,
    cover: ReelCover,
): TapeDeckAppearance = TapeDeckAppearance(
    finish = finish,
    colorMode = if (colorMode == ReelColorMode.ALBUM) ReelColorMode.ALBUM else ReelColorMode.NATURAL,
    tape = tape,
    cover = cover,
)

fun reelFinishLabel(finish: ReelFinish): String = when (finish) {
    ReelFinish.ALUMINUM -> "Aluminum"
    ReelFinish.BLACK -> "Black"
    ReelFinish.GOLD -> "Gold"
    ReelFinish.CHROME -> "Chrome"
    ReelFinish.SMOKED -> "Smoked"
}

fun reelColorModeLabel(mode: ReelColorMode): String =
    if (mode == ReelColorMode.ALBUM) "Album Color" else "Natural"

fun tapeColorLabel(tape: TapeColor): String = when (tape) {
    TapeColor.BROWN -> "Brown"
    TapeColor.BLACK -> "Black"
}

fun reelCoverLabel(cover: ReelCover): String = when (cover) {
    ReelCover.CENTER -> "Center"
    ReelCover.WHOLE_REEL -> "Whole Reel"
    ReelCover.FULL -> "Full"
}

fun tvSpeakerAppearance(
    finish: SpeakerConeFinish,
    colorMode: SpeakerColorMode,
    fullSpeaker: Boolean,
    moveWithMusic: Boolean,
): SpeakerAppearance = SpeakerAppearance(
    finish = finish,
    colorMode = if (colorMode == SpeakerColorMode.ALBUM) SpeakerColorMode.ALBUM else SpeakerColorMode.GRAPHITE,
    fullSpeaker = fullSpeaker,
    moveWithMusic = moveWithMusic,
)

fun speakerConeFinishLabel(finish: SpeakerConeFinish): String = when (finish) {
    SpeakerConeFinish.PAPER -> "Paper"
    SpeakerConeFinish.WOVEN -> "Woven"
    SpeakerConeFinish.ALUMINUM -> "Aluminum"
}

fun speakerColorModeLabel(mode: SpeakerColorMode): String =
    if (mode == SpeakerColorMode.ALBUM) "Album Color" else "Graphite"

fun tvPlayerLayoutSummary(
    layout: NowPlayingLayout,
    fullDisc: Boolean,
    tapeDeckWholeReels: Boolean = true,
    tapeDeckReelsLevel: Boolean = false,
    speakerFull: Boolean = true,
    isRandom: Boolean = false,
): String = if (isRandom) "Random" else when (layout) {
    NowPlayingLayout.DEFAULT -> "Default"
    NowPlayingLayout.VINYL -> if (fullDisc) "Vinyl · Full Disc" else "Vinyl · Cropped"
    NowPlayingLayout.POSTER -> "Poster"
    NowPlayingLayout.TAPE_DECK -> when {
        !tapeDeckWholeReels -> "Tape deck · Cropped"
        tapeDeckReelsLevel -> "Tape deck · Level"
        else -> "Tape deck · Whole"
    }
    NowPlayingLayout.SPEAKER -> if (speakerFull) "Speaker · Whole" else "Speaker · Cropped"
}

val TvSelectableLyricsStyles: List<LyricsStyle> = listOf(
    LyricsStyle.MOTION,
    LyricsStyle.WAVE,
    LyricsStyle.LIFT,
    LyricsStyle.PLAIN,
)

fun tvLyricsStyleLabel(style: LyricsStyle): String = when (style) {
    LyricsStyle.DEFAULT, LyricsStyle.MOTION -> "Rise & Glow"
    LyricsStyle.WAVE -> "Wave"
    LyricsStyle.LIFT -> "Word Lift"
    LyricsStyle.PLAIN -> "Plain"
}

fun nextTvLyricsStyle(current: LyricsStyle, delta: Int = 1): LyricsStyle {
    val normalized = if (current == LyricsStyle.DEFAULT) LyricsStyle.MOTION else current
    val idx = TvSelectableLyricsStyles.indexOf(normalized).coerceAtLeast(0)
    val next = (idx + delta + TvSelectableLyricsStyles.size) % TvSelectableLyricsStyles.size
    return TvSelectableLyricsStyles[next]
}

/**
 * The Android TV app's own preferences. They live in the same preferences file
 * as [AppSettings] — `bitchord_settings` — under `tv_`-prefixed keys, so the
 * phone's settings class carries nothing of TV. Loaded by
 * [com.music.bitchord.data.TvStartup] before anything reads them.
 */
object TvSettings {
    private lateinit var prefs: SharedPreferences

    val tvRefreshRate = MutableStateFlow("ULTRA_120")
    val tvNickname = MutableStateFlow("Listener")
    val tvTheme = MutableStateFlow("dynamic_artwork")
    val tvFontFamily = MutableStateFlow("sf_pro")
    val soundCheckEnabled = MutableStateFlow(true)
    val addPlaylistSongsToLibrary = MutableStateFlow(true)
    val addFavoriteSongsToLibrary = MutableStateFlow(true)
    val tvSetupVersionCompleted = MutableStateFlow(0)
    val tvLiquidGlassEnabled = MutableStateFlow(true)
    val tvBlurIntensity = MutableStateFlow(0.85f)
    val tvLyricsCanvasEnabled = MutableStateFlow(true)
    val tvVideoAuto1080p = MutableStateFlow(true)
    val tvNavLayout = MutableStateFlow("left_rail")
    val tvPlayerStyle = MutableStateFlow(TvPlayerStyle.DEFAULT)
    val tvPlayerLayout = MutableStateFlow(NowPlayingLayout.DEFAULT)
    val tvPlayerLayoutRandom = MutableStateFlow(false)
    val tvLyricsMode = MutableStateFlow<TvLyricsMode?>(null)
    val tvVinylFullDisc = MutableStateFlow(true)
    val tvVinylColorMode = MutableStateFlow(VinylColorMode.BLACK)
    val tvVinylFinish = MutableStateFlow(VinylFinish.PLAIN)
    val tvPosterVisualizer = MutableStateFlow(true)
    val tvPosterAnimatedArtwork = MutableStateFlow(true)
    val tvTapeDeckWholeReels = MutableStateFlow(true)
    val tvTapeDeckReelsLevel = MutableStateFlow(false)
    val tvTapeDeckReelFinish = MutableStateFlow(ReelFinish.ALUMINUM)
    val tvTapeDeckColorMode = MutableStateFlow(ReelColorMode.NATURAL)
    val tvTapeDeckTapeColor = MutableStateFlow(TapeColor.BROWN)
    val tvTapeDeckReelCover = MutableStateFlow(ReelCover.CENTER)
    val tvSpeakerFull = MutableStateFlow(true)
    val tvSpeakerConeFinish = MutableStateFlow(SpeakerConeFinish.PAPER)
    val tvSpeakerColorMode = MutableStateFlow(SpeakerColorMode.GRAPHITE)
    val tvSpeakerMoveWithMusic = MutableStateFlow(true)

    /** UI density/scale multiplier for the TV layout: 0.8 (Small) → 1.0 (Normal) → 1.2 (Large) → 1.4 (XL). */
    val tvUiScale = MutableStateFlow(1.0f)
    val tvMusicSource = MutableStateFlow(TvMusicSource.YOUTUBE_MUSIC)
    val appleMusicUserToken = MutableStateFlow("")
    val appleMusicStorefront = MutableStateFlow("")
    val spotifyRecentJson = MutableStateFlow("")
    val appleRecentJson = MutableStateFlow("")

    fun init(preferences: SharedPreferences) {
        prefs = preferences
        TvPinThrottle.init(preferences)
        tvRefreshRate.value = prefs.getString(KEY_TV_REFRESH_RATE, "ULTRA_120") ?: "ULTRA_120"
        tvNickname.value = prefs.getString(KEY_TV_NICKNAME, "Listener") ?: "Listener"
        tvTheme.value = prefs.getString(KEY_TV_THEME, "dynamic_artwork") ?: "dynamic_artwork"
        tvFontFamily.value = prefs.getString(KEY_TV_FONT, "sf_pro") ?: "sf_pro"
        soundCheckEnabled.value = prefs.getBoolean(KEY_SOUND_CHECK, true)
        addPlaylistSongsToLibrary.value = prefs.getBoolean(KEY_ADD_PLAYLIST_SONGS_TO_LIBRARY, true)
        addFavoriteSongsToLibrary.value = prefs.getBoolean(KEY_ADD_FAVORITE_SONGS_TO_LIBRARY, true)
        tvSetupVersionCompleted.value = prefs.getInt(KEY_TV_SETUP_VERSION, 0)
        tvUiScale.value = prefs.getFloat(KEY_TV_UI_SCALE, 1.0f).coerceIn(0.8f, 1.4f)
        tvLiquidGlassEnabled.value = prefs.getBoolean(KEY_TV_LIQUID_GLASS, true)
        tvBlurIntensity.value = prefs.getFloat(KEY_TV_BLUR_INTENSITY, 0.85f).coerceIn(0.0f, 1.0f)
        tvLyricsCanvasEnabled.value = prefs.getBoolean(KEY_TV_LYRICS_CANVAS, true)
        tvVideoAuto1080p.value = prefs.getBoolean(KEY_TV_VIDEO_AUTO_1080P, true)
        tvNavLayout.value = prefs.getString(KEY_TV_NAV_LAYOUT, "left_rail") ?: "left_rail"
        tvPlayerStyle.value = runCatching {
            TvPlayerStyle.valueOf(prefs.getString(KEY_TV_PLAYER_STYLE, null) ?: TvPlayerStyle.DEFAULT.name)
        }.getOrDefault(TvPlayerStyle.DEFAULT)
        tvPlayerLayout.value = runCatching {
            NowPlayingLayout.valueOf(prefs.getString(KEY_TV_PLAYER_LAYOUT, null) ?: NowPlayingLayout.DEFAULT.name)
        }.getOrDefault(NowPlayingLayout.DEFAULT)
        tvPlayerLayoutRandom.value = prefs.getBoolean(KEY_TV_PLAYER_LAYOUT_RANDOM, false)
        tvLyricsMode.value = prefs.getString(KEY_TV_LYRICS_MODE, null)?.let { raw ->
            runCatching { TvLyricsMode.valueOf(raw) }.getOrNull()
        }
        tvVinylFullDisc.value = prefs.getBoolean(KEY_TV_VINYL_FULL_DISC, true)
        tvVinylColorMode.value = runCatching {
            when (VinylColorMode.valueOf(prefs.getString(KEY_TV_VINYL_COLOR_MODE, null) ?: VinylColorMode.BLACK.name)) {
                VinylColorMode.ALBUM -> VinylColorMode.ALBUM
                else -> VinylColorMode.BLACK
            }
        }.getOrDefault(VinylColorMode.BLACK)
        tvVinylFinish.value = runCatching {
            VinylFinish.valueOf(prefs.getString(KEY_TV_VINYL_FINISH, null) ?: VinylFinish.PLAIN.name)
        }.getOrDefault(VinylFinish.PLAIN)
        tvPosterVisualizer.value = prefs.getBoolean(KEY_TV_POSTER_VISUALIZER, true)
        tvPosterAnimatedArtwork.value = prefs.getBoolean(KEY_TV_POSTER_ANIMATED_ARTWORK, true)
        tvTapeDeckWholeReels.value = prefs.getBoolean(KEY_TV_TAPE_DECK_WHOLE_REELS, true)
        tvTapeDeckReelsLevel.value = prefs.getBoolean(KEY_TV_TAPE_DECK_REELS_LEVEL, false)
        tvTapeDeckReelFinish.value = runCatching {
            ReelFinish.valueOf(prefs.getString(KEY_TV_TAPE_DECK_REEL_FINISH, null) ?: ReelFinish.ALUMINUM.name)
        }.getOrDefault(ReelFinish.ALUMINUM)
        tvTapeDeckColorMode.value = runCatching {
            when (ReelColorMode.valueOf(prefs.getString(KEY_TV_TAPE_DECK_COLOR_MODE, null) ?: ReelColorMode.NATURAL.name)) {
                ReelColorMode.ALBUM -> ReelColorMode.ALBUM
                else -> ReelColorMode.NATURAL
            }
        }.getOrDefault(ReelColorMode.NATURAL)
        tvTapeDeckTapeColor.value = runCatching {
            TapeColor.valueOf(prefs.getString(KEY_TV_TAPE_DECK_TAPE_COLOR, null) ?: TapeColor.BROWN.name)
        }.getOrDefault(TapeColor.BROWN)
        tvTapeDeckReelCover.value = runCatching {
            ReelCover.valueOf(prefs.getString(KEY_TV_TAPE_DECK_REEL_COVER, null) ?: ReelCover.CENTER.name)
        }.getOrDefault(ReelCover.CENTER)
        tvSpeakerFull.value = prefs.getBoolean(KEY_TV_SPEAKER_FULL, true)
        tvSpeakerConeFinish.value = runCatching {
            SpeakerConeFinish.valueOf(prefs.getString(KEY_TV_SPEAKER_CONE_FINISH, null) ?: SpeakerConeFinish.PAPER.name)
        }.getOrDefault(SpeakerConeFinish.PAPER)
        tvSpeakerColorMode.value = runCatching {
            when (SpeakerColorMode.valueOf(prefs.getString(KEY_TV_SPEAKER_COLOR_MODE, null) ?: SpeakerColorMode.GRAPHITE.name)) {
                SpeakerColorMode.ALBUM -> SpeakerColorMode.ALBUM
                else -> SpeakerColorMode.GRAPHITE
            }
        }.getOrDefault(SpeakerColorMode.GRAPHITE)
        tvSpeakerMoveWithMusic.value = prefs.getBoolean(KEY_TV_SPEAKER_MOVE_WITH_MUSIC, true)
        tvMusicSource.value = TvMusicSource.fromId(prefs.getString(KEY_TV_MUSIC_SOURCE, null))
        appleMusicUserToken.value = prefs.getString(KEY_APPLE_MUSIC_USER_TOKEN, "").orEmpty()
        appleMusicStorefront.value = prefs.getString(KEY_APPLE_MUSIC_STOREFRONT, "").orEmpty()
        spotifyRecentJson.value = prefs.getString(KEY_SPOTIFY_RECENT_JSON, "").orEmpty()
        appleRecentJson.value = prefs.getString(KEY_APPLE_RECENT_JSON, "").orEmpty()
    }

    fun init(context: Context) {
        init(context.getSharedPreferences("bitchord_settings", Context.MODE_PRIVATE))
    }

    private fun save(edit: SharedPreferences.Editor.() -> Unit) {
        if (this::prefs.isInitialized) prefs.edit().apply(edit).apply()
    }

    fun setTvFontFamily(fontId: String) {
        tvFontFamily.value = fontId
        save { putString(KEY_TV_FONT, fontId) }
    }

    fun setTvUiScale(scale: Float) {
        val clamped = scale.coerceIn(0.8f, 1.4f)
        tvUiScale.value = clamped
        save { putFloat(KEY_TV_UI_SCALE, clamped) }
    }

    fun setTvLiquidGlassEnabled(enabled: Boolean) {
        tvLiquidGlassEnabled.value = enabled
        save { putBoolean(KEY_TV_LIQUID_GLASS, enabled) }
    }

    fun setTvBlurIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0.0f, 1.0f)
        tvBlurIntensity.value = clamped
        save { putFloat(KEY_TV_BLUR_INTENSITY, clamped) }
    }

    fun setTvLyricsCanvasEnabled(enabled: Boolean) {
        tvLyricsCanvasEnabled.value = enabled
        save { putBoolean(KEY_TV_LYRICS_CANVAS, enabled) }
    }

    fun setTvVideoAuto1080p(enabled: Boolean) {
        tvVideoAuto1080p.value = enabled
        save { putBoolean(KEY_TV_VIDEO_AUTO_1080P, enabled) }
    }

    fun setSoundCheckEnabled(enabled: Boolean) {
        soundCheckEnabled.value = enabled
        save { putBoolean(KEY_SOUND_CHECK, enabled) }
    }

    fun setAddPlaylistSongsToLibrary(enabled: Boolean) {
        addPlaylistSongsToLibrary.value = enabled
        save { putBoolean(KEY_ADD_PLAYLIST_SONGS_TO_LIBRARY, enabled) }
    }

    fun setAddFavoriteSongsToLibrary(enabled: Boolean) {
        addFavoriteSongsToLibrary.value = enabled
        save { putBoolean(KEY_ADD_FAVORITE_SONGS_TO_LIBRARY, enabled) }
    }

    fun setTvRefreshRate(value: String) {
        tvRefreshRate.value = value
        save { putString(KEY_TV_REFRESH_RATE, value) }
    }

    fun setTvPersonalization(nickname: String, themeId: String, version: Int = 1) {
        tvNickname.value = nickname
        tvTheme.value = themeId
        tvSetupVersionCompleted.value = version
        save {
            putString(KEY_TV_NICKNAME, nickname)
            putString(KEY_TV_THEME, themeId)
            putInt(KEY_TV_SETUP_VERSION, version)
        }
    }

    fun setTvNickname(nickname: String) {
        tvNickname.value = nickname
        save { putString(KEY_TV_NICKNAME, nickname) }
    }

    fun setTvTheme(themeId: String) {
        tvTheme.value = themeId
        save { putString(KEY_TV_THEME, themeId) }
    }

    fun setTvNavLayout(layout: String) {
        tvNavLayout.value = layout
        save { putString(KEY_TV_NAV_LAYOUT, layout) }
    }

    fun setTvPlayerStyle(style: TvPlayerStyle) {
        tvPlayerStyle.value = style
        save { putString(KEY_TV_PLAYER_STYLE, style.name) }
    }

    fun setTvPlayerLayout(layout: NowPlayingLayout) {
        tvPlayerLayoutRandom.value = false
        tvPlayerLayout.value = layout
        save {
            putBoolean(KEY_TV_PLAYER_LAYOUT_RANDOM, false)
            putString(KEY_TV_PLAYER_LAYOUT, layout.name)
        }
    }

    fun setTvPlayerLayoutRandom(enabled: Boolean) {
        tvPlayerLayoutRandom.value = enabled
        save { putBoolean(KEY_TV_PLAYER_LAYOUT_RANDOM, enabled) }
    }

    fun setTvLyricsMode(mode: TvLyricsMode?) {
        tvLyricsMode.value = mode
        save {
            if (mode == null) remove(KEY_TV_LYRICS_MODE) else putString(KEY_TV_LYRICS_MODE, mode.name)
        }
    }

    fun setTvVinylFullDisc(fullDisc: Boolean) {
        tvVinylFullDisc.value = fullDisc
        save { putBoolean(KEY_TV_VINYL_FULL_DISC, fullDisc) }
    }

    fun setTvVinylColorMode(mode: VinylColorMode) {
        val normalized = if (mode == VinylColorMode.ALBUM) VinylColorMode.ALBUM else VinylColorMode.BLACK
        tvVinylColorMode.value = normalized
        save { putString(KEY_TV_VINYL_COLOR_MODE, normalized.name) }
    }

    fun setTvVinylFinish(finish: VinylFinish) {
        tvVinylFinish.value = finish
        save { putString(KEY_TV_VINYL_FINISH, finish.name) }
    }

    fun setTvPosterVisualizer(enabled: Boolean) {
        tvPosterVisualizer.value = enabled
        save { putBoolean(KEY_TV_POSTER_VISUALIZER, enabled) }
    }

    fun setTvPosterAnimatedArtwork(enabled: Boolean) {
        tvPosterAnimatedArtwork.value = enabled
        save { putBoolean(KEY_TV_POSTER_ANIMATED_ARTWORK, enabled) }
    }

    fun setTvTapeDeckWholeReels(wholeReels: Boolean) {
        tvTapeDeckWholeReels.value = wholeReels
        save { putBoolean(KEY_TV_TAPE_DECK_WHOLE_REELS, wholeReels) }
    }

    fun setTvTapeDeckReelsLevel(level: Boolean) {
        tvTapeDeckReelsLevel.value = level
        save { putBoolean(KEY_TV_TAPE_DECK_REELS_LEVEL, level) }
    }

    fun setTvTapeDeckReelFinish(finish: ReelFinish) {
        tvTapeDeckReelFinish.value = finish
        save { putString(KEY_TV_TAPE_DECK_REEL_FINISH, finish.name) }
    }

    fun setTvTapeDeckColorMode(mode: ReelColorMode) {
        val normalized = if (mode == ReelColorMode.ALBUM) ReelColorMode.ALBUM else ReelColorMode.NATURAL
        tvTapeDeckColorMode.value = normalized
        save { putString(KEY_TV_TAPE_DECK_COLOR_MODE, normalized.name) }
    }

    fun setTvTapeDeckTapeColor(tape: TapeColor) {
        tvTapeDeckTapeColor.value = tape
        save { putString(KEY_TV_TAPE_DECK_TAPE_COLOR, tape.name) }
    }

    fun setTvTapeDeckReelCover(cover: ReelCover) {
        tvTapeDeckReelCover.value = cover
        save { putString(KEY_TV_TAPE_DECK_REEL_COVER, cover.name) }
    }

    fun setTvSpeakerFull(full: Boolean) {
        tvSpeakerFull.value = full
        save { putBoolean(KEY_TV_SPEAKER_FULL, full) }
    }

    fun setTvSpeakerConeFinish(finish: SpeakerConeFinish) {
        tvSpeakerConeFinish.value = finish
        save { putString(KEY_TV_SPEAKER_CONE_FINISH, finish.name) }
    }

    fun setTvSpeakerColorMode(mode: SpeakerColorMode) {
        val normalized = if (mode == SpeakerColorMode.ALBUM) SpeakerColorMode.ALBUM else SpeakerColorMode.GRAPHITE
        tvSpeakerColorMode.value = normalized
        save { putString(KEY_TV_SPEAKER_COLOR_MODE, normalized.name) }
    }

    fun setTvSpeakerMoveWithMusic(enabled: Boolean) {
        tvSpeakerMoveWithMusic.value = enabled
        save { putBoolean(KEY_TV_SPEAKER_MOVE_WITH_MUSIC, enabled) }
    }

    fun setTvMusicSource(source: TvMusicSource) {
        tvMusicSource.value = source
        save { putString(KEY_TV_MUSIC_SOURCE, source.id) }
    }

    fun toggleTvMusicSource(): TvMusicSource {
        val next = when (tvMusicSource.value) {
            TvMusicSource.YOUTUBE_MUSIC -> TvMusicSource.SPOTIFY
            TvMusicSource.SPOTIFY -> TvMusicSource.APPLE_MUSIC
            TvMusicSource.APPLE_MUSIC -> TvMusicSource.YOUTUBE_MUSIC
        }
        setTvMusicSource(next)
        return next
    }

    fun setAppleMusicAuth(userToken: String, storefront: String = "") {
        val cleanToken = userToken.trim()
        val cleanStorefront = storefront.trim().lowercase()
        appleMusicUserToken.value = cleanToken
        if (cleanStorefront.length == 2) {
            appleMusicStorefront.value = cleanStorefront
        }
        save {
            putString(KEY_APPLE_MUSIC_USER_TOKEN, cleanToken)
            if (cleanStorefront.length == 2) {
                putString(KEY_APPLE_MUSIC_STOREFRONT, cleanStorefront)
            }
        }
    }

    fun clearAppleMusicAuth() {
        appleMusicUserToken.value = ""
        save { remove(KEY_APPLE_MUSIC_USER_TOKEN) }
    }

    /**
     * Stores a PBKDF2-HMAC-SHA256 salted hash of the given PIN per profile, or clears it if null/blank.
     */
    fun setProfilePin(profileId: String, pin: String?) {
        save {
            if (pin.isNullOrBlank()) {
                remove("$KEY_PROFILE_PIN_PREFIX$profileId")
            } else {
                val salt = ByteArray(PIN_SALT_BYTES).apply {
                    SecureRandom().nextBytes(this)
                }
                val hash = hashPin(pin, salt, PIN_PBKDF2_ITERATIONS)
                val stored = "$PIN_HASH_PREFIX:$PIN_PBKDF2_ITERATIONS:${salt.toHex()}:${hash.toHex()}"
                putString("$KEY_PROFILE_PIN_PREFIX$profileId", stored)
            }
        }
        TvPinThrottle.reset(profileId)
    }

    /**
     * Verifies the entered PIN against the profile's stored salted hash in constant time.
     * Also migrates legacy plaintext PINs if found upon successful match.
     */
    fun verifyProfilePin(profileId: String, pin: String): Boolean {
        if (!this::prefs.isInitialized) return false
        val stored = prefs.getString("$KEY_PROFILE_PIN_PREFIX$profileId", null) ?: return false
        if (stored.isBlank() || pin.isBlank()) return false

        if (stored.startsWith("$PIN_HASH_PREFIX:")) {
            val parts = stored.split(':')
            if (parts.size != 4) return false
            val iterations = parts[1].toIntOrNull() ?: return false
            val salt = parts[2].hexToByteArray() ?: return false
            val expectedHash = parts[3].hexToByteArray() ?: return false
            val computedHash = try {
                hashPin(pin, salt, iterations)
            } catch (_: Exception) {
                return false
            }
            val matches = MessageDigest.isEqual(computedHash, expectedHash)
            // Re-hash at the current cost when the stored hash predates a bump in iterations.
            if (matches && iterations < PIN_PBKDF2_ITERATIONS) setProfilePin(profileId, pin)
            return matches
        }

        // Backward compatibility: compare legacy plaintext PIN in constant time and upgrade on match.
        val storedBytes = stored.toByteArray(Charsets.UTF_8)
        val pinBytes = pin.toByteArray(Charsets.UTF_8)
        val matches = MessageDigest.isEqual(storedBytes, pinBytes)
        if (matches) {
            setProfilePin(profileId, pin)
        }
        return matches
    }

    fun isProfileLocked(profileId: String): Boolean {
        if (!this::prefs.isInitialized) return false
        val stored = prefs.getString("$KEY_PROFILE_PIN_PREFIX$profileId", null)
        return !stored.isNullOrBlank()
    }

    fun wipeAllPins() {
        if (!this::prefs.isInitialized) return
        save {
            prefs.all.keys
                .filter { it.startsWith(KEY_PROFILE_PIN_PREFIX) }
                .forEach { key -> remove(key) }
        }
        TvPinThrottle.resetAll()
    }

    fun getPinThrottleDelayRemainingMs(profileId: String): Long =
        TvPinThrottle.getDelayRemainingMs(profileId)

    fun recordFailedPinAttempt(profileId: String): Long =
        TvPinThrottle.recordFailure(profileId)

    fun recordSuccessfulPinAttempt(profileId: String) {
        TvPinThrottle.recordSuccess(profileId)
    }

    private fun hashPin(pin: String, salt: ByteArray, iterations: Int = PIN_PBKDF2_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, PIN_HASH_BYTES * 8)
        return try {
            val factory = SecretKeyFactory.getInstance(PIN_ALGORITHM)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String {
        val hexChars = "0123456789abcdef"
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val i = b.toInt() and 0xFF
            sb.append(hexChars[i ushr 4])
            sb.append(hexChars[i and 0x0F])
        }
        return sb.toString()
    }

    private fun String.hexToByteArray(): ByteArray? {
        if (length % 2 != 0) return null
        val bytes = ByteArray(length / 2)
        for (i in bytes.indices) {
            val hi = Character.digit(this[i * 2], 16)
            val lo = Character.digit(this[i * 2 + 1], 16)
            if (hi == -1 || lo == -1) return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return bytes
    }

    private const val KEY_PROFILE_PIN_PREFIX = "tv_profile_pin_"
    private const val PIN_HASH_PREFIX = "pbkdf2_sha256"
    private const val PIN_SALT_BYTES = 16
    private const val PIN_HASH_BYTES = 32
    private const val PIN_PBKDF2_ITERATIONS = 120_000
    private const val PIN_ALGORITHM = "PBKDF2WithHmacSHA256"

    private const val KEY_TV_REFRESH_RATE = "tv_refresh_rate"
    private const val KEY_TV_NICKNAME = "tv_nickname"
    private const val KEY_TV_THEME = "tv_theme"
    private const val KEY_TV_FONT = "tv_font_family"
    private const val KEY_SOUND_CHECK = "tv_sound_check"
    private const val KEY_ADD_PLAYLIST_SONGS_TO_LIBRARY = "tv_add_playlist_songs_to_library"
    private const val KEY_ADD_FAVORITE_SONGS_TO_LIBRARY = "tv_add_favorite_songs_to_library"
    private const val KEY_TV_SETUP_VERSION = "tv_setup_version"
    private const val KEY_TV_UI_SCALE = "tv_ui_scale"
    private const val KEY_TV_LIQUID_GLASS = "tv_liquid_glass"
    private const val KEY_TV_BLUR_INTENSITY = "tv_blur_intensity"
    private const val KEY_TV_LYRICS_CANVAS = "tv_lyrics_canvas"
    private const val KEY_TV_VIDEO_AUTO_1080P = "tv_video_auto_1080p"
    private const val KEY_TV_NAV_LAYOUT = "tv_nav_layout"
    private const val KEY_TV_PLAYER_STYLE = "tv_player_style"
    private const val KEY_TV_PLAYER_LAYOUT = "tv_player_layout"
    private const val KEY_TV_PLAYER_LAYOUT_RANDOM = "tv_player_layout_random"
    private const val KEY_TV_LYRICS_MODE = "tv_lyrics_mode"
    private const val KEY_TV_VINYL_FULL_DISC = "tv_vinyl_full_disc"
    private const val KEY_TV_VINYL_COLOR_MODE = "tv_vinyl_color_mode"
    private const val KEY_TV_VINYL_FINISH = "tv_vinyl_finish"
    private const val KEY_TV_POSTER_VISUALIZER = "tv_poster_visualizer"
    private const val KEY_TV_POSTER_ANIMATED_ARTWORK = "tv_poster_animated_artwork"
    private const val KEY_TV_TAPE_DECK_WHOLE_REELS = "tv_tape_deck_whole_reels"
    private const val KEY_TV_TAPE_DECK_REELS_LEVEL = "tv_tape_deck_reels_level"
    private const val KEY_TV_TAPE_DECK_REEL_FINISH = "tv_tape_deck_reel_finish"
    private const val KEY_TV_TAPE_DECK_COLOR_MODE = "tv_tape_deck_color_mode"
    private const val KEY_TV_TAPE_DECK_TAPE_COLOR = "tv_tape_deck_tape_color"
    private const val KEY_TV_TAPE_DECK_REEL_COVER = "tv_tape_deck_reel_cover"
    private const val KEY_TV_SPEAKER_FULL = "tv_speaker_full"
    private const val KEY_TV_SPEAKER_CONE_FINISH = "tv_speaker_cone_finish"
    private const val KEY_TV_SPEAKER_COLOR_MODE = "tv_speaker_color_mode"
    private const val KEY_TV_SPEAKER_MOVE_WITH_MUSIC = "tv_speaker_move_with_music"
    private const val KEY_TV_MUSIC_SOURCE = "tv_music_source"
    private const val KEY_APPLE_MUSIC_USER_TOKEN = "tv_apple_music_user_token"
    fun setSpotifyRecentJson(raw: String) {
        spotifyRecentJson.value = raw
        save { putString(KEY_SPOTIFY_RECENT_JSON, raw) }
    }

    private const val KEY_APPLE_MUSIC_STOREFRONT = "tv_apple_music_storefront"
    fun setAppleRecentJson(raw: String) {
        appleRecentJson.value = raw
        save { putString(KEY_APPLE_RECENT_JSON, raw) }
    }

    private const val KEY_SPOTIFY_RECENT_JSON = "tv_spotify_recent_json"
    private const val KEY_APPLE_RECENT_JSON = "tv_apple_recent_json"
}
