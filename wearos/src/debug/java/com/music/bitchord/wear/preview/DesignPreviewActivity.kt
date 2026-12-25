package com.music.bitchord.wear.preview

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.TimeText
import com.music.bitchord.wear.data.NowPlaying
import com.music.bitchord.wear.data.PhoneOutput
import com.music.bitchord.wear.data.Queue
import com.music.bitchord.wear.data.QueueRow
import com.music.bitchord.wear.data.Volume
import com.music.bitchord.wear.ui.Ambient
import com.music.bitchord.wear.ui.AmbientPlayer
import com.music.bitchord.wear.ui.BitChordWearTheme
import com.music.bitchord.wear.ui.ControlsScreen
import com.music.bitchord.wear.ui.LIST_DIM
import com.music.bitchord.wear.ui.LocalInk
import com.music.bitchord.wear.ui.LocalWatchShape
import com.music.bitchord.wear.ui.MeshBackground
import com.music.bitchord.wear.ui.NoPhone
import com.music.bitchord.wear.ui.NothingPlaying
import com.music.bitchord.wear.ui.NowPlayingScreen
import com.music.bitchord.wear.ui.OutputScreen
import com.music.bitchord.wear.ui.PlayerActions
import com.music.bitchord.wear.ui.PlayerPages
import com.music.bitchord.wear.ui.QueueScreen
import com.music.bitchord.wear.ui.WatchShape
import kotlin.math.hypot

/**
 * Every screen of the watch app on made-up data, so its look can be checked on
 * a watch with no phone in reach. Debug builds only:
 *
 *     adb shell am start -n com.rechord.preview/com.music.bitchord.wear.preview.DesignPreviewActivity \
 *         --es screen player --es cover bright
 *
 * screen: pages (all three together, as in the app), player, buffering, controls,
 *         queue, output, empty, nophone, ambient.
 * cover: teal, bright, dark, grey, none.
 * shape: small, round, square, tall, to draw another watch's screen inside this one.
 * like: --ez like false, for a song the phone has no Love for.
 * font: --ef font 1.24, for another text size than the watch is set to.
 */
class DesignPreviewActivity : ComponentActivity() {

    private var screen by mutableStateOf("player")
    private var sample by mutableStateOf(Sample.of(null))
    private var device by mutableStateOf<Device?>(null)
    private var canLike by mutableStateOf(true)
    private var font by mutableStateOf<Float?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        read(intent)
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, font ?: density.fontScale)) {
                BitChordWearTheme { Gallery(screen, sample, device, canLike) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent) {
        screen = intent.getStringExtra("screen") ?: "player"
        sample = Sample.of(intent.getStringExtra("cover"))
        device = Device.entries.firstOrNull { it.name.equals(intent.getStringExtra("shape"), ignoreCase = true) }
        canLike = intent.getBooleanExtra("like", true)
        font = intent.getFloatExtra("font", 0f).takeIf { it > 0f }
    }
}

/** A made-up cover: what the phone would have sent for it. */
private class Sample(
    val title: String,
    val artist: String,
    val accent: Color?,
    val colors: List<Color>,
) {
    val art: ImageBitmap? = if (colors.isEmpty()) null else cover(colors)

    companion object {
        fun of(name: String?): Sample = when (name) {
            "bright" -> Sample(
                "A Very Long Song Title That Has To Scroll (Remastered)", "An Artist With A Long Name & Friends",
                Color(0xFFFFD54F), listOf(Color(0xFFFFF8E1), Color(0xFFFFD54F), Color(0xFFFFFFFF), Color(0xFFFFAB91)),
            )
            "dark" -> Sample(
                "휘파람 (Whistle)", "블랙핑크",
                Color(0xFFB8A9F5), listOf(Color(0xFF0B0B14), Color(0xFF1B1538), Color(0xFF2A2050), Color(0xFF101020)),
            )
            "grey" -> Sample(
                "तुम ही हो", "अरिजीत सिंह",
                Color(0xFFC6C6C6), listOf(Color(0xFF303030), Color(0xFF6A6A6A), Color(0xFF909090), Color(0xFF1C1C1C)),
            )
            "none" -> Sample("Voice memo 14", "Unknown artist", null, emptyList())
            else -> Sample(
                "Psycho", "Red Velvet",
                Color(0xFF62E0BC), listOf(Color(0xFF14664F), Color(0xFF2E8B6F), Color(0xFFB03A48), Color(0xFF2B5876)),
            )
        }

        private fun cover(colors: List<Color>): ImageBitmap {
            val bitmap = ImageBitmap(240, 240)
            val canvas = Canvas(bitmap)
            colors.forEachIndexed { i, c ->
                val x = (i % 2) * 120f
                val y = (i / 2) * 120f
                canvas.drawRect(Rect(x, y, x + 120f, y + 120f), Paint().apply { color = c })
            }
            canvas.drawCircle(Offset(120f, 120f), 54f, Paint().apply { color = colors[1] })
            return bitmap
        }
    }
}

/**
 * Another watch's screen, drawn at its own size in dp and scaled to fit inside
 * this one, so every layout can be looked at on whatever watch there is.
 */
private enum class Device(val width: Float, val height: Float, val shape: WatchShape) {
    Small(192f, 192f, WatchShape.Round),
    Round(225f, 225f, WatchShape.Round),
    Square(192f, 192f, WatchShape.Rect(35f)),
    Tall(195f, 235f, WatchShape.Rect(38f)),
}

