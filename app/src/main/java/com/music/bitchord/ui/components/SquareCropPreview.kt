package com.music.bitchord.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import com.music.bitchord.R
import com.music.bitchord.data.MAX_CROP_ZOOM
import com.music.bitchord.data.SquareCropSpec
import kotlin.math.abs

/**
 * Interactive 1:1 square cropper supporting 1-finger drag (pan) and 2-finger
 * pinch (zoom) purely via GPU [graphicsLayer] transforms.
 *
 * Normalized [SquareCropSpec] (`scale`, `panX`, `panY`) is the single source
 * of truth so orientation/size changes and late image intrinsic sizes never
 * produce stale gesture bounds or mismatches with
 * [com.music.bitchord.data.computeSquareCropRect].
 */
@Composable
internal fun SquareCropPreview(
    model: Any,
    boxSize: Dp,
    enabled: Boolean,
    crop: SquareCropSpec,
    onCropChange: (SquareCropSpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val density = LocalDensity.current
    val boxPx = with(density) { boxSize.toPx() }
    var srcWidth by remember(model) { mutableFloatStateOf(1f) }
    var srcHeight by remember(model) { mutableFloatStateOf(1f) }
    val previewRequest = remember(context, model) {
        ImageRequest.Builder(context)
            .data(model)
            .size(PREVIEW_DECODE_MAX_PX, PREVIEW_DECODE_MAX_PX)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            .build()
    }

    val currentEnabled by rememberUpdatedState(enabled)
    val currentCrop by rememberUpdatedState(crop)
    val currentOnCropChange by rememberUpdatedState(onCropChange)
    val currentBoxPx by rememberUpdatedState(boxPx)
    val currentSrcWidth by rememberUpdatedState(srcWidth)
    val currentSrcHeight by rememberUpdatedState(srcHeight)

    fun clampedAspectRatios(w: Float, h: Float): Pair<Float, Float> {
        if (!w.isFinite() || !h.isFinite() || w <= 0f || h <= 0f) return 1f to 1f
        val minSide = minOf(w, h)
        val rw = (w / minSide).coerceIn(1f, MAX_PREVIEW_ASPECT)
        val rh = (h / minSide).coerceIn(1f, MAX_PREVIEW_ASPECT)
        return rw to rh
    }

    fun maxTranslations(targetBoxPx: Float, w: Float, h: Float, targetScale: Float): Pair<Float, Float> {
        if (!targetBoxPx.isFinite() || targetBoxPx <= 0f || !targetScale.isFinite()) return 0f to 0f
        val (rw, rh) = clampedAspectRatios(w, h)
        val displayW = targetBoxPx * rw * targetScale
        val displayH = targetBoxPx * rh * targetScale
        return ((displayW - targetBoxPx) / 2f).coerceAtLeast(0f) to
            ((displayH - targetBoxPx) / 2f).coerceAtLeast(0f)
    }

    val (ratioW, ratioH) = clampedAspectRatios(srcWidth, srcHeight)
    val baseWDp = with(density) { (boxPx * ratioW).toDp() }
    val baseHDp = with(density) { (boxPx * ratioH).toDp() }
    val safeScale = if (crop.scale.isFinite()) crop.scale.coerceIn(1f, MAX_CROP_ZOOM) else 1f
    val safePanX = if (crop.panX.isFinite()) crop.panX.coerceIn(-1f, 1f) else 0f
    val safePanY = if (crop.panY.isFinite()) crop.panY.coerceIn(-1f, 1f) else 0f

    val shape = RoundedCornerShape(16.dp)
    val isModified = safeScale > 1.01f || abs(safePanX) > 0.01f || abs(safePanY) > 0.01f

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(boxSize)
                .clip(shape)
                .background(scheme.surfaceVariant)
                .border(1.dp, scheme.outline, shape)
                .pointerInput(model) {
                    detectTransformGestures(panZoomLock = false) { _, pan, zoom, _ ->
                        if (!currentEnabled) return@detectTransformGestures
                        if (!zoom.isFinite() || !pan.x.isFinite() || !pan.y.isFinite()) {
                            return@detectTransformGestures
                        }
                        val liveBoxPx = currentBoxPx
                        val liveW = currentSrcWidth
                        val liveH = currentSrcHeight
                        val liveCrop = currentCrop
                        val liveScale = if (liveCrop.scale.isFinite()) {
                            liveCrop.scale.coerceIn(1f, MAX_CROP_ZOOM)
                        } else {
                            1f
                        }
                        val (oldMaxTx, oldMaxTy) = maxTranslations(liveBoxPx, liveW, liveH, liveScale)
                        val oldTx = -(if (liveCrop.panX.isFinite()) liveCrop.panX.coerceIn(-1f, 1f) else 0f) * oldMaxTx
                        val oldTy = -(if (liveCrop.panY.isFinite()) liveCrop.panY.coerceIn(-1f, 1f) else 0f) * oldMaxTy

                        val nextScale = (liveScale * zoom).coerceIn(1f, MAX_CROP_ZOOM)
                        val (nextMaxTx, nextMaxTy) = maxTranslations(liveBoxPx, liveW, liveH, nextScale)
                        val nextTx = (oldTx + pan.x).coerceIn(-nextMaxTx, nextMaxTx)
                        val nextTy = (oldTy + pan.y).coerceIn(-nextMaxTy, nextMaxTy)
                        val nextPanX = if (nextMaxTx > 0f) (-nextTx / nextMaxTx).coerceIn(-1f, 1f) else 0f
                        val nextPanY = if (nextMaxTy > 0f) (-nextTy / nextMaxTy).coerceIn(-1f, 1f) else 0f
                        currentOnCropChange(SquareCropSpec(scale = nextScale, panX = nextPanX, panY = nextPanY))
                    }
                },
        ) {
            AsyncImage(
                model = previewRequest,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                onSuccess = { state ->
                    val intrinsic = state.painter.intrinsicSize
                    if (intrinsic.width.isFinite() && intrinsic.height.isFinite() &&
                        intrinsic.width > 0f && intrinsic.height > 0f &&
                        (intrinsic.width != srcWidth || intrinsic.height != srcHeight)
                    ) {
                        srcWidth = intrinsic.width
                        srcHeight = intrinsic.height
                    }
                },
                modifier = Modifier
                    .requiredSize(baseWDp, baseHDp)
                    .graphicsLayer {
                        val (maxTx, maxTy) = maxTranslations(boxPx, srcWidth, srcHeight, safeScale)
                        scaleX = safeScale
                        scaleY = safeScale
                        translationX = -safePanX * maxTx
                        translationY = -safePanY * maxTy
                    },
            )
            androidx.compose.animation.AnimatedVisibility(
                visible = isModified,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 1.dp.toPx()
                    val lineColor = Color.White.copy(alpha = 0.42f)
                    val thirdW = size.width / 3f
                    val thirdH = size.height / 3f
                    drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), stroke)
                    drawLine(lineColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), stroke)
                    drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), stroke)
                    drawLine(lineColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), stroke)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.artwork_crop_hint),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            if (isModified) {
                TextButton(
                    onClick = { currentOnCropChange(SquareCropSpec()) },
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface),
                ) {
                    Icon(
                        Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.artwork_reset_crop),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

private const val PREVIEW_DECODE_MAX_PX = 1200
private const val MAX_PREVIEW_ASPECT = 8f
