package com.morfpix.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.morfpix.app.ConversionOutput
import com.morfpix.app.FileUtils
import com.morfpix.app.R
import com.morfpix.app.SelectedInput
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun PreviewStage(
    input: SelectedInput,
    output: ConversionOutput?,
    viewMode: Int,
    onViewModeChanged: (Int) -> Unit,
    hapticsEnabled: Boolean,
    maxImageHeight: Dp = 320.dp,
    modifier: Modifier = Modifier,
) {
    val canCompare = input.preview != null && output?.preview != null
    val effectiveViewMode = when {
        canCompare -> viewMode.coerceIn(0, 2)
        output?.preview != null -> 1
        else -> 0
    }
    var peekingOriginal by remember { mutableStateOf(false) }
    var zoom by remember(input.file.absolutePath, effectiveViewMode) { mutableFloatStateOf(1f) }
    var panOffset by remember(input.file.absolutePath, effectiveViewMode) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(effectiveViewMode, output?.file?.absolutePath) {
        peekingOriginal = false
    }

    // Wrap preview container snugly to the real image aspect ratio (avoids tall empty checkerboard bands).
    val previewAspect = remember(input.width, input.height, input.preview) {
        val w = input.width ?: input.preview?.width ?: 4
        val h = input.height ?: input.preview?.height ?: 3
        if (w > 0 && h > 0) (w.toFloat() / h.toFloat()).coerceIn(0.75f, 2.8f) else 4f / 3f
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(previewAspect)
                        .heightIn(min = 120.dp, max = maxImageHeight)
                        .clip(RoundedCornerShape(16.dp))
                        .fastCheckerboardBackground(),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        input.preview == null && output?.preview == null -> {
                            Text(
                                text = stringResource(R.string.preview_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(24.dp),
                            )
                        }
                        canCompare && effectiveViewMode == 2 -> {
                            SplitCompareSurface(
                                original = input.preview,
                                converted = output.preview,
                                name = input.name,
                                hapticsEnabled = hapticsEnabled,
                            )
                        }
                        effectiveViewMode == 1 && output?.preview != null -> {
                            val activeBitmap = if (peekingOriginal && input.preview != null) {
                                input.preview
                            } else {
                                output.preview
                            }
                            val desc = if (peekingOriginal && input.preview != null) {
                                stringResource(R.string.cd_original_preview, input.name)
                            } else {
                                stringResource(R.string.cd_converted_preview, output.outputName)
                            }
                            ZoomableImageSurface(
                                bitmap = activeBitmap,
                                contentDescription = desc,
                                zoom = zoom,
                                panOffset = panOffset,
                                onZoomPanChange = { nextZoom, nextPan ->
                                    zoom = nextZoom
                                    panOffset = nextPan
                                },
                                allowHoldToPeek = canCompare,
                                onPeekChange = { peekingOriginal = it },
                            )

                            if (peekingOriginal) {
                                PreviewCornerPill(
                                    text = stringResource(R.string.preview_original),
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(8.dp),
                                )
                            }
                        }
                        input.preview != null -> {
                            ZoomableImageSurface(
                                bitmap = input.preview,
                                contentDescription = stringResource(R.string.cd_original_preview, input.name),
                                zoom = zoom,
                                panOffset = panOffset,
                                onZoomPanChange = { nextZoom, nextPan ->
                                    zoom = nextZoom
                                    panOffset = nextPan
                                },
                                allowHoldToPeek = false,
                                onPeekChange = {},
                            )

                            if (output != null && output.preview == null) {
                                PreviewCornerPill(
                                    text = stringResource(R.string.preview_showing_original),
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(8.dp),
                                )
                            }
                        }
                    }

                    if (effectiveViewMode != 2 && zoom > 1.05f) {
                        val zoomLabel = String.format(
                            Locale.US,
                            "%.1f× · %s",
                            zoom,
                            stringResource(R.string.action_reset_zoom),
                        )
                        Surface(
                            onClick = {
                                zoom = 1f
                                panOffset = Offset.Zero
                            },
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .semantics { contentDescription = zoomLabel },
                        ) {
                            Text(
                                text = zoomLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Redundant %-delta corner pill removed so image pixels stay unobstructed;
                    // exact savings already show in the ResultStatusStrip directly beneath.
                }

                if (canCompare) {
                    val labels = listOf(
                        stringResource(R.string.preview_original),
                        stringResource(R.string.preview_converted),
                        stringResource(R.string.preview_split),
                    )
                    val haptics = LocalHapticFeedback.current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    ) {
                        labels.forEachIndexed { index, label ->
                            val shapes = when (index) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = effectiveViewMode == index,
                                onCheckedChange = {
                                    if (it) {
                                        if (hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onViewModeChanged(index)
                                    }
                                },
                                shapes = shapes,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .semantics { role = Role.RadioButton },
                            ) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                // Compact metadata row (plus unobtrusive gesture hint — never covers image pixels!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = input.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val dimLabel = if (input.width != null && input.height != null) {
                            "${input.width}×${input.height} • "
                        } else {
                            ""
                        }
                        val anim = if (input.animated) stringResource(R.string.metadata_animated_suffix) else ""
                        Text(
                            text = "${input.format.uppercase(Locale.US)} • $dimLabel${FileUtils.formatBytes(input.sizeBytes)}$anim",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (output != null && !output.isStale) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = "→ ${FileUtils.formatBytes(output.meta.outputSizeBytes)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 2.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = stringResource(R.string.privacy_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    if (effectiveViewMode != 2 && input.preview != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = if (effectiveViewMode == 1 && canCompare) {
                                    stringResource(R.string.preview_hold_hint)
                                } else {
                                    stringResource(R.string.preview_zoom_hint)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    if (input.animated) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.animated_warning_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }

        if (output != null) {
            ResultStatusStrip(output = output)
        }
    }
}

@Composable
private fun ZoomableImageSurface(
    bitmap: Bitmap,
    contentDescription: String,
    zoom: Float,
    panOffset: Offset,
    onZoomPanChange: (Float, Offset) -> Unit,
    allowHoldToPeek: Boolean,
    onPeekChange: (Boolean) -> Unit,
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val latestZoom by rememberUpdatedState(zoom)
    val latestPan by rememberUpdatedState(panOffset)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(allowHoldToPeek) {
                detectTapGestures(
                    onDoubleTap = {
                        if (latestZoom > 1.2f) {
                            onZoomPanChange(1f, Offset.Zero)
                        } else {
                            onZoomPanChange(2.5f, Offset.Zero)
                        }
                    },
                    onPress = {
                        if (allowHoldToPeek) {
                            onPeekChange(true)
                            try {
                                tryAwaitRelease()
                            } finally {
                                onPeekChange(false)
                            }
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var localZoom = latestZoom
                    var localPan = latestPan
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2 || localZoom > 1.01f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f || (localZoom > 1.01f && panChange != Offset.Zero)) {
                                localZoom = (localZoom * zoomChange).coerceIn(1f, 4f)
                                if (localZoom <= 1.01f) {
                                    localZoom = 1f
                                    localPan = Offset.Zero
                                } else {
                                    val maxX = (size.width * (localZoom - 1f)) / 2f
                                    val maxY = (size.height * (localZoom - 1f)) / 2f
                                    localPan = Offset(
                                        x = (localPan.x + panChange.x).coerceIn(-maxX, maxX),
                                        y = (localPan.y + panChange.y).coerceIn(-maxY, maxY),
                                    )
                                }
                                onZoomPanChange(localZoom, localPan)
                                event.changes.forEach {
                                    if (it.positionChanged()) it.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = imageBitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = panOffset.x
                    translationY = panOffset.y
                },
        )
    }
}

@Composable
private fun SplitCompareSurface(
    original: Bitmap,
    converted: Bitmap,
    name: String,
    hapticsEnabled: Boolean,
) {
    var fraction by remember(original, converted) { mutableFloatStateOf(0.5f) }
    val showOrigPill by remember { derivedStateOf { fraction > 0.24f } }
    val showConvPill by remember { derivedStateOf { fraction < 0.76f } }
    val origImage = remember(original) { original.asImageBitmap() }
    val convImage = remember(converted) { converted.asImageBitmap() }
    val origDesc = stringResource(R.string.cd_original_preview, name)
    val convDesc = stringResource(R.string.cd_converted_preview, name)
    val compareDesc = stringResource(R.string.cd_split_compare)
    val stateDescTemplate = stringResource(R.string.cd_split_state)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val dividerHalfPx = with(density) { 1.5.dp.roundToPx() }
    val handleHalfPx = with(density) { 18.dp.roundToPx() }
    val latestFraction by rememberUpdatedState(fraction)

    fun updateFraction(raw: Float) {
        val prev = latestFraction
        val next = raw.coerceIn(0.06f, 0.94f)
        val snapped = if (abs(next - 0.5f) < 0.018f) 0.5f else next
        if (hapticsEnabled && prev != 0.5f && snapped == 0.5f) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        fraction = snapped
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .semantics(mergeDescendants = true) {
                contentDescription = compareDesc
                stateDescription = String.format(Locale.US, stateDescTemplate, (fraction * 100f).roundToInt())
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0.06f..0.94f)
                setProgress { target ->
                    updateFraction(target)
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    updateFraction(offset.x / w)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    updateFraction(change.position.x / w)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val widthPx = constraints.maxWidth.toFloat()

        Image(
            bitmap = convImage,
            contentDescription = convDesc,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        // Deferred fraction read inside drawWithContent avoids recomposing Image on drag ticks.
        Image(
            bitmap = origImage,
            contentDescription = origDesc,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    clipRect(right = size.width * fraction) {
                        this@drawWithContent.drawContent()
                    }
                },
        )
        // Crisp high-contrast split divider (subtle dark outline + solid white core)
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((widthPx * fraction).roundToInt() - dividerHalfPx, 0) }
                .width(3.dp)
                .fillMaxHeight()
                .background(Color.Black.copy(alpha = 0.25f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .fillMaxHeight()
                    .background(Color.White),
            )
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((widthPx * fraction).roundToInt() - handleHalfPx, 0) }
                .size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_drag_handle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (showOrigPill) {
            PreviewCornerPill(
                text = stringResource(R.string.preview_original),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            )
        }
        if (showConvPill) {
            PreviewCornerPill(
                text = stringResource(R.string.preview_converted),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
private fun PreviewCornerPill(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = Color.Black.copy(alpha = 0.68f),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ResultStatusStrip(output: ConversionOutput) {
    val meta = output.meta
    val saved = meta.savedBytes >= 0
    val bg = when {
        output.isStale -> MaterialTheme.colorScheme.surfaceContainerHigh
        saved -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val fg = when {
        output.isStale -> MaterialTheme.colorScheme.onSurfaceVariant
        saved -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onTertiaryContainer
    }
    val pctText = String.format(Locale.US, "%.1f", abs(meta.savedPercent))

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = when {
                    output.isStale -> stringResource(R.string.result_stale)
                    saved -> stringResource(R.string.result_saved_pct, pctText, meta.durationMs)
                    else -> stringResource(R.string.result_larger_pct, pctText, meta.durationMs)
                },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = fg,
            )
            Text(
                text = if (!saved && !output.isStale) {
                    stringResource(R.string.result_larger_tip)
                } else {
                    "${meta.outputFormat.uppercase(Locale.US)} • ${meta.width}×${meta.height} px • " +
                        "${FileUtils.formatBytes(meta.inputSizeBytes)} → ${FileUtils.formatBytes(meta.outputSizeBytes)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = fg,
            )
        }
    }
}

/**
 * Single-draw-call BitmapShader checkerboard replacing ~900 per-frame `drawRect` calls.
 */
@Composable
private fun Modifier.fastCheckerboardBackground(): Modifier {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val density = LocalDensity.current
    val tilePx = with(density) { 10.dp.roundToPx().coerceAtLeast(8) }
    val brush = remember(isDark, tilePx) {
        val light = if (isDark) Color(0xFF1A232E).toArgb() else Color(0xFFFFFFFF).toArgb()
        val dark = if (isDark) Color(0xFF2B3849).toArgb() else Color(0xFFE4EAF1).toArgb()
        val size = tilePx * 2
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val yOdd = y >= tilePx
            val rowOffset = y * size
            for (x in 0 until size) {
                val xOdd = x >= tilePx
                pixels[rowOffset + x] = if (xOdd == yOdd) light else dark
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        ShaderBrush(BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    }
    return this.drawBehind {
        drawRect(brush = brush)
    }
}