@Composable
private fun OnDevice(device: Device?, content: @Composable () -> Unit) {
    if (device == null) {
        content()
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF3A3A3C)), contentAlignment = Alignment.Center) {
        val screen = minOf(maxWidth, maxHeight).value
        val corner = (device.shape as? WatchShape.Rect)?.corner
        val scale = if (corner == null) {
            screen / device.width * 0.98f
        } else {
            // Corner to corner across a round screen, less what its own corners give back.
            screen / (hypot(device.width - 2 * corner, device.height - 2 * corner) + 2 * corner) * 0.98f
        }
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * scale, density.fontScale),
            LocalWatchShape provides device.shape,
        ) {
            Box(
                Modifier
                    .size(device.width.dp, device.height.dp)
                    .clip(if (corner == null) CircleShape else RoundedCornerShape(corner.dp)),
            ) { content() }
        }
    }
}

@Composable
private fun Gallery(screen: String, sample: Sample, device: Device?, canLike: Boolean) {
    var np by remember(sample, canLike) { mutableStateOf(sample.nowPlaying().copy(canLike = canLike)) }
    var volume by remember { mutableStateOf(Volume(9, 15)) }
    var onWatch by remember { mutableStateOf(false) }
    val rows = remember(sample) { sample.queue().rows }
    fun play(index: Int) {
        val row = rows[index.mod(rows.size)]
        np = np.copy(
            mediaId = row.index.toString(),
            title = row.title,
            artist = row.artist,
            positionMs = 0,
            positionAt = System.currentTimeMillis(),
        )
    }
    val actions = PlayerActions(
        togglePlay = { np = np.copy(playing = !np.playing, advancing = !np.playing) },
        next = { play(np.mediaId.toInt() + 1) },
        previous = { play(np.mediaId.toInt() - 1) },
        toggleLike = { np = np.copy(liked = !np.liked) },
        volume = { volume = volume.copy(level = (volume.level + it).coerceIn(0, volume.max)) },
        seekTo = { np = np.copy(positionMs = it, positionAt = System.currentTimeMillis()) },
    )
    val controls: @Composable (() -> Unit) -> Unit = { toPlayer ->
        ControlsScreen(
            np = np,
            onWatch = onWatch,
            onLike = actions.toggleLike,
            onShuffle = { np = np.copy(shuffle = !np.shuffle) },
            onRepeat = { np = np.copy(repeatMode = (np.repeatMode + 1) % 3) },
            onOpenOutput = { onWatch = !onWatch },
            onPlayer = toPlayer,
        )
    }
    val queue: @Composable (() -> Unit) -> Unit = { toPlayer ->
        QueueScreen(
            queue = remember(rows, np.mediaId) { Queue(rows, np.mediaId.toInt(), np.mediaId) },
            playingId = np.mediaId,
            onRequest = {},
            onPlay = {
                play(it)
                toPlayer()
            },
            onPlayer = toPlayer,
        )
    }
    // These carry a title or a clock of their own.
    val appClock = device == null && screen in listOf("empty", "nophone", "ambient")
    CompositionLocalProvider(LocalInk provides (sample.accent ?: Color.White)) {
        AppScaffold(timeText = { if (appClock) TimeText(backgroundColor = Color.Transparent) }) {
            OnDevice(device) {
                when (screen) {
                    "queue" -> {
                        MeshBackground(np.colors, dim = { LIST_DIM })
                        queue {}
                    }
                    "controls" -> {
                        MeshBackground(np.colors, dim = { LIST_DIM })
                        controls {}
                    }
                    "output" -> OutputScreen(
                        outputs = OUTPUTS.map { it.copy(active = it.active && !onWatch) },
                        onWatch = onWatch,
                        colors = np.colors,
                        onRequest = {},
                        onPlayOnWatch = { onWatch = true },
                        onPlayOnPhone = { onWatch = false },
                    )
                    "empty" -> ScreenScaffold { NothingPlaying(onResume = {}) }
                    "nophone" -> ScreenScaffold { NoPhone(onRetry = {}) }
                    "ambient" -> AmbientPlayer(np, Ambient(active = true))
                    "pages" -> PlayerPages(
                        colors = np.colors,
                        controls = controls,
                        player = { openControls, openQueue ->
                            NowPlayingScreen(np, sample.art, volume, actions, openControls, openQueue)
                        },
                        queue = queue,
                    )
                    else -> {
                        MeshBackground(np.colors)
                        NowPlayingScreen(
                            np = if (screen == "buffering") np.copy(advancing = false) else np,
                            artwork = sample.art,
                            volume = volume,
                            actions = actions,
                            openControls = {},
                            openQueue = {},
                        )
                    }
                }
            }
        }
    }
}

private fun Sample.nowPlaying() = NowPlaying(
    mediaId = "1",
    title = title,
    artist = artist,
    album = "",
    playing = true,
    advancing = true,
    positionMs = 84_000L,
    positionAt = System.currentTimeMillis(),
    durationMs = 210_000L,
    speed = 1f,
    hasPrevious = true,
    hasNext = true,
    liked = true,
    canLike = true,
    shuffle = true,
    repeatMode = 0,
    colors = colors,
    accent = accent,
    artId = null,
)

private fun Sample.queue() = Queue(
    rows = listOf(
        QueueRow(0, "Smart", "LE SSERAFIM", art),
        QueueRow(1, title, artist, art),
        QueueRow(2, "INVU", "TAEYEON", art),
        QueueRow(3, "A Very Long Song Title That Is Cut Short", "An Artist With A Long Name", art),
        QueueRow(4, "Supernatural", "NewJeans", null),
        QueueRow(5, "Motto", "ITZY", art),
    ) + List(34) { QueueRow(6 + it, "Song ${7 + it}", "Artist ${7 + it}", null) },
    currentIndex = 1,
    mediaId = "1",
)

private val OUTPUTS = listOf(
    PhoneOutput(1, "", "PHONE", active = true),
    PhoneOutput(2, "Living Room Headphones Pro", "BLUETOOTH", active = false),
    PhoneOutput(3, "", "USB", active = false),
)
