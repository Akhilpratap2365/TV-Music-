package com.music.bitchord.ui.sources

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.res.painterResource
import com.music.bitchord.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.data.apple.AppleMusicAppRepository
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ShelfLayout
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.AppMusicSource
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.spotify.LocalPlaylistStore
import com.music.bitchord.data.spotify.SpotifyAppRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SrcBg = Color(0xFF000000)
private val SrcCard = Color(0xFF0E0E0E)
private val SrcSurface = Color(0xFF171717)
private val SrcBorder = Color(0xFF262626)
private val SrcSecondary = Color(0xFF9E9E9E)
private val SpotifyAccent = Color(0xFF1DB954)
private val AppleAccent = Color(0xFFFA233B)

private data class SourceDetailTarget(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val type: BrowseType,
)

private fun sourceAccent(source: AppMusicSource): Color = when (source) {
    AppMusicSource.SPOTIFY -> SpotifyAccent
    AppMusicSource.APPLE_MUSIC -> AppleAccent
    AppMusicSource.YOUTUBE_MUSIC -> Color.White
}

private fun sourceLogoRes(source: AppMusicSource): Int = when (source) {
    AppMusicSource.YOUTUBE_MUSIC -> R.drawable.ic_app_source_yt_music_dark
    AppMusicSource.SPOTIFY -> R.drawable.ic_app_source_spotify_dark
    AppMusicSource.APPLE_MUSIC -> R.drawable.ic_app_source_apple_music_dark
}

private fun guessBrowseType(browseId: String): BrowseType = when {
    browseId.contains("artist", ignoreCase = true) -> BrowseType.ARTIST
    browseId.contains("album", ignoreCase = true) -> BrowseType.ALBUM
    else -> BrowseType.PLAYLIST
}

