package com.music.bitchord.wear.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.foundation.BasicSwipeToDismissBox
import androidx.wear.compose.foundation.SwipeToDismissValue
import androidx.wear.compose.foundation.hierarchicalFocusGroup
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val CONTROLS_PAGE = 0
private const val PLAYER_PAGE = 1
private const val QUEUE_PAGE = 2
private const val PAGES = 3

/** How much the backdrop is let down behind a page of text. */
internal const val LIST_DIM = 0.35f

/**
 * The player with a page either side of it: Controls a swipe down, the queue a
 * swipe up. Every page can be reached by a button too, and the system's own
 * swipe back comes home to the player before it leaves the app.
 *
 * One backdrop stays put behind all three. The crown is never the pages': it is
 * the volume on the player and scrolls the queue.
 */
@Composable
fun PlayerPages(
    colors: List<Color>,
    controls: @Composable (toPlayer: () -> Unit) -> Unit,
    player: @Composable (openControls: () -> Unit, openQueue: () -> Unit) -> Unit,
    queue: @Composable (toPlayer: () -> Unit) -> Unit,
) {
    val pager = rememberPagerState(initialPage = PLAYER_PAGE) { PAGES }
    val scope = rememberCoroutineScope()
    val go = remember(pager, scope) {
        List(PAGES) { page -> { scope.launch { pager.animateScrollToPage(page) }; Unit } }
    }
    val away by remember(pager) { derivedStateOf { pager.currentPage != PLAYER_PAGE } }

    // From Wear OS 6 the system's back gesture arrives as a back press. Before
    // it there is only the swipe itself, which the box below follows.
    BackHandler(enabled = away) { go[PLAYER_PAGE]() }
    val dismiss = rememberSwipeToDismissBoxState()
    LaunchedEffect(dismiss.currentValue) {
        if (dismiss.currentValue == SwipeToDismissValue.Dismissed) {
            pager.scrollToPage(PLAYER_PAGE)
            dismiss.snapTo(SwipeToDismissValue.Default)
        }
    }
    BasicSwipeToDismissBox(
        state = dismiss,
        userSwipeEnabled = away && Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA,
    ) { isBackground ->
        // In here, not behind: the box is opaque. Under a page being swiped away,
        // the player's own.
        MeshBackground(
            colors,
            dim = {
                val away = abs(pager.currentPage + pager.currentPageOffsetFraction - PLAYER_PAGE)
                if (isBackground) 0f else LIST_DIM * away.coerceAtMost(1f)
            },
        )
        if (isBackground) return@BasicSwipeToDismissBox
        VerticalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            rotaryScrollableBehavior = null,
        ) { page ->
            Box(
                Modifier
                    .fillMaxSize()
                    .hierarchicalFocusGroup(active = pager.currentPage == page),
            ) {
                when (page) {
                    CONTROLS_PAGE -> controls(go[PLAYER_PAGE])
                    QUEUE_PAGE -> queue(go[PLAYER_PAGE])
                    else -> player(go[CONTROLS_PAGE], go[QUEUE_PAGE])
                }
            }
        }
    }
}
