package com.music.bitchord.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.R
import com.music.bitchord.data.LikedOrderStore
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.playlist.dedupeSongsByVideoId
import com.music.bitchord.ui.theme.ArtworkPalette
import kotlinx.coroutines.delay

internal data class ReorderEntry(
    val key: String,
    val song: Song,
)

/** Only move entries if the visible layout still describes the working order. */
internal fun MutableList<ReorderEntry>.moveVisibleEntry(
    from: Int,
    fromKey: String,
    to: Int,
    toKey: Any,
): Boolean {
    if (from == to || getOrNull(from)?.key != fromKey || getOrNull(to)?.key != toKey) return false
    add(to, removeAt(from))
    return true
}

private fun reorderEntryBaseKey(song: Song): String =
    song.setVideoId?.takeIf(String::isNotBlank) ?: song.videoId

/**
 * Assigns a stable, unique row key per playlist entry so duplicate tracks without
 * distinct [Song.setVideoId]s (such as Spotify-imported local playlists) never
 * collide in Compose's [LazyColumn].
 */
internal fun buildReorderEntries(songs: List<Song>): List<ReorderEntry> {
    val seen = HashMap<String, Int>(songs.size)
    return songs.map { song ->
        val base = reorderEntryBaseKey(song)
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        val uniqueKey = if (count == 1) base else "$base#$count"
        ReorderEntry(key = uniqueKey, song = song)
    }
}

/**
 * Rearranges one of the account's playlists (or Liked Music): every entry has
 * a handle to drag it by, and nothing is committed until Save.
 *
 * Opens immediately from [PlaylistSnapshotCache] when cached while running a
 * lightweight background check for upstream YouTube Music changes. Incoming
 * updates refresh the list in place until the user starts dragging, after which
 * the working order is frozen so rows never jump out from under their finger.
 */
@Composable
fun ReorderPlaylistPage(
    playlist: UserPlaylist,
    entries: UiState<List<Song>>,
    saving: Boolean,
    palette: ArtworkPalette,
    onSave: (original: List<Song>, reordered: List<Song>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onResetOrder: (() -> Unit)? = null,
) {
    BackHandler(enabled = true) { if (!saving) onClose() }
    val context = LocalContext.current
    val initial = (entries as? UiState.Success)?.data.orEmpty()
    val initialEntries = remember(initial) { buildReorderEntries(initial) }
    var baseline by remember(playlist.browseId) { mutableStateOf(initialEntries) }
    val order = remember(playlist.browseId) { mutableStateListOf<ReorderEntry>().apply { addAll(initialEntries) } }
    var isDragging by remember(playlist.browseId) { mutableStateOf(false) }
    val changed = order.map { it.key } != baseline.map { it.key }

    LaunchedEffect(initialEntries) {
        if (initialEntries.isNotEmpty() && !isDragging && !changed) {
            baseline = initialEntries
            order.clear()
            order.addAll(initialEntries)
        }
    }

    LaunchedEffect(playlist.browseId) {
        PlaylistSnapshotCache.updates.collect { update ->
            if (update.browseId != playlist.browseId || !update.complete) return@collect
            // Never disrupt an in-progress drag or discard the user's pending edits.
            if (isDragging || order.map { it.key } != baseline.map { it.key }) {
                return@collect
            }
            val freshSongs = if (playlist.browseId == YtMusicRepository.LIKED_MUSIC) {
                dedupeSongsByVideoId(LikedOrderStore.apply(context, update.listener, update.songs))
            } else {
                if (update.songs.any { it.setVideoId.isNullOrBlank() }) return@collect
                update.songs
            }
            val fresh = buildReorderEntries(freshSongs)
            if (fresh != baseline) {
                baseline = fresh
                order.clear()
                order.addAll(fresh)
            }
        }
    }

    val syncingIds by PlaylistSnapshotCache.syncingBrowseIds.collectAsState()
    val isSyncing = playlist.browseId in syncingIds
    var showSyncing by remember(playlist.browseId) { mutableStateOf(false) }
    LaunchedEffect(isSyncing) {
        if (isSyncing) {
            delay(250)
            showSyncing = true
        } else {
            showSyncing = false
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 22.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (!saving) onClose() }, enabled = !saving) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.back),
                    tint = palette.onBackground,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.reorder_songs),
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = playlist.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onBackgroundVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AnimatedVisibility(
                        visible = showSyncing,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 1.5.dp,
                                color = palette.onBackgroundVariant,
                                modifier = Modifier.size(11.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.playlist_updating),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onBackgroundVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            if (onResetOrder != null) {
                TextButton(
                    onClick = onResetOrder,
                    enabled = !saving,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.reset_order),
                        color = palette.onBackgroundVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            // The page's filled pill — white with dark text, as its Play is.
            Button(
                onClick = { onSave(baseline.map { it.song }, order.map { it.song }) },
                enabled = changed && !saving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black,
                    disabledContainerColor = Color.White.copy(alpha = 0.16f),
                    disabledContentColor = palette.onBackgroundVariant,
                ),
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = palette.onBackground,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.save_order),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

        when (entries) {
            UiState.Loading -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    strokeWidth = 2.5.dp,
                    color = palette.onBackground,
                    modifier = Modifier.size(26.dp),
                )
            }

            is UiState.Error -> Text(
                text = entries.message,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp),
            )

            is UiState.Success -> ReorderableSongList(
                order = order,
                enabled = !saving,
                palette = palette,
                contentPadding = contentPadding,
                onDraggingChange = { isDragging = it },
            )
        }
    }
}

