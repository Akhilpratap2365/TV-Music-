package com.music.bitchord.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.canvas.AppleArtistArt
import com.music.bitchord.data.canvas.AppleArtistArtRepository
import com.music.bitchord.data.canvas.ArtistSignature
import com.music.bitchord.data.canvas.ArtistSignatureRepository
import com.music.bitchord.data.canvas.appleCatalogue
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.delay

internal class ArtistHeaderArtState(
    val appleArt: AppleArtistArt?,
    val appleChecked: Boolean,
    val signature: ArtistSignature?,
)

@Composable
internal fun rememberArtistHeaderArtState(
    page: DetailPage,
    rawSongs: List<Song>,
    localArtistAlbums: List<LocalGroup>,
    isArtistLayout: Boolean,
    localArtistPage: Boolean,
    isGenericArtistName: Boolean,
    songsLoading: Boolean,
    nameSettled: Boolean,
): ArtistHeaderArtState {
    var appleArt by remember(page.browseId) {
        mutableStateOf(if (isArtistLayout && !isGenericArtistName) AppleArtistArtRepository.cached(page.browseId) else null)
    }
    var appleChecked by remember(page.browseId) {
        mutableStateOf(!isArtistLayout || isGenericArtistName)
    }
    var appleAttempted by remember(page.browseId) {
        mutableStateOf(false)
    }
    LaunchedEffect(page.browseId, page.title, songsLoading, localArtistPage, rawSongs.size, isGenericArtistName) {
        if (!isArtistLayout || isGenericArtistName) {
            appleChecked = true
            return@LaunchedEffect
        }
        if (songsLoading) {
            if (!appleAttempted && appleArt == null) appleChecked = false
            return@LaunchedEffect
        }
        if (!appleAttempted && appleArt == null) appleChecked = false
        val lookupName = if (localArtistPage) {
            primaryArtistForArtworkLookup(page.title).ifBlank { page.title }
        } else {
            page.title
        }
        val catalogue: () -> List<String> = if (localArtistPage) {
            { localArtistAppleCatalogue(rawSongs, localArtistAlbums) }
        } else {
            { page.appleCatalogue() }
        }
        appleArt = AppleArtistArtRepository.artFor(page.browseId, lookupName, catalogue) ?: appleArt
        appleAttempted = true
        appleChecked = true
    }

    val signatureEnabled by AppSettings.signatureApiEnabled.collectAsStateWithLifecycle()
    val signatureBaseUrl by AppSettings.signatureApiUrl.collectAsStateWithLifecycle()
    val signatureUpdates by ArtistSignatureRepository.updates.collectAsStateWithLifecycle()
    val signatureBase = ArtistSignatureRepository.effectiveBaseUrl(signatureEnabled, signatureBaseUrl)
    var signature by remember(page.browseId) {
        mutableStateOf(if (isArtistLayout) ArtistSignatureRepository.cached(page.title, signatureBase) else null)
    }
    LaunchedEffect(page.browseId, page.title, nameSettled, signatureEnabled, signatureBaseUrl, signatureUpdates, isGenericArtistName) {
        if (!isArtistLayout || !nameSettled || isGenericArtistName) return@LaunchedEffect
        val base = signatureBase
        if (base == null) {
            signature = null
            return@LaunchedEffect
        }
        val backoff = listOf(0L, 5_000L, 15_000L, 30_000L)
        for (wait in backoff) {
            if (wait > 0) delay(wait)
            signature = ArtistSignatureRepository.cached(page.title, base)
                ?: ArtistSignatureRepository.signatureFor(page.title, base)
                ?: signature
            if (signature != null) return@LaunchedEffect
        }
    }

    return ArtistHeaderArtState(
        appleArt = appleArt,
        appleChecked = appleChecked,
        signature = signature,
    )
}
