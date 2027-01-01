package com.morfpix.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morfpix.app.CustomPreset
import com.morfpix.app.MorfpixUiState
import com.morfpix.app.OutputFormat
import com.morfpix.app.QuickPreset
import com.morfpix.app.R
import com.morfpix.app.SelectedInput
import com.morfpix.app.qualityHintRes
import kotlin.math.roundToInt

private val TOP_FOUR_FORMATS = listOf(
    OutputFormat.WEBP,
    OutputFormat.JPEG,
    OutputFormat.PNG,
    OutputFormat.AVIF,
)

private val MORE_FORMATS = listOf(
    OutputFormat.JXL,
    OutputFormat.GIF,
    OutputFormat.BMP,
)

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun ControlDeck(
    state: MorfpixUiState,
    input: SelectedInput?,
    onPresetSelected: (QuickPreset) -> Unit,
    onCustomPresetSelected: (CustomPreset) -> Unit,
    onCustomPresetDelete: (String) -> Unit,
    onFormatSelected: (OutputFormat) -> Unit,
    onQualityPreview: (Int) -> Unit,
    onQualityCommit: () -> Unit,
    onQualityStep: (Int) -> Unit,
    onUndo: () -> Unit,
    onOpenSheet: () -> Unit,
    onClearResizeWithUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled = state.appPrefs.hapticsEnabled
    val options = state.options
    val fontScale = LocalDensity.current.fontScale
    var moreFormatsExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. One-tap Quick Presets (single row on phones >= 300dp inner width; 2x2 only when tight)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.section_quick_presets),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.hasUndo) {
                        TextButton(
                            onClick = onUndo,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 32.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_undo),
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = stringResource(R.string.action_undo),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
                val presets = QuickPreset.entries
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val useGrid = maxWidth < 300.dp || fontScale > 1.25f
                    if (useGrid) {
                        Column(
                            modifier = Modifier.selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            presets.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                                ) {
                                    pair.forEachIndexed { idx, preset ->
                                        val shapes = if (idx == 0) {
                                            ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        } else {
                                            ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        }
                                        PresetToggleCell(
                                            preset = preset,
                                            checked = state.activePreset == preset,
                                            shapes = shapes,
                                            onSelect = {
                                                if (hapticsEnabled) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                                onPresetSelected(preset)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                        ) {
                            presets.forEachIndexed { index, preset ->
                                val shapes = when (index) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    presets.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                }
                                PresetToggleCell(
                                    preset = preset,
                                    checked = state.activePreset == preset,
                                    shapes = shapes,
                                    onSelect = {
                                        if (hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onPresetSelected(preset)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // 1b. User-saved Custom Presets (power-user one-tap muscle memory)
            if (state.customPresets.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.section_custom_presets),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.customPresets.forEach { preset ->
                            InputChip(
                                selected = state.activeCustomPresetId == preset.id,
                                onClick = {
                                    if (hapticsEnabled) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onCustomPresetSelected(preset)
                                },
                                label = { Text("${preset.name} · ${preset.options.shortSummary()}") },
                                trailingIcon = {
                                    val deleteCd = stringResource(R.string.action_delete_preset, preset.name)
                                    IconButton(
                                        onClick = { onCustomPresetDelete(preset.id) },
                                        modifier = Modifier.size(24.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_close),
                                            contentDescription = deleteCd,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 2. Fixed Top-4 Formats + Discoverable More slot (all 7 formats in ≤2 taps)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.section_output_format),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (options.format !in TOP_FOUR_FORMATS) {
                        Text(
                            text = stringResource(R.string.using_format, options.format.label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    TOP_FOUR_FORMATS.forEachIndexed { index, format ->
                        val shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        }
                        ToggleButton(
                            checked = options.format == format,
                            onCheckedChange = {
                                if (hapticsEnabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                onFormatSelected(format)
                            },
                            shapes = shapes,
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .semantics { role = Role.RadioButton },
                        ) {
                            Text(
                                text = format.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    val isMoreActive = options.format in MORE_FORMATS
                    Box(modifier = Modifier.weight(1f)) {
                        ToggleButton(
                            checked = isMoreActive,
                            onCheckedChange = { moreFormatsExpanded = true },
                            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp),
                        ) {
                            Text(
                                text = if (isMoreActive) options.format.label else stringResource(R.string.action_more),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        DropdownMenu(
                            expanded = moreFormatsExpanded,
                            onDismissRequest = { moreFormatsExpanded = false },
                        ) {
                            MORE_FORMATS.forEach { fmt ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (fmt.badge != null) "${fmt.label} · ${fmt.badge}" else fmt.label,
                                        )
                                    },
                                    onClick = {
                                        moreFormatsExpanded = false
                                        if (hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onFormatSelected(fmt)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 3. Quality Slider — drags update local state ONLY (zero root recomposition at 120Hz!)
            val qualityActive = options.format.supportsQuality &&
                !(options.format == OutputFormat.WEBP && options.webpLossless)

            if (qualityActive) {
                var dragQuality by remember { mutableIntStateOf(options.quality.coerceIn(1, 100)) }
                val latestOnQualityPreview by rememberUpdatedState(onQualityPreview)
                val latestOnQualityCommit by rememberUpdatedState(onQualityCommit)
                val sliderState = rememberSliderState(
                    value = options.quality.toFloat(),
                    steps = 0,
                    trackRange = 1f..100f,
                )

                LaunchedEffect(options.quality) {
                    val target = options.quality.coerceIn(1, 100)
                    dragQuality = target
                    if (sliderState.value.roundToInt() != target) {
                        sliderState.value = target.toFloat()
                    }
                }

                val desc = stringResource(R.string.cd_quality_slider, dragQuality)

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.section_quality),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(qualityHintRes(dragQuality)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "$dragQuality",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilledTonalIconButton(
                            onClick = {
                                if (hapticsEnabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                onQualityStep(-1)
                            },
                            enabled = dragQuality > 1,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_remove),
                                contentDescription = stringResource(R.string.action_decrease_quality),
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Slider(
                            state = sliderState,
                            onValueChange = { newValue ->
                                sliderState.value = newValue
                                dragQuality = newValue.roundToInt().coerceIn(1, 100)
                            },
                            onValueChangeFinished = {
                                if (hapticsEnabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                latestOnQualityPreview(dragQuality)
                                latestOnQualityCommit()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .semantics {
                                    contentDescription = desc
                                    stateDescription = "$dragQuality"
                                },
                        )

                        FilledTonalIconButton(
                            onClick = {
                                if (hapticsEnabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                onQualityStep(1)
                            },
                            enabled = dragQuality < 100,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = stringResource(R.string.action_increase_quality),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.quality_lossless_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 4. Consistent active-override chips
            val isSvg = input?.format == "svg"
            val hasResize = options.width != null || options.height != null
            val showOverrideChips = hasResize ||
                isSvg ||
                options.format == OutputFormat.AVIF ||
                options.hasProOverrides

            if (showOverrideChips) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (options.format == OutputFormat.AVIF) {
                        val speedLabel = options.avifSpeedPresetOrNull()?.label ?: "Custom"
                        AssistChip(
                            onClick = onOpenSheet,
                            label = { Text(stringResource(R.string.avif_chip, speedLabel, options.avifSpeed)) },
                        )
                    }
                    if (hasResize) {
                        val label = state.predictedDims?.let { (w, h) ->
                            stringResource(R.string.resize_chip, w, h)
                        } ?: stringResource(R.string.resize_chip_generic)
                        InputChip(
                            selected = true,
                            onClick = onOpenSheet,
                            label = { Text(label) },
                            trailingIcon = {
                                IconButton(
                                    onClick = onClearResizeWithUndo,
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = stringResource(R.string.action_clear_resize),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            },
                        )
                    }
                    if (isSvg) {
                        val svgLabel = if (hasResize) {
                            stringResource(R.string.svg_scale_overridden_chip)
                        } else {
                            stringResource(R.string.svg_scale_chip, options.svgScale.toInt().toString())
                        }
                        FilterChip(
                            selected = !hasResize,
                            onClick = onOpenSheet,
                            label = { Text(svgLabel) },
                        )
                    }
                    if (options.hasProOverrides) {
                        AssistChip(
                            onClick = onOpenSheet,
                            label = { Text(stringResource(R.string.pro_active_chip)) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PresetToggleCell(
    preset: QuickPreset,
    checked: Boolean,
    shapes: ToggleButtonShapes,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ToggleButton(
        checked = checked,
        onCheckedChange = { onSelect() },
        shapes = shapes,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        modifier = modifier
            .heightIn(min = 50.dp)
            .semantics { role = Role.RadioButton },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(preset.labelRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(preset.subtitleRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 10.sp,
                lineHeight = 12.sp,
            )
        }
    }
}