/**
 * The drag itself, over a lazy list so a playlist of hundreds of tracks
 * doesn't compose all of them at once.
 *
 * The held row's center stays in list coordinates. A swap or a scroll moves
 * its slot under it without changing where the finger is holding it.
 */
@Composable
private fun ReorderableSongList(
    order: MutableList<ReorderEntry>,
    enabled: Boolean,
    palette: ArtworkPalette,
    contentPadding: PaddingValues,
    onDraggingChange: (Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    var held by remember { mutableStateOf<String?>(null) }
    var heldCenter by remember { mutableFloatStateOf(0f) }
    var originalCenter by remember { mutableFloatStateOf(0f) }
    var pointerAnchor by remember { mutableStateOf<Pair<PointerId, Float>?>(null) }
    val pointerSamples = remember { mutableMapOf<PointerId, PlaylistPointerSample>() }
    var autoScroll by remember { mutableFloatStateOf(0f) }
    var dropPending by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val edgeZone = with(density) { 56.dp.toPx() }
    val edgeSpeed = with(density) { 900.dp.toPx() }

    fun settle() {
        val key = held ?: return
        val items = listState.layoutInfo.visibleItemsInfo
        val dragged = items.firstOrNull { it.key == key } ?: return
        // Pointer events can arrive before the previous move has been measured.
        // Keep accumulating finger movement, but wait for the new slot geometry.
        if (order.getOrNull(dragged.index)?.key != key) return
        val top = heldCenter - dragged.size / 2f
        // A fast drag can go past the first or last row in a single event.
        // The first and last song still represent a valid drop at that end.
        val firstSong = items.firstOrNull { it.index == 0 }
        val lastSong = items.firstOrNull { it.index == order.lastIndex }
        val center = heldCenter
            .coerceAtLeast(firstSong?.let { it.offset + it.size / 2f } ?: Float.NEGATIVE_INFINITY)
            .coerceAtMost(lastSong?.let { it.offset + it.size / 2f } ?: Float.POSITIVE_INFINITY)
        // Songs only: the footer after the last row is a list item too, and
        // carrying a row onto it would move it to an index past the end.
        val target = items.firstOrNull { item ->
            item.key != key && item.index < order.size &&
                center >= item.offset && center < item.offset + item.size
        }
        if (target != null) {
            val from = dragged.index
            val to = target.index
            // LazyColumn holds its place by the key of the first visible row;
            // moving that row would drag the whole list along with it, so the
            // current position is pinned explicitly across the swap.
            val first = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            if (order.moveVisibleEntry(from, key, to, target.key)) {
                if (from == first || to == first) listState.requestScrollToItem(first, firstOffset)
            }
        }
        // Near either edge the list scrolls under the held row, so a track
        // can be carried further than one screen.
        val viewport = listState.layoutInfo
        autoScroll = when {
            dropPending -> 0f
            top < viewport.viewportStartOffset + edgeZone && listState.canScrollBackward -> -edgeSpeed
            top + dragged.size > viewport.viewportEndOffset - edgeZone && listState.canScrollForward -> edgeSpeed
            else -> 0f
        }
    }

    fun end() {
        held = null
        autoScroll = 0f
        dropPending = false
        pointerAnchor = null
        onDraggingChange(false)
    }

    LaunchedEffect(held, order, edgeZone, edgeSpeed) {
        if (held == null) return@LaunchedEffect
        // Apply any movement received before the preceding swap was measured,
        // even if the finger is now stationary away from the scroll edges.
        snapshotFlow { listState.layoutInfo }.collect { settle() }
    }

    LaunchedEffect(held, dropPending) {
        if (!dropPending) return@LaunchedEffect
        // Give a preceding swap's layout time to catch up with the final
        // pointer sample, which can arrive immediately before release.
        withFrameNanos { }
        withFrameNanos { }
        settle()
        end()
    }

    LaunchedEffect(autoScroll != 0f) {
        if (autoScroll == 0f) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (held != null && autoScroll != 0f) {
            val now = withFrameNanos { it }
            val seconds = ((now - previous) / 1_000_000_000f).coerceAtMost(1f / 30f)
            previous = now
            val scrolled = listState.scrollBy(autoScroll * seconds)
            settle()
            if (scrolled == 0f &&
                !(if (autoScroll < 0f) listState.canScrollBackward else listState.canScrollForward)
            ) {
                autoScroll = 0f
            }
        }
    }

    val trackPointer = Modifier.pointerInput(pointerSamples) {
        awaitPointerEventScope {
            while (true) {
                // Observe in the stationary list before the row detector runs.
                // Never consume here: ordinary scrolling still belongs to LazyColumn.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { change ->
                    val sample = pointerSamples[change.id]
                    if (sample == null || !change.previousPressed) {
                        pointerSamples[change.id] = PlaylistPointerSample(change.position.y)
                    } else {
                        sample.y = change.position.y
                    }
                }
                awaitPointerEvent(PointerEventPass.Final)
                event.changes.forEach { if (!it.pressed) pointerSamples.remove(it.id) }
            }
        }
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().then(trackPointer), contentPadding = contentPadding) {
        itemsIndexed(order, key = { _, entry -> entry.key }) { _, entry ->
            val key = entry.key
            val song = entry.song
            val dragging = held == key
            val start: () -> Unit = start@{
                if (held != null) return@start
                val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@start
                originalCenter = item.offset + item.size / 2f
                heldCenter = originalCenter
                held = key
                onDraggingChange(true)
            }
            val drag: (PointerId) -> Unit = { pointerId ->
                if (held == key) {
                    pointerSamples[pointerId]?.let { sample ->
                        val anchor = pointerAnchor
                        val anchorY = when {
                            anchor == null -> sample.downY
                            anchor.first == pointerId -> anchor.second
                            else -> {
                                originalCenter = heldCenter
                                sample.y
                            }
                        }
                        if (anchor?.first != pointerId) pointerAnchor = pointerId to anchorY
                        heldCenter = originalCenter + sample.y - anchorY
                        settle()
                    }
                }
            }
            ReorderRow(
                song = song,
                palette = palette,
                lifted = dragging,
                enabled = enabled,
                onDragStart = start,
                onDrag = drag,
                onDragEnd = {
                    if (held == key) {
                        autoScroll = 0f
                        dropPending = true
                    }
                },
                onDragCancel = { if (held == key) end() },
                modifier = Modifier
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer {
                        translationY = 0f
                        if (dragging) {
                            val layout = listState.layoutInfo
                            layout.visibleItemsInfo.firstOrNull { it.key == key }?.let { slot ->
                                val minTop = layout.viewportStartOffset.toFloat()
                                val maxTop = (layout.viewportEndOffset - layout.afterContentPadding - slot.size)
                                    .toFloat().coerceAtLeast(minTop)
                                val top = (heldCenter - slot.size / 2f).coerceIn(minTop, maxTop)
                                translationY = top - slot.offset
                            }
                        }
                    }
                    .then(if (dragging) Modifier else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)),
            )
        }
        item(key = "reorder-footer") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ReorderRow(
    song: Song,
    palette: ArtworkPalette,
    lifted: Boolean,
    enabled: Boolean,
    onDragStart: () -> Unit,
    onDrag: (PointerId) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Holding anywhere on the row picks it up too, not only the handle — the
    // handle is a small target, and a long press is what lists elsewhere on
    // the phone teach people to try first.
    val gestures = playlistDragGesture(enabled, true, onDragStart, onDrag, onDragEnd, onDragCancel)
    Row(
        modifier = modifier
            .fillMaxWidth()
            // Opaque when lifted: it is drawn over the rows it passes.
            .background(if (lifted) palette.elevated.compositeOver(palette.background) else Color.Transparent)
            .then(gestures)
            .padding(start = 22.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = rememberCompactArtworkRequest(song.artworkAt(ROW_ART_PX), ROW_ART_PX),
            contentDescription = null,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(7.dp))
                .thumbnailBorder(RoundedCornerShape(7.dp))
                .background(palette.elevated),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            ExplicitSongTitle(
                song = song,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.onBackground,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.onBackgroundVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.DragHandle,
            contentDescription = stringResource(R.string.drag_to_reorder),
            tint = palette.onBackgroundVariant,
            modifier = Modifier
                .size(48.dp)
                .padding(12.dp)
                .then(playlistDragGesture(enabled, false, onDragStart, onDrag, onDragEnd, onDragCancel)),
        )
    }
}

@Composable
private fun playlistDragGesture(
    enabled: Boolean,
    longPress: Boolean,
    onStart: () -> Unit,
    onDrag: (PointerId) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit,
): Modifier {
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    return Modifier.pointerInput(enabled, longPress) {
        if (!enabled) return@pointerInput
        if (longPress) {
            detectDragGesturesAfterLongPress({ start() }, { end() }, { cancel() }) { change, _ ->
                change.consume()
                drag(change.id)
            }
        } else {
            detectDragGestures({ start() }, { end() }, { cancel() }) { change, _ ->
                change.consume()
                drag(change.id)
            }
        }
    }
}

private class PlaylistPointerSample(val downY: Float, var y: Float = downY)