@Composable
fun MobileSourceHomeScreen(
    source: AppMusicSource,
    contentPadding: PaddingValues,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenSpotifyImporter: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val spotifyToken by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    val appleToken by AppSettings.appleMusicUserToken.collectAsStateWithLifecycle()
    val spotifyEpoch by SpotifyAppRepository.syncEpoch.collectAsStateWithLifecycle()
    val appleEpoch by AppleMusicAppRepository.syncEpoch.collectAsStateWithLifecycle()
    val isSignedIn = if (source == AppMusicSource.SPOTIFY) spotifyToken.isNotBlank() else appleToken.isNotBlank()
    val accent = sourceAccent(source)

    var refreshNonce by remember { mutableIntStateOf(0) }
    var state by remember(source) { mutableStateOf<UiState<List<HomeShelf>>>(UiState.Loading) }
    var activeDetail by remember { mutableStateOf<SourceDetailTarget?>(null) }
    var showAppleSignIn by remember { mutableStateOf(false) }

    LaunchedEffect(source, spotifyToken, appleToken, spotifyEpoch, appleEpoch, refreshNonce) {
        state = UiState.Loading
        val res = if (source == AppMusicSource.SPOTIFY) {
            SpotifyAppRepository.loadHome()
        } else {
            AppleMusicAppRepository.loadHome()
        }
        state = res.fold(
            onSuccess = { UiState.Success(it) },
            onFailure = { UiState.Error(it.message ?: "Unable to load ${source.label} home feed") },
        )
    }

    if (showAppleSignIn) {
        MobileAppleMusicSignInDialog(
            onDismiss = { showAppleSignIn = false },
            onSignedIn = {
                showAppleSignIn = false
                refreshNonce++
                onNotice("Apple Music connected")
            },
        )
    }

    activeDetail?.let { target ->
        MobileSourceDetailDialog(
            source = source,
            target = target,
            onDismiss = { activeDetail = null },
            onPlaySongs = onPlaySongs,
            onNotice = onNotice,
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SrcBg),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 28.dp,
            start = 16.dp,
            end = 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "source_banner_${source.id}") {
            SourceHeaderBanner(
                source = source,
                accent = accent,
                isSignedIn = isSignedIn,
                onConnect = {
                    if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                    else showAppleSignIn = true
                },
                onImport = {
                    if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                    else if (!isSignedIn) showAppleSignIn = true
                    else onNotice("Open any Apple Music playlist and tap Import to save it to Library")
                },
                onRefresh = {
                    if (source == AppMusicSource.SPOTIFY) SpotifyAppRepository.requestSync()
                    else AppleMusicAppRepository.requestSync()
                    refreshNonce++
                },
            )
        }

        when (val st = state) {
            is UiState.Loading -> {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = accent, strokeWidth = 2.5.dp)
                    }
                }
            }
            is UiState.Error -> {
                item(key = "error") {
                    SourceMessageCard(
                        title = "Couldn't load ${source.label}",
                        message = st.message,
                        actionLabel = if (!isSignedIn) "Connect ${source.label}" else "Retry",
                        accent = accent,
                        onAction = {
                            if (!isSignedIn) {
                                if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                                else showAppleSignIn = true
                            } else {
                                refreshNonce++
                            }
                        },
                    )
                }
            }
            is UiState.Success -> {
                if (st.data.isEmpty()) {
                    item(key = "empty") {
                        SourceMessageCard(
                            title = "${source.label} feed is empty",
                            message = if (isSignedIn) {
                                "Tap refresh or search to start listening on ${source.label}."
                            } else {
                                "Connect your ${source.label} account to load your personalized feed and playlists."
                            },
                            actionLabel = if (isSignedIn) "Refresh" else "Connect ${source.label}",
                            accent = accent,
                            onAction = {
                                if (isSignedIn) refreshNonce++
                                else if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                                else showAppleSignIn = true
                            },
                        )
                    }
                } else {
                    itemsIndexed(st.data, key = { idx, shelf -> "${source.id}_shelf_${idx}_${shelf.title}" }) { _, shelf ->
                        SourceShelfBlock(
                            shelf = shelf,
                            onPlaySongs = onPlaySongs,
                            onOpenBrowse = { item ->
                                val bid = item.browseId ?: return@SourceShelfBlock
                                activeDetail = SourceDetailTarget(
                                    browseId = bid,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    thumbnailUrl = item.thumbnailUrl,
                                    type = guessBrowseType(bid),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MobileSourceLibraryScreen(
    source: AppMusicSource,
    contentPadding: PaddingValues,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenSpotifyImporter: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val spotifyToken by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    val appleToken by AppSettings.appleMusicUserToken.collectAsStateWithLifecycle()
    val spotifyEpoch by SpotifyAppRepository.syncEpoch.collectAsStateWithLifecycle()
    val appleEpoch by AppleMusicAppRepository.syncEpoch.collectAsStateWithLifecycle()
    val isSignedIn = if (source == AppMusicSource.SPOTIFY) spotifyToken.isNotBlank() else appleToken.isNotBlank()
    val accent = sourceAccent(source)

    var refreshNonce by remember { mutableIntStateOf(0) }
    var state by remember(source) { mutableStateOf<UiState<LibraryPage>>(UiState.Loading) }
    var activeDetail by remember { mutableStateOf<SourceDetailTarget?>(null) }
    var showAppleSignIn by remember { mutableStateOf(false) }

    LaunchedEffect(source, spotifyToken, appleToken, spotifyEpoch, appleEpoch, refreshNonce) {
        if (!isSignedIn) {
            state = UiState.Success(LibraryPage(emptyList(), emptyList(), emptyList()))
            return@LaunchedEffect
        }
        state = UiState.Loading
        val res = if (source == AppMusicSource.SPOTIFY) {
            SpotifyAppRepository.loadLibrary()
        } else {
            AppleMusicAppRepository.loadLibrary()
        }
        state = res.fold(
            onSuccess = { UiState.Success(it) },
            onFailure = { UiState.Error(it.message ?: "Unable to load ${source.label} library") },
        )
    }

    if (showAppleSignIn) {
        MobileAppleMusicSignInDialog(
            onDismiss = { showAppleSignIn = false },
            onSignedIn = {
                showAppleSignIn = false
                refreshNonce++
                onNotice("Apple Music connected — importing playlists")
            },
        )
    }

    activeDetail?.let { target ->
        MobileSourceDetailDialog(
            source = source,
            target = target,
            onDismiss = { activeDetail = null },
            onPlaySongs = onPlaySongs,
            onNotice = onNotice,
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SrcBg),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 28.dp,
            start = 16.dp,
            end = 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "lib_header_${source.id}") {
            SourceHeaderBanner(
                source = source,
                accent = accent,
                isSignedIn = isSignedIn,
                onConnect = {
                    if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                    else showAppleSignIn = true
                },
                onImport = {
                    if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                    else if (!isSignedIn) showAppleSignIn = true
                    else onNotice("Tap any Apple Music playlist below and hit Import to save it to Music+")
                },
                onRefresh = {
                    if (source == AppMusicSource.SPOTIFY) SpotifyAppRepository.requestSync()
                    else AppleMusicAppRepository.requestSync()
                    refreshNonce++
                },
            )
        }

        if (!isSignedIn) {
            item(key = "lib_signin_prompt") {
                SourceMessageCard(
                    title = "Import your ${source.label} Library",
                    message = "Sign in to ${source.label} to view and import your playlists, liked songs, and saved albums right inside Music+.",
                    actionLabel = "Connect ${source.label}",
                    accent = accent,
                    onAction = {
                        if (source == AppMusicSource.SPOTIFY) onOpenSpotifyImporter()
                        else showAppleSignIn = true
                    },
                )
            }
        } else {
            when (val st = state) {
                is UiState.Loading -> {
                    item(key = "lib_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = accent, strokeWidth = 2.5.dp)
                        }
                    }
                }
                is UiState.Error -> {
                    item(key = "lib_error") {
                        SourceMessageCard(
                            title = "Library sync failed",
                            message = st.message,
                            actionLabel = "Retry",
                            accent = accent,
                            onAction = { refreshNonce++ },
                        )
                    }
                }
                is UiState.Success -> {
                    val lib = st.data
                    if (lib.likedSongs.isNotEmpty()) {
                        item(key = "lib_liked_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (source == AppMusicSource.SPOTIFY) "Liked Songs (${lib.likedSongs.size})" else "Favorite Songs (${lib.likedSongs.size})",
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedButton(
                                    onClick = { com.music.bitchord.playback.QueueShuffle.disableForNextQueue(); onPlaySongs(lib.likedSongs, 0) },
                                    border = BorderStroke(1.dp, accent),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text("Play All", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        itemsIndexed(lib.likedSongs.take(12), key = { idx, s -> "liked_${idx}_${s.videoId}" }) { idx, song ->
                            SourceTrackRow(song = song, onClick = { onPlaySongs(lib.likedSongs, idx) })
                        }
                    }

                    itemsIndexed(lib.shelves, key = { idx, shelf -> "lib_shelf_${idx}_${shelf.title}" }) { _, shelf ->
                        SourceShelfBlock(
                            shelf = shelf,
                            onPlaySongs = onPlaySongs,
                            onOpenBrowse = { item ->
                                val bid = item.browseId ?: return@SourceShelfBlock
                                activeDetail = SourceDetailTarget(
                                    browseId = bid,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    thumbnailUrl = item.thumbnailUrl,
                                    type = guessBrowseType(bid),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MobileSourceSearchScreen(
    source: AppMusicSource,
    contentPadding: PaddingValues,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onNotice: (String) -> Unit,
) {
    val accent = sourceAccent(source)
    var query by remember(source) { mutableStateOf("") }
    var filter by remember(source) { mutableStateOf(SearchFilter.ALL) }
    var loading by remember(source) { mutableStateOf(false) }
    var error by remember(source) { mutableStateOf<String?>(null) }
    var results by remember(source) { mutableStateOf<List<SearchResult>>(emptyList()) }
    var activeDetail by remember { mutableStateOf<SourceDetailTarget?>(null) }

    val filters = remember {
        listOf(SearchFilter.ALL, SearchFilter.SONGS, SearchFilter.ALBUMS, SearchFilter.PLAYLISTS, SearchFilter.ARTISTS)
    }

    LaunchedEffect(source, query, filter) {
        val q = query.trim()
        if (q.isEmpty()) {
            loading = false
            error = null
            results = emptyList()
            return@LaunchedEffect
        }
        delay(320L)
        loading = true
        error = null
        val res = if (source == AppMusicSource.SPOTIFY) {
            SpotifyAppRepository.search(q, filter)
        } else {
            AppleMusicAppRepository.search(q, filter)
        }
        loading = false
        res.fold(
            onSuccess = { results = it },
            onFailure = { error = it.message ?: "Search failed" },
        )
    }

    activeDetail?.let { target ->
        MobileSourceDetailDialog(
            source = source,
            target = target,
            onDismiss = { activeDetail = null },
            onPlaySongs = onPlaySongs,
            onNotice = onNotice,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SrcBg)
            .padding(top = contentPadding.calculateTopPadding() + 8.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search ${source.label}...", color = SrcSecondary) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = accent) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = SrcSecondary)
                    }
                }
            } else null,
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = SrcBorder,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = accent,
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filters, key = { it.name }) { f ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(f.label, fontSize = 12.5.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accent.copy(alpha = 0.22f),
                        selectedLabelColor = Color.White,
                        containerColor = SrcSurface,
                        labelColor = SrcSecondary,
                    ),
                )
            }
        }

        when {
            loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.5.dp)
                }
            }
            !error.isNullOrBlank() -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(error.orEmpty(), color = SrcSecondary, textAlign = TextAlign.Center)
                }
            }
            query.isBlank() -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Search songs, albums, playlists, and artists on ${source.label}",
                        color = SrcSecondary,
                        textAlign = TextAlign.Center,
                        fontSize = 14.sp,
                    )
                }
            }
            results.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("No results found on ${source.label}", color = SrcSecondary)
                }
            }
            else -> {
                val allTrackSongs = remember(results) {
                    results.mapNotNull {
                        when (it) {
                            is SearchResult.TopTrack -> it.song
                            is SearchResult.Track -> it.song
                            is SearchResult.Browse -> null
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = contentPadding.calculateBottomPadding() + 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(results, key = { idx, item -> "sr_${idx}_${item.hashCode()}" }) { _, item ->
                        when (item) {
                            is SearchResult.TopTrack -> SourceTrackRow(
                                song = item.song,
                                onClick = {
                                    val i = allTrackSongs.indexOfFirst { it.videoId == item.song.videoId }.coerceAtLeast(0)
                                    onPlaySongs(allTrackSongs, i)
                                },
                            )
                            is SearchResult.Track -> SourceTrackRow(
                                song = item.song,
                                onClick = {
                                    val i = allTrackSongs.indexOfFirst { it.videoId == item.song.videoId }.coerceAtLeast(0)
                                    onPlaySongs(allTrackSongs, i)
                                },
                            )
                            is SearchResult.Browse -> SourceBrowseRow(
                                item = item.item,
                                onClick = {
                                    activeDetail = SourceDetailTarget(
                                        browseId = item.item.browseId,
                                        title = item.item.title,
                                        subtitle = item.item.subtitle,
                                        thumbnailUrl = item.item.thumbnailUrl,
                                        type = item.item.type,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceHeaderBanner(
    source: AppMusicSource,
    accent: Color,
    isSignedIn: Boolean,
    onConnect: () -> Unit,
    onImport: () -> Unit,
    onRefresh: () -> Unit,
) {
    Surface(
        color = SrcCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Image(
                        painter = painterResource(sourceLogoRes(source)),
                        contentDescription = source.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .height(22.dp)
                            .widthIn(max = 112.dp),
                    )
                    Text(
                        text = if (isSignedIn) "Account connected · Synced feed & playlists" else "Public charts active · Sign in for your playlists",
                        color = SrcSecondary,
                        fontSize = 12.sp,
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onConnect,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = if (isSignedIn) "${source.shortLabel} Account" else "Sign in to ${source.shortLabel}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = onImport,
                    border = BorderStroke(1.dp, SrcBorder),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import Playlists", color = Color.White, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SourceMessageCard(
    title: String,
    message: String,
    actionLabel: String,
    accent: Color,
    onAction: () -> Unit,
) {
    Surface(
        color = SrcCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, SrcBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(message, color = SrcSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(actionLabel, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SourceShelfBlock(
    shelf: HomeShelf,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenBrowse: (ShelfItem) -> Unit,
) {
    val shelfSongs = remember(shelf.items) {
        shelf.items.mapNotNull { item ->
            val vid = item.videoId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Song(
                videoId = vid,
                title = item.title,
                artist = item.subtitle,
                thumbnailUrl = item.thumbnailUrl,
                albumName = item.albumTitle,
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            if (shelf.subtitle.isNotBlank()) {
                Text(shelf.subtitle, color = SrcSecondary, fontSize = 11.5.sp)
            }
            Text(
                text = shelf.title,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (shelf.layout == ShelfLayout.LIST && shelfSongs.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                shelfSongs.take(8).forEachIndexed { idx, song ->
                    SourceTrackRow(song = song, onClick = { onPlaySongs(shelfSongs, idx) })
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(shelf.items, key = { idx, item -> "item_${idx}_${item.videoId ?: item.browseId ?: item.title}" }) { _, item ->
                    Column(
                        modifier = Modifier
                            .width(140.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                if (!item.videoId.isNullOrBlank()) {
                                    val i = shelfSongs.indexOfFirst { it.videoId == item.videoId }.coerceAtLeast(0)
                                    if (shelfSongs.isNotEmpty()) onPlaySongs(shelfSongs, i)
                                } else if (!item.browseId.isNullOrBlank()) {
                                    onOpenBrowse(item)
                                }
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(140.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SrcSurface),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!item.thumbnailUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = item.thumbnailUrl,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = SrcSecondary, modifier = Modifier.size(36.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = item.title,
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.subtitle.isNotBlank()) {
                            Text(
                                text = item.subtitle,
                                color = SrcSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceTrackRow(
    song: Song,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SrcCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(SrcSurface),
            contentAlignment = Alignment.Center,
        ) {
            if (!song.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = song.thumbnailUrl,
                    contentDescription = song.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = SrcSecondary, modifier = Modifier.size(22.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = Color.White,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (song.artist.isNotBlank()) {
                Text(
                    text = song.artist,
                    color = SrcSecondary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SourceBrowseRow(
    item: BrowseItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SrcCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(if (item.type == BrowseType.ARTIST) CircleShape else RoundedCornerShape(10.dp))
                .background(SrcSurface),
            contentAlignment = Alignment.Center,
        ) {
            if (!item.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = SrcSecondary, modifier = Modifier.size(22.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.subtitle.ifBlank { item.type.name.lowercase().replaceFirstChar { it.uppercase() } },
                color = SrcSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MobileSourceDetailDialog(
    source: AppMusicSource,
    target: SourceDetailTarget,
    onDismiss: () -> Unit,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onNotice: (String) -> Unit,
) {
    val accent = sourceAccent(source)
    val scope = rememberCoroutineScope()
    var detail by remember(target.browseId) { mutableStateOf<UiState<DetailPage>>(UiState.Loading) }
    var importing by remember { mutableStateOf(false) }

    LaunchedEffect(source, target.browseId) {
        detail = UiState.Loading
        val res = if (source == AppMusicSource.SPOTIFY) {
            SpotifyAppRepository.loadDetail(
                browseId = target.browseId,
                fallbackTitle = target.title,
                fallbackSubtitle = target.subtitle,
                fallbackThumbnail = target.thumbnailUrl,
                type = target.type,
            )
        } else {
            AppleMusicAppRepository.loadDetail(
                browseId = target.browseId,
                fallbackTitle = target.title,
                fallbackSubtitle = target.subtitle,
                fallbackThumbnail = target.thumbnailUrl,
                type = target.type,
            )
        }
        detail = res.fold(
            onSuccess = { UiState.Success(it) },
            onFailure = { UiState.Error(it.message ?: "Unable to open ${target.title}") },
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(SrcBg)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Image(
                    painter = painterResource(sourceLogoRes(source)),
                    contentDescription = source.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .height(20.dp)
                        .widthIn(max = 100.dp),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            when (val st = detail) {
                is UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = accent, strokeWidth = 2.5.dp)
                    }
                }
                is UiState.Error -> {
                    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(st.message, color = SrcSecondary, textAlign = TextAlign.Center)
                    }
                }
                is UiState.Success -> {
                    val page = st.data
                    val songs = (page.songs as? UiState.Success)?.data.orEmpty()
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "detail_hero") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(180.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(SrcSurface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val art = page.thumbnailUrl ?: target.thumbnailUrl
                                    if (!art.isNullOrBlank()) {
                                        AsyncImage(
                                            model = art,
                                            contentDescription = page.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = SrcSecondary, modifier = Modifier.size(48.dp))
                                    }
                                }
                                Text(
                                    text = page.title,
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                )
                                if (page.subtitle.isNotBlank()) {
                                    Text(
                                        text = page.subtitle,
                                        color = SrcSecondary,
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center,
                                    )
                                }

                                if (songs.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            onClick = { com.music.bitchord.playback.QueueShuffle.disableForNextQueue(); onPlaySongs(songs, 0) },
                                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Play", fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { com.music.bitchord.playback.QueueShuffle.enableForNextQueue(); onPlaySongs(songs, songs.indices.random()) },
                                            border = BorderStroke(1.dp, SrcBorder),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Shuffle", color = Color.White)
                                        }
                                    }

                                    OutlinedButton(
                                        enabled = !importing,
                                        onClick = {
                                            importing = true
                                            scope.launch {
                                                val savedCount = withContext(Dispatchers.IO) {
                                                    val toSave = songs.mapNotNull { s ->
                                                        when {
                                                            SpotifyAppRepository.isSpotifySong(s) -> SpotifyAppRepository.resolveSingleSong(s) ?: s
                                                            AppleMusicAppRepository.isAppleSong(s) -> AppleMusicAppRepository.resolveSingleSong(s) ?: s
                                                            else -> s
                                                        }
                                                    }
                                                    if (toSave.isNotEmpty()) {
                                                        LocalPlaylistStore.savePlaylist(page.title, toSave)
                                                    }
                                                    toSave.size
                                                }
                                                importing = false
                                                onNotice("Imported \"${page.title}\" ($savedCount tracks) to Music+ Library")
                                            }
                                        },
                                        border = BorderStroke(1.dp, accent),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (importing) "Importing playlist..." else "Import Playlist to Music+ Library",
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }

                        itemsIndexed(songs, key = { idx, s -> "dt_${idx}_${s.videoId}" }) { idx, song ->
                            SourceTrackRow(song = song, onClick = { onPlaySongs(songs, idx) })
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MobileAppleMusicSignInDialog(
    onDismiss: () -> Unit,
    onSignedIn: () -> Unit,
) {
    var manualToken by remember { mutableStateOf(AppSettings.appleMusicUserToken.value) }
    var statusText by remember { mutableStateOf("Sign in to Apple Music below — Music+ will capture your session automatically.") }
    var captured by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(SrcBg)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Sign in to Apple Music", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            Text(
                text = statusText,
                color = SrcSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

                            override fun onPageFinished(view: WebView, url: String?) {
                                super.onPageFinished(view, url)
                                if (captured) return
                                val cookies = CookieManager.getInstance().getCookie("https://music.apple.com").orEmpty()
                                val tokenMatch = Regex("""(?:^|;\s*)media-user-token=([^;\s]+)""").find(cookies)
                                val cookieToken = tokenMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
                                if (cookieToken.length > 20) {
                                    captured = true
                                    AppSettings.setAppleMusicAuth(cookieToken)
                                    AppleMusicAppRepository.requestSync()
                                    onSignedIn()
                                    return
                                }
                                view.evaluateJavascript(
                                    """(function(){try{return (window.MusicKit&&MusicKit.getInstance&&MusicKit.getInstance().musicUserToken)||localStorage.getItem('music.ampwebplay.media-user-token')||'';}catch(e){return '';}})();""",
                                ) { raw ->
                                    val clean = raw?.trim()?.trim('"').orEmpty()
                                    if (!captured && clean.length > 20 && clean != "null") {
                                        captured = true
                                        AppSettings.setAppleMusicAuth(clean)
                                        AppleMusicAppRepository.requestSync()
                                        onSignedIn()
                                    }
                                }
                            }
                        }
                        loadUrl("https://music.apple.com")
                    }
                },
            )

            // Manual fallback bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SrcCard)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = manualToken,
                    onValueChange = { manualToken = it },
                    placeholder = { Text("Or paste media-user-token", color = SrcSecondary, fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppleAccent,
                        unfocusedBorderColor = SrcBorder,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = AppleAccent,
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = manualToken.trim().length > 10,
                    onClick = {
                        AppSettings.setAppleMusicAuth(manualToken.trim())
                        AppleMusicAppRepository.requestSync()
                        onSignedIn()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleAccent, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
