package com.music.bitchord.ui.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppMusicSourceStore
import com.music.bitchord.remote.TvQueueTrack
import com.music.bitchord.remote.TvRemoteClient
import com.music.bitchord.remote.TvRemoteState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val AmoledBg = Color(0xFF000000)
private val AmoledCard = Color(0xFF0C0C0C)
private val AmoledSurface = Color(0xFF161616)
private val AmoledBorder = Color(0xFF262626)
private val AccentGreen = Color(0xFF30D158)
private val WarningRed = Color(0xFFFF453A)
private val WarningRedBg = Color(0xFF2B0A0A)
private val TextSecondary = Color(0xFF9E9E9E)

@Composable
fun TvRemoteTabScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val remoteState by TvRemoteClient.state.collectAsStateWithLifecycle()
    var showQrScanner by remember { mutableStateOf(false) }

    if (showQrScanner) {
        TvQrScannerDialog(
            onScanned = { scanned ->
                showQrScanner = false
                TvRemoteClient.connectFromInput(context, scanned)
            },
            onDismiss = { showQrScanner = false },
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AmoledBg),
    ) {
        if (!remoteState.connected) {
            DisconnectedRemoteContent(
                state = remoteState,
                contentPadding = contentPadding,
                onOpenScanner = { showQrScanner = true },
                onConnectManual = { raw -> TvRemoteClient.connectFromInput(context, raw) },
            )
        } else {
            ConnectedRemoteContent(
                state = remoteState,
                contentPadding = contentPadding,
                onDisconnect = { TvRemoteClient.disconnect(context) },
                onSwitchSource = {
                    val next = AppMusicSourceStore.toggleSource()
                    TvRemoteClient.setTvSource(next)
                },
            )
        }
    }
}

