package com.music.bitchord.ui.components

import android.app.Activity
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalAudioMetadata
import com.music.bitchord.data.LocalFileOps
import com.music.bitchord.data.LocalTagWriter
import com.music.bitchord.data.tags.TagSaveResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.theme.AccentRed
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalTagEditorDialog(
    song: Song,
    onSaved: (Song) -> Unit,
    onChangeArtwork: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported() && !reduceDynamicBlur
    val directWrite = remember(song.videoId) { LocalTagWriter.supportsDirectFileWrite(song) }

    var title by remember(song.videoId) { mutableStateOf(song.title) }
    var artist by remember(song.videoId) { mutableStateOf(song.artist) }
    var album by remember(song.videoId) { mutableStateOf(song.albumName.orEmpty()) }
    var albumArtist by remember(song.videoId) { mutableStateOf(song.localAlbumArtist.orEmpty()) }
    var trackText by remember(song.videoId) { mutableStateOf(song.trackNumber?.toString().orEmpty()) }
    var discText by remember(song.videoId) { mutableStateOf(song.localDiscNumber?.toString().orEmpty()) }
    var genre by remember(song.videoId) {
        mutableStateOf(FastAudioTagReader.cleanId3Genre(song.localGenre, allowBareNumeric = false).orEmpty())
    }
    var year by remember(song.videoId) {
        mutableStateOf(song.localYear?.takeIf { it in 1000..2999 }?.toString().orEmpty())
    }
    var userEditedGenre by remember(song.videoId) { mutableStateOf(false) }
    var userEditedYear by remember(song.videoId) { mutableStateOf(false) }
    var hydrating by remember(song.videoId) { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var errorNotice by remember(song.videoId) { mutableStateOf<String?>(null) }
    var canOfferAllFiles by remember(song.videoId) { mutableStateOf(false) }
    var canOfferAppOnly by remember(song.videoId) { mutableStateOf(false) }
    var pendingTags by remember { mutableStateOf<LocalTagWriter.EditableTags?>(null) }
    val mayNeedAllFilesPrompt = remember(song.videoId) {
        directWrite &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            !LocalFileOps.hasAllFilesAccess() &&
            !AppSettings.localAllFilesPromptShown.value &&
            LocalFileOps.allFilesSettingsIntent(context) != null
    }
    var checkingAllFilesAccess by remember(song.videoId) { mutableStateOf(mayNeedAllFilesPrompt) }
    var showAllFilesPrompt by remember(song.videoId) { mutableStateOf(false) }

    LaunchedEffect(song.videoId, mayNeedAllFilesPrompt) {
        if (!mayNeedAllFilesPrompt) return@LaunchedEffect
        try {
            showAllFilesPrompt = withContext(Dispatchers.IO) {
                runCatching {
                    com.music.bitchord.data.tags.LocalTagStorage.needsAllFilesAccessForEdit(context, song)
                }.getOrDefault(false)
            }
        } finally {
            checkingAllFilesAccess = false
        }
    }

    LaunchedEffect(song.videoId) {
        try {
            val (loadedGenre, loadedYear) = withContext(Dispatchers.IO) {
                val file = song.localPath?.let(::File)?.takeIf { it.exists() && it.canRead() }
                val fast = file?.let(FastAudioTagReader::readFile)
                val ret = if (fast?.genre == null || fast.year == null) {
                    LocalAudioMetadata.extractFromRetriever(
                        context = context,
                        file = file,
                        uriString = song.localUri,
                    )
                } else {
                    null
                }
                val g = FastAudioTagReader.cleanId3Genre(fast?.genre ?: ret?.genre, allowBareNumeric = false).orEmpty()
                val y = (fast?.year ?: ret?.year)?.takeIf { it in 1000..2999 }?.toString().orEmpty()
                g to y
            }
            if (!userEditedGenre && genre.isEmpty() && loadedGenre.isNotEmpty()) genre = loadedGenre
            if (!userEditedYear && year.isEmpty() && loadedYear.isNotEmpty()) year = loadedYear
        } finally {
            hydrating = false
        }
    }

    fun executeSave(
        tags: LocalTagWriter.EditableTags,
        afterGrant: Boolean,
        requestWriteLauncher: (IntentSenderRequest) -> Unit,
    ) {
        saving = true
        errorNotice = null
        canOfferAllFiles = false
        canOfferAppOnly = false
        scope.launch {
            when (val res = LocalTagWriter.saveTags(context, song, tags, afterSystemGrant = afterGrant)) {
                is TagSaveResult.SavedToFile -> {
                    saving = false
                    Toast.makeText(context, R.string.local_edit_tags_saved, Toast.LENGTH_SHORT).show()
                    onSaved(res.updatedSong)
                    onDismiss()
                }
                is TagSaveResult.SavedAppOnly -> {
                    saving = false
                    Toast.makeText(context, R.string.local_edit_tags_saved_app_only, Toast.LENGTH_SHORT).show()
                    onSaved(res.updatedSong)
                    onDismiss()
                }
                is TagSaveResult.NeedsWritePermission -> {
                    saving = false
                    pendingTags = tags
                    requestWriteLauncher(IntentSenderRequest.Builder(res.intentSender).build())
                }
                is TagSaveResult.Error -> {
                    saving = false
                    errorNotice = context.getString(R.string.local_edit_tags_failed)
                    canOfferAllFiles = res.canOfferAllFilesSettings
                    canOfferAppOnly = res.canOfferAppOnlyFallback
                }
            }
        }
    }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val tags = pendingTags
        pendingTags = null
        if (result.resultCode == Activity.RESULT_OK && tags != null) {
            executeSave(tags, afterGrant = true) {}
        } else if (tags != null) {
            errorNotice = context.getString(R.string.local_edit_tags_permission_denied)
            canOfferAllFiles = !LocalFileOps.hasAllFilesAccess() && LocalFileOps.allFilesSettingsIntent(context) != null
            canOfferAppOnly = true
        }
    }

    fun currentTags() = LocalTagWriter.EditableTags(
        title = title.trim(),
        artist = artist.trim(),
        album = album.trim(),
        albumArtist = albumArtist.trim(),
        trackNumber = trackText.trim().toIntOrNull()?.takeIf { it > 0 },
        discNumber = discText.trim().toIntOrNull()?.takeIf { it > 0 },
        genre = genre.trim(),
        year = year.trim(),
    )

    fun saveAppOnlyFallback() {
        saving = true
        errorNotice = null
        scope.launch {
            val res = LocalTagWriter.saveTagsAppOnly(context, song, currentTags())
            saving = false
            Toast.makeText(context, R.string.local_edit_tags_saved_app_only, Toast.LENGTH_SHORT).show()
            onSaved(res.updatedSong)
            onDismiss()
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = scheme.primary,
        unfocusedBorderColor = scheme.outline,
        focusedLabelColor = scheme.onSurface,
        unfocusedLabelColor = scheme.onSurfaceVariant,
        focusedTextColor = scheme.onSurface,
        unfocusedTextColor = scheme.onSurface,
        cursorColor = scheme.primary,
    )

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp >= 560 && configuration.screenWidthDp > configuration.screenHeightDp

    if (checkingAllFilesAccess) return
    if (showAllFilesPrompt) {
        LocalAllFilesAccessPromptDialog(
            onOpenSettings = {
                showAllFilesPrompt = false
                AppSettings.markLocalAllFilesPromptShown()
                LocalFileOps.allFilesSettingsIntent(context)?.let { runCatching { context.startActivity(it) } }
                onDismiss()
            },
            onContinueWithPrompt = {
                showAllFilesPrompt = false
                AppSettings.markLocalAllFilesPromptShown()
            },
            onDismiss = {
                showAllFilesPrompt = false
                onDismiss()
            },
        )
        return
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = if (isLandscape) 8.dp else 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val dialogWidth = if (isLandscape) (maxWidth * 0.92f).coerceAtMost(640.dp) else maxWidth.coerceAtMost(480.dp)
            val dialogMaxHeight = (maxHeight * 0.96f).coerceAtMost(if (isLandscape) 520.dp else 700.dp)

            val dialogShape = RoundedCornerShape(24.dp)

            Surface(
                modifier = Modifier
                    .width(dialogWidth)
                    .heightIn(max = dialogMaxHeight)
                    .then(if (useGlass) Modifier.liquidGlassRim(dialogShape) else Modifier),
                shape = dialogShape,
                color = if (useGlass) scheme.surface.copy(alpha = 0.86f) else scheme.surface,
                contentColor = scheme.onSurface,
                border = if (useGlass) {
                    BorderStroke(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR)
                } else {
                    BorderStroke(1.dp, scheme.outline)
                },
                tonalElevation = 0.dp,
            ) {
                Column(Modifier.padding(if (isLandscape) 12.dp else 16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.local_edit_tags_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!directWrite) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.local_edit_tags_app_only_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(scheme.onSurface.copy(alpha = 0.08f))
                                        .border(1.dp, scheme.outline.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        IconButton(onClick = { if (!saving) onDismiss() }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cancel), tint = scheme.onSurface)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = scheme.outline.copy(alpha = 0.6f))
                    Spacer(Modifier.height(8.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (onChangeArtwork != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(scheme.onSurface.copy(alpha = 0.05f))
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(scheme.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Album,
                                        contentDescription = null,
                                        tint = scheme.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp),
                                    )
                                    val thumbModel = com.music.bitchord.ui.graphics.rememberCompactArtworkRequest(
                                        song.thumbnailUrl,
                                        com.music.bitchord.data.model.ROW_ART_PX,
                                    )
                                    if (thumbModel != null) {
                                        coil3.compose.AsyncImage(
                                            model = thumbModel,
                                            contentDescription = null,
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth().height(52.dp),
                                        )
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = scheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = song.albumName ?: song.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val artworkPillShape = CircleShape
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 132.dp)
                                        .heightIn(min = 38.dp)
                                        .clip(artworkPillShape)
                                        .background(
                                            if (useGlass) glassIndicatorColor() else scheme.onSurface.copy(alpha = 0.08f)
                                        )
                                        .then(
                                            if (useGlass) {
                                                Modifier.liquidGlassRim(artworkPillShape)
                                            } else {
                                                Modifier.border(1.dp, scheme.outline.copy(alpha = 0.55f), artworkPillShape)
                                            }
                                        )
                                        .clickable(enabled = !saving, onClick = onChangeArtwork)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.change_artwork),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = if (!saving) scheme.onSurface else scheme.onSurface.copy(alpha = 0.4f),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (isLandscape) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = title,
                                    onValueChange = { title = it },
                                    label = { Text(stringResource(R.string.local_edit_tags_field_title)) },
                                    singleLine = true,
                                    colors = fieldColors,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = artist,
                                    onValueChange = { artist = it },
                                    label = { Text(stringResource(R.string.local_edit_tags_field_artist)) },
                                    singleLine = true,
                                    colors = fieldColors,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = album,
                                    onValueChange = { album = it },
                                    label = { Text(stringResource(R.string.local_edit_tags_field_album)) },
                                    singleLine = true,
                                    colors = fieldColors,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = albumArtist,
                                    onValueChange = { albumArtist = it },
                                    label = { Text(stringResource(R.string.local_edit_tags_field_album_artist)) },
                                    singleLine = true,
                                    colors = fieldColors,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        } else {
                            OutlinedTextField(
                                value = title,
                                onValueChange = { title = it },
                                label = { Text(stringResource(R.string.local_edit_tags_field_title)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = artist,
                                onValueChange = { artist = it },
                                label = { Text(stringResource(R.string.local_edit_tags_field_artist)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = album,
                                onValueChange = { album = it },
                                label = { Text(stringResource(R.string.local_edit_tags_field_album)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = albumArtist,
                                onValueChange = { albumArtist = it },
                                label = { Text(stringResource(R.string.local_edit_tags_field_album_artist)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = trackText,
                                onValueChange = { trackText = it.filter(Char::isDigit).take(4) },
                                label = { Text(stringResource(R.string.local_edit_tags_field_track)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = discText,
                                onValueChange = { discText = it.filter(Char::isDigit).take(3) },
                                label = { Text(stringResource(R.string.local_edit_tags_field_disc)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = genre,
                                onValueChange = {
                                    userEditedGenre = true
                                    genre = it
                                },
                                label = { Text(stringResource(R.string.local_edit_tags_field_genre)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.weight(1.4f),
                            )
                            OutlinedTextField(
                                value = year,
                                onValueChange = {
                                    userEditedYear = true
                                    year = it.filter(Char::isDigit).take(4)
                                },
                                label = { Text(stringResource(R.string.local_edit_tags_field_year)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (errorNotice != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(scheme.onSurface.copy(alpha = 0.06f))
                                    .border(1.dp, scheme.outline.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = errorNotice.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurface,
                                )
                                if (canOfferAllFiles || canOfferAppOnly) {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (canOfferAllFiles) {
                                            TextButton(
                                                onClick = {
                                                    LocalFileOps.allFilesSettingsIntent(context)?.let {
                                                        runCatching { context.startActivity(it) }
                                                    }
                                                },
                                                enabled = !saving,
                                                colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface),
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.local_edit_tags_grant_all_files_action),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (canOfferAppOnly) {
                                            TextButton(
                                                onClick = { saveAppOnlyFallback() },
                                                enabled = !saving && title.isNotBlank(),
                                                colors = ButtonDefaults.textButtonColors(contentColor = scheme.primary),
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.local_edit_tags_save_app_only_action),
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(if (isLandscape) 8.dp else 12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !saving,
                            colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.cancel),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                executeSave(currentTags(), afterGrant = false) {
                                    writePermissionLauncher.launch(it)
                                }
                            },
                            enabled = !saving && !hydrating && title.isNotBlank(),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = scheme.primary,
                                contentColor = scheme.onPrimary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            if (saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = scheme.onPrimary,
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.done),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LocalDeleteFromDeviceDialog(
    songs: List<Song>,
    onDeleted: (List<Song>) -> Unit,
    onDismiss: () -> Unit,
) {
    if (songs.isEmpty()) return
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val totalBytes = remember(songs) { LocalFileOps.estimateTotalBytes(songs) }
    val sizeText = remember(totalBytes) { formatCompactSize(totalBytes) }
    var deleting by remember { mutableStateOf(false) }
    var showAllFilesPrompt by remember { mutableStateOf(false) }
    var pendingSystemSongs by remember { mutableStateOf<List<Song>>(emptyList()) }

    val deletePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val confirmed = pendingSystemSongs
        pendingSystemSongs = emptyList()
        if (result.resultCode == Activity.RESULT_OK && confirmed.isNotEmpty()) {
            scope.launch {
                LocalFileOps.finishDeleteAfterSystemConfirm(context, confirmed)
                Toast.makeText(context, R.string.local_delete_done, Toast.LENGTH_SHORT).show()
                onDeleted(confirmed)
                onDismiss()
            }
        } else {
            deleting = false
        }
    }

    fun startDelete() {
        deleting = true
        scope.launch {
            when (val res = LocalFileOps.deleteFromDevice(context, songs)) {
                is LocalFileOps.DeleteResult.Deleted -> {
                    deleting = false
                    Toast.makeText(context, R.string.local_delete_done, Toast.LENGTH_SHORT).show()
                    onDeleted(res.songs)
                    onDismiss()
                }
                is LocalFileOps.DeleteResult.NeedsSystemConfirm -> {
                    pendingSystemSongs = res.songs
                    deletePermissionLauncher.launch(IntentSenderRequest.Builder(res.pendingIntent.intentSender).build())
                }
                is LocalFileOps.DeleteResult.Failed -> {
                    deleting = false
                    Toast.makeText(context, R.string.local_delete_failed, Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }
        }
    }

    if (showAllFilesPrompt) {
        LocalAllFilesAccessPromptDialog(
            onOpenSettings = {
                showAllFilesPrompt = false
                AppSettings.markLocalAllFilesPromptShown()
                LocalFileOps.allFilesSettingsIntent(context)?.let { runCatching { context.startActivity(it) } }
            },
            onContinueWithPrompt = {
                showAllFilesPrompt = false
                AppSettings.markLocalAllFilesPromptShown()
                startDelete()
            },
            onDismiss = { showAllFilesPrompt = false },
        )
    }

    val message = if (songs.size == 1) {
        stringResource(R.string.local_delete_confirm_single, songs.first().title, sizeText)
    } else {
        stringResource(R.string.local_delete_confirm_multi, songs.size, sizeText)
    }

    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        containerColor = scheme.surface,
        titleContentColor = scheme.onSurface,
        textContentColor = scheme.onSurfaceVariant,
        tonalElevation = 0.dp,
        title = {
            Text(
                text = stringResource(R.string.local_delete_confirm_title),
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                text = message,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!LocalFileOps.hasAllFilesAccess() &&
                        !AppSettings.localAllFilesPromptShown.value &&
                        LocalFileOps.allFilesSettingsIntent(context) != null
                    ) {
                        showAllFilesPrompt = true
                    } else {
                        startDelete()
                    }
                },
                enabled = !deleting,
                colors = ButtonDefaults.textButtonColors(contentColor = AccentRed),
            ) {
                Text(
                    text = stringResource(R.string.local_delete_from_device),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !deleting,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface),
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

@Composable
private fun LocalAllFilesAccessPromptDialog(
    onOpenSettings: () -> Unit,
    onContinueWithPrompt: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        containerColor = scheme.surface,
        titleContentColor = scheme.onSurface,
        textContentColor = scheme.onSurfaceVariant,
        tonalElevation = 0.dp,
        title = {
            Text(
                text = stringResource(R.string.local_all_files_prompt_title),
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.local_all_files_prompt_message),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onOpenSettings,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.primary),
            ) {
                Text(
                    text = stringResource(R.string.local_all_files_open_settings),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onContinueWithPrompt,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant),
            ) {
                Text(
                    text = stringResource(R.string.local_all_files_continue_prompt),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

private fun formatCompactSize(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
