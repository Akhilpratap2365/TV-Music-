package com.music.bitchord.wear.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.currentBackStackEntryAsState
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.music.bitchord.wear.R
import com.music.bitchord.wear.data.Link
import com.music.bitchord.wear.data.PhoneLink

private const val PLAYER = "player"
private const val OUTPUT = "output"

/** The phone's: one cover's ink into the next. */
private const val INK_FADE_MS = 240

/** The player and the pages above and below it at the root; Output opens over them. */
@Composable
fun WearApp(link: PhoneLink) {
    val nav = rememberSwipeDismissableNavController()
    val ambient = LocalAmbient.current
    val np by link.nowPlaying.collectAsStateWithLifecycle()
    // Moved on to bring the pages back at the player, wherever they were left.
    var playerVisits by remember { mutableIntStateOf(0) }
    val showAmbient = ambient.active && np != null
    val state by link.link.collectAsStateWithLifecycle()
    val entry by nav.currentBackStackEntryAsState()
    // The player's clock is its own, set inside its progress line, and a page
    // has its name there. The other screens, and always-on over any of them,
    // use the app's. Decided here because a ScreenScaffold keeps the clock it
    // was first given.
    val ownTop = !showAmbient &&
        (entry?.destination?.route == OUTPUT || (np != null && state != Link.NoPhone))
    val ink by animateColorAsState(np?.accent ?: Color.White, tween(INK_FADE_MS), label = "ink")
    CompositionLocalProvider(LocalInk provides ink) {
    // No pill behind the clock: the mesh runs right up to the bezel.
    AppScaffold(timeText = { if (!ownTop) TimeText(backgroundColor = Color.Transparent) }) {
        // Kept composed under the ambient player so waking up lands exactly
        // where it was. Alpha 0 is skipped at draw time, so it costs nothing
        // while the always-on screen is up.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (showAmbient) 0f else 1f }) {
        SwipeDismissableNavHost(navController = nav, startDestination = PLAYER) {
            composable(PLAYER) {
                key(playerVisits) {
                    PlayerRoute(link = link, openOutput = { nav.navigate(OUTPUT) })
                }
            }
            composable(OUTPUT) {
                // Straight back to the player once a choice is made.
                val done = {
                    playerVisits++
                    nav.popBackStack(PLAYER, inclusive = false)
                }
                val context = LocalContext.current
                val outputs by link.outputs.collectAsStateWithLifecycle()
                val onWatch by link.watchSpeaker.collectAsStateWithLifecycle()
                OutputScreen(
                    outputs = outputs,
                    onWatch = onWatch,
                    colors = np?.colors.orEmpty(),
                    onRequest = link::requestOutputs,
                    onPlayOnWatch = {
                        link.playOnWatch(context)
                        done()
                    },
                    onPlayOnPhone = { output ->
                        link.playOnPhone(output)
                        done()
                    },
                )
            }
        }
        }
        np?.takeIf { showAmbient }?.let { AmbientPlayer(it, ambient) }
    }
    }
}

@Composable
private fun PlayerRoute(link: PhoneLink, openOutput: () -> Unit) {
    val state by link.link.collectAsStateWithLifecycle()
    val heard by link.heard.collectAsStateWithLifecycle()
    val np by link.nowPlaying.collectAsStateWithLifecycle()
    val actions = remember(link) {
        PlayerActions(
            togglePlay = link::togglePlay,
            next = link::next,
            previous = link::previous,
            toggleLike = link::toggleLike,
            volume = link::adjustVolume,
            seekTo = link::seekTo,
        )
    }

    val playing = np
    ScreenScaffold {
        when {
            // The last state the phone sent is still the best thing to show
            // while it is being asked again; only "no phone at all" replaces it.
            state == Link.NoPhone -> NoPhone(onRetry = link::retry)
            playing != null -> PlayerPages(
                colors = playing.colors,
                controls = { toPlayer ->
                    val onWatch by link.watchSpeaker.collectAsStateWithLifecycle()
                    ControlsScreen(
                        np = playing,
                        onWatch = onWatch,
                        onLike = link::toggleLike,
                        onShuffle = link::toggleShuffle,
                        onRepeat = link::cycleRepeat,
                        onOpenOutput = openOutput,
                        onPlayer = toPlayer,
                    )
                },
                player = { openControls, openQueue ->
                    val artwork by link.artwork.collectAsStateWithLifecycle()
                    val volume by link.volume.collectAsStateWithLifecycle()
                    NowPlayingScreen(playing, artwork, volume, actions, openControls, openQueue)
                },
                queue = { toPlayer ->
                    val queue by link.queue.collectAsStateWithLifecycle()
                    QueueScreen(
                        queue = queue,
                        playingId = playing.mediaId,
                        onRequest = link::requestQueue,
                        onPlay = { index ->
                            link.skipTo(index)
                            toPlayer()
                        },
                        onPlayer = toPlayer,
                    )
                },
            )
            !heard -> Connecting()
            else -> NothingPlaying(onResume = link::togglePlay)
        }
    }
}

@Composable
private fun Connecting() {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp))
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.connecting), style = WearType.body, color = Secondary)
        }
    }
}

@Composable
internal fun NoPhone(onRetry: () -> Unit) {
    Message(
        title = stringResource(R.string.no_phone_title),
        body = stringResource(R.string.no_phone_body),
        action = stringResource(R.string.retry),
        onAction = onRetry,
        mesh = false,
    )
}

@Composable
internal fun NothingPlaying(onResume: () -> Unit) {
    Message(
        title = stringResource(R.string.nothing_playing),
        body = stringResource(R.string.nothing_playing_body),
        action = stringResource(R.string.resume),
        onAction = onResume,
        mesh = true,
    )
}

@Composable
private fun Message(title: String, body: String, action: String, onAction: () -> Unit, mesh: Boolean) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (mesh) MeshBackground(emptyList(), fallback = BrandMesh)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 26.dp),
        ) {
            if (!mesh) {
                Icon(
                    painter = painterResource(R.drawable.ic_phone),
                    contentDescription = null,
                    tint = Secondary,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(Modifier.height(6.dp))
            }
            Text(title, style = WearType.title, color = Color.White, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(body, style = WearType.subtitle, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Pill(text = action, onClick = onAction)
        }
    }
}

/** The phone app's primary button: white, black label, fully rounded. */
@Composable
private fun Pill(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        Modifier
            .graphicsLayer {
                scaleX = if (pressed) 0.95f else 1f
                scaleY = if (pressed) 0.95f else 1f
            }
            .clip(CircleShape)
            .background(Color.White)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 9.dp),
    ) {
        Text(text, style = WearType.button, color = Color.Black)
    }
}