@Composable
private fun DisconnectedRemoteContent(
    state: TvRemoteState,
    contentPadding: PaddingValues,
    onOpenScanner: () -> Unit,
    onConnectManual: (String) -> Unit,
) {
    var manualAddress by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Image(
            painter = painterResource(R.drawable.ic_tv_music_plus_logo),
            contentDescription = "TV Music+",
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(18.dp)),
        )

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "TV Music+ Remote",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Control TV playback, queue, and music sources right from Music+.",
                color = TextSecondary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }

        // Red Wi-Fi Warning Banner (always visible before connecting)
        Surface(
            color = WarningRedBg,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.2.dp, WarningRed),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = WarningRed,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = "Make sure your TV and mobile device are connected to the same Wi-Fi network.",
                    color = Color(0xFFFFD6D3),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // Primary Connect TV -> QR Scanner CTA
        Surface(
            color = AmoledCard,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, AmoledBorder),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Button(
                    onClick = onOpenScanner,
                    enabled = !state.connecting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    if (state.connecting) {
                        CircularProgressIndicator(
                            color = Color.Black,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Connecting to TV...", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    } else {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Connect TV (Scan QR)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }

                Text(
                    text = "On TV Music+, open the QR icon between Search and Settings in the top bar.",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                )

                if (!state.errorMessage.isNullOrBlank()) {
                    Text(
                        text = state.errorMessage,
                        color = WarningRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        // Manual IP / Link fallback
        Surface(
            color = AmoledCard,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, AmoledBorder),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Or connect by TV address",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = manualAddress,
                        onValueChange = { manualAddress = it },
                        placeholder = { Text("http://192.168.1.5:8765", color = TextSecondary, fontSize = 13.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.White,
                            unfocusedBorderColor = AmoledBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = Color.White,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onConnectManual(manualAddress) },
                        enabled = manualAddress.isNotBlank() && !state.connecting,
                        border = BorderStroke(1.dp, Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(54.dp),
                    ) {
                        Text("Connect", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedRemoteContent(
    state: TvRemoteState,
    contentPadding: PaddingValues,
    onDisconnect: () -> Unit,
    onSwitchSource: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 680.dp
        if (isWide) {
            // Landscape / Android Tablet 2-column AMOLED Remote Pro layout
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    RemoteConnectedHeader(state = state, onDisconnect = onDisconnect, onSwitchSource = onSwitchSource)
                    RemoteNowPlayingCard(state = state)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    RemoteUpNextQueue(
                        queue = state.upNext,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else {
            // Portrait Phone AMOLED Remote Pro layout
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = contentPadding.calculateTopPadding() + 10.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "header") {
                    RemoteConnectedHeader(state = state, onDisconnect = onDisconnect, onSwitchSource = onSwitchSource)
                }
                item(key = "player") {
                    RemoteNowPlayingCard(state = state)
                }
                item(key = "queue_card") {
                    RemoteUpNextQueue(
                        queue = state.upNext,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteConnectedHeader(
    state: TvRemoteState,
    onDisconnect: () -> Unit,
    onSwitchSource: () -> Unit,
) {
    Surface(
        color = AmoledCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, AmoledBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_tv_music_plus_logo),
                        contentDescription = "TV Music+",
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(AccentGreen),
                            )
                            Text(
                                text = "Connected to TV Music+",
                                color = Color.White,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            text = "${state.tvSource.label} · Tapping songs plays on TV",
                            color = TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onSwitchSource,
                    border = BorderStroke(1.dp, AmoledBorder),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = state.tvSource.shortLabel,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }

                OutlinedButton(
                    onClick = onDisconnect,
                    border = BorderStroke(1.dp, WarningRed),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.LinkOff, contentDescription = null, tint = WarningRed, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Disconnect",
                        color = WarningRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteNowPlayingCard(state: TvRemoteState) {
    val duration = state.durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(state.positionMs.toFloat()) }
    LaunchedEffect(state.positionMs, state.isPlaying, dragging) {
        if (!dragging) {
            dragPos = state.positionMs.toFloat()
            if (state.isPlaying && state.durationMs > 0L) {
                while (true) {
                    delay(250L)
                    dragPos = (dragPos + 250f).coerceAtMost(duration.toFloat())
                }
            }
        }
    }

    Surface(
        color = AmoledCard,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, AmoledBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .widthIn(max = 260.dp)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(AmoledSurface),
                contentAlignment = Alignment.Center,
            ) {
                if (!state.artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = state.artworkUrl,
                        contentDescription = state.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(56.dp),
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = state.title.ifBlank { "Nothing playing on TV" },
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = state.artist.ifBlank { state.tvSource.label },
                    color = TextSecondary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }

            // Seek Bar
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = dragPos.coerceIn(0f, duration.toFloat()),
                    onValueChange = {
                        dragging = true
                        dragPos = it
                    },
                    onValueChangeFinished = {
                        dragging = false
                        TvRemoteClient.sendAction("seek", dragPos.toLong())
                    },
                    valueRange = 0f..duration.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color(0xFF303030),
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatMs(dragPos.toLong()), color = TextSecondary, fontSize = 11.5.sp)
                    Text(formatMs(state.durationMs), color = TextSecondary, fontSize = 11.5.sp)
                }
            }

            // Main Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { TvRemoteClient.sendAction("shuffle") }) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (state.shuffleEnabled) AccentGreen else TextSecondary,
                    )
                }
                IconButton(
                    onClick = { TvRemoteClient.sendAction("prev") },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { TvRemoteClient.sendAction("toggle") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = Color.Black,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(
                    onClick = { TvRemoteClient.sendAction("next") },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { TvRemoteClient.sendAction("repeat") }) {
                    Icon(
                        imageVector = if (state.repeatMode == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeatMode != 0) AccentGreen else TextSecondary,
                    )
                }
            }

            // Secondary Row: Volume & TV Player Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RemoteChipButton(
                    icon = Icons.Rounded.VolumeDown,
                    label = "Vol -",
                    onClick = { TvRemoteClient.sendAction("vol_down") },
                    modifier = Modifier.weight(1f),
                )
                RemoteChipButton(
                    icon = Icons.Rounded.VolumeUp,
                    label = "Vol +",
                    onClick = { TvRemoteClient.sendAction("vol_up") },
                    modifier = Modifier.weight(1f),
                )
                RemoteChipButton(
                    icon = Icons.Rounded.Tv,
                    label = "TV Player",
                    onClick = { TvRemoteClient.sendAction("open_player") },
                    modifier = Modifier.weight(1.2f),
                )
            }
        }
    }
}

@Composable
private fun RemoteChipButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = AmoledSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AmoledBorder),
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text(label, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/**
 * Up Next queue with Tap-and-Hold Drag-and-Drop reordering, tap-to-jump, and remove.
 */
@Composable
private fun RemoteUpNextQueue(
    queue: List<TvQueueTrack>,
    modifier: Modifier = Modifier,
) {
    val rowHeightPx = with(LocalDensity.current) { 64.dp.toPx() }
    var draggedPos by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Surface(
        color = AmoledCard,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, AmoledBorder),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Up Next on TV (${queue.size})",
                    color = Color.White,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Hold & drag to reorder",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                )
            }

            if (queue.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Queue is empty. Tap any song in Music+ to play on TV.",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(queue, key = { pos, item -> "${item.index}_${item.videoId}_$pos" }) { pos, track ->
                        val isDragging = draggedPos == pos
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(60.dp)
                                .zIndex(if (isDragging) 10f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else 0f
                                    scaleX = if (isDragging) 1.03f else 1f
                                    scaleY = if (isDragging) 1.03f else 1f
                                }
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isDragging) Color(0xFF222222) else AmoledSurface)
                                .border(
                                    width = if (isDragging) 1.dp else 0.dp,
                                    color = if (isDragging) Color.White else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable { TvRemoteClient.jumpQueueItem(track.index) }
                                .pointerInput(queue, pos) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggedPos = pos
                                            dragOffsetY = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                        },
                                        onDragEnd = {
                                            val fromPos = draggedPos
                                            if (fromPos in queue.indices) {
                                                val steps = (dragOffsetY / rowHeightPx).roundToInt()
                                                val targetPos = (fromPos + steps).coerceIn(0, queue.lastIndex)
                                                if (targetPos != fromPos) {
                                                    TvRemoteClient.moveQueueItem(
                                                        fromIndex = queue[fromPos].index,
                                                        toIndex = queue[targetPos].index,
                                                    )
                                                }
                                            }
                                            draggedPos = -1
                                            dragOffsetY = 0f
                                        },
                                        onDragCancel = {
                                            draggedPos = -1
                                            dragOffsetY = 0f
                                        },
                                    )
                                }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DragHandle,
                                contentDescription = "Drag to reorder",
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            AsyncImage(
                                model = track.thumbnailUrl,
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AmoledCard),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.artist,
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { TvRemoteClient.removeQueueItem(track.index) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove from queue",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}
