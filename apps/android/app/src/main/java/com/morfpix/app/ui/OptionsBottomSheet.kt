package com.morfpix.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.morfpix.app.AvifAlphaModeOption
import com.morfpix.app.AvifBitDepthOption
import com.morfpix.app.AvifColorModelOption
import com.morfpix.app.AvifSpeedPreset
import com.morfpix.app.BmpBppOption
import com.morfpix.app.GifRepeatMode
import com.morfpix.app.JpegSubsamplingOption
import com.morfpix.app.MorfpixUiState
import com.morfpix.app.MorfpixViewModel
import com.morfpix.app.OutputFormat
import com.morfpix.app.R
import com.morfpix.app.ResizeFilterOption
import com.morfpix.app.SelectedInput
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

private val DigitsOnlyTransformation = InputTransformation {
    val kept = buildString {
        for (i in 0 until length) {
            val ch = charAt(i)
            if (ch.isDigit()) append(ch)
        }
    }
    if (kept != asCharSequence().toString()) {
        replace(0, length, kept)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OptionsBottomSheet(
    state: MorfpixUiState,
    input: SelectedInput?,
    vm: MorfpixViewModel,
    onConvert: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        SheetValue.Hidden,
        setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val options = state.options
    var proExpanded by remember(state.appPrefs.showProByDefault) {
        mutableStateOf(state.appPrefs.showProByDefault || options.hasProOverrides)
    }
    var showSavePresetDialog by remember { mutableStateOf(false) }

    val sheetColor = MaterialTheme.colorScheme.surfaceContainerLow
    val cardColor = groupedCardContainerColor()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetColor,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            // Header with Save preset action + close icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { showSavePresetDialog = true },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_save_preset))
                    }
                    FilledTonalIconButton(
                        onClick = onDismiss,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_done),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Scrollable Material 3 curved-rect grouped cards
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // All formats
                GroupedSection(title = stringResource(R.string.section_all_formats)) {
                    Surface(
                        shape = groupedItemShape(0, 1),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                        ) {
                            OutputFormat.entries.forEach { fmt ->
                                FilterChip(
                                    selected = options.format == fmt,
                                    onClick = { vm.selectFormat(fmt) },
                                    label = {
                                        Text(
                                            text = when (fmt) {
                                                OutputFormat.AVIF -> "AVIF (CPU)"
                                                OutputFormat.JXL -> "JXL"
                                                else -> fmt.label
                                            },
                                            maxLines = 1,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                // Resize
                GroupedSection(title = stringResource(R.string.section_resize)) {
                    Surface(
                        shape = groupedItemShape(0, 1),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (input?.animated == true) {
                                Text(
                                    text = stringResource(R.string.resize_animated_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                val widthState = rememberTextFieldState(initialText = state.widthText)
                                val heightState = rememberTextFieldState(initialText = state.heightText)
                                val latestWidthText by rememberUpdatedState(state.widthText)
                                val latestHeightText by rememberUpdatedState(state.heightText)

                                LaunchedEffect(state.widthText) {
                                    if (widthState.text.toString() != state.widthText) {
                                        widthState.edit { replace(0, length, state.widthText) }
                                    }
                                }
                                LaunchedEffect(state.heightText) {
                                    if (heightState.text.toString() != state.heightText) {
                                        heightState.edit { replace(0, length, state.heightText) }
                                    }
                                }
                                LaunchedEffect(widthState) {
                                    snapshotFlow { widthState.text.toString() }
                                        .distinctUntilChanged()
                                        .collect { text ->
                                            if (text != latestWidthText) vm.updateResizeWidth(text)
                                        }
                                }
                                LaunchedEffect(heightState) {
                                    snapshotFlow { heightState.text.toString() }
                                        .distinctUntilChanged()
                                        .collect { text ->
                                            if (text != latestHeightText) vm.updateResizeHeight(text)
                                        }
                                }

                                val halfW = input?.width?.let { ((it * 50) / 100).coerceAtLeast(1).toString() }
                                val halfH = input?.height?.let { ((it * 50) / 100).coerceAtLeast(1).toString() }
                                val isHalfSelected = halfW != null && halfH != null &&
                                    state.widthText == halfW && state.heightText == halfH

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(0.dp),
                                ) {
                                    FilterChip(
                                        selected = state.widthText.isBlank() && state.heightText.isBlank(),
                                        onClick = { vm.applyResizePreset(null) },
                                        label = { Text(stringResource(R.string.resize_original)) },
                                    )
                                    if (halfW != null && halfH != null) {
                                        FilterChip(
                                            selected = isHalfSelected,
                                            onClick = { vm.applyResizePreset(null, percent = 50) },
                                            label = { Text(stringResource(R.string.resize_half)) },
                                        )
                                    }
                                    listOf(1920, 1080, 512).forEach { edge ->
                                        FilterChip(
                                            selected = state.widthText == edge.toString() && state.heightText == edge.toString(),
                                            onClick = { vm.applyResizePreset(edge) },
                                            label = { Text(stringResource(R.string.resize_px, edge)) },
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedTextField(
                                        state = widthState,
                                        label = { Text(stringResource(R.string.resize_width_label)) },
                                        lineLimits = TextFieldLineLimits.SingleLine,
                                        inputTransformation = DigitsOnlyTransformation.then(InputTransformation.maxLengthTrim(6)),
                                        isError = state.resizeError != null && state.widthText.isNotBlank(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        state = heightState,
                                        label = { Text(stringResource(R.string.resize_height_label)) },
                                        lineLimits = TextFieldLineLimits.SingleLine,
                                        inputTransformation = DigitsOnlyTransformation.then(InputTransformation.maxLengthTrim(6)),
                                        isError = state.resizeError != null && state.heightText.isNotBlank(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                val helper = when {
                                    state.resizeError != null -> state.resizeError
                                    state.predictedDims != null && (options.width != null || options.height != null) ->
                                        stringResource(
                                            R.string.resize_output_preview,
                                            state.predictedDims.first,
                                            state.predictedDims.second,
                                            stringResource(R.string.resize_helper),
                                        )
                                    else -> stringResource(R.string.resize_helper)
                                }
                                Text(
                                    text = helper,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (state.resizeError != null) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )

                                if (state.isUpscaling && input?.width != null && input.height != null && state.predictedDims != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.resize_upscale_warning,
                                            input.width,
                                            input.height,
                                            state.predictedDims.first,
                                            state.predictedDims.second,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                            }
                        }
                    }
                }

                // SVG scale
                if (input?.format == "svg") {
                    val overridden = options.width != null || options.height != null
                    GroupedSection(title = stringResource(R.string.svg_scale_label)) {
                        Surface(
                            shape = groupedItemShape(0, 1),
                            color = cardColor,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(1f, 2f, 3f, 4f).forEach { factor ->
                                        FilterChip(
                                            selected = options.svgScale == factor,
                                            enabled = !overridden,
                                            onClick = { vm.updateSvgScale(factor) },
                                            label = { Text("${factor.toInt()}×") },
                                        )
                                    }
                                }
                                if (overridden) {
                                    Text(
                                        text = stringResource(R.string.svg_scale_overridden),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // Codec options card
                GroupedSection(title = stringResource(R.string.section_advanced)) {
                    Surface(
                        shape = groupedItemShape(0, 2),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AnimatedContent(targetState = options.format, label = "codecOptions") { fmt ->
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    when (fmt) {
                                        OutputFormat.AVIF -> {
                                            Text(
                                                stringResource(R.string.avif_speed_label),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                AvifSpeedPreset.entries.forEach { preset ->
                                                    FilterChip(
                                                        selected = options.avifSpeed == preset.speed,
                                                        onClick = { vm.updateAvifSpeed(preset.speed) },
                                                        label = { Text("${preset.label} (${preset.speed})") },
                                                    )
                                                }
                                            }
                                            Text(
                                                stringResource(R.string.avif_bit_depth_label),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                AvifBitDepthOption.entries.forEach { depth ->
                                                    FilterChip(
                                                        selected = options.avifBitDepth == depth,
                                                        onClick = { vm.updateAvifBitDepth(depth) },
                                                        label = { Text(depth.label) },
                                                    )
                                                }
                                            }
                                            Text(
                                                text = stringResource(R.string.error_avif_slow_hint),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        OutputFormat.WEBP -> {
                                            SheetToggleRow(
                                                title = stringResource(R.string.webp_lossless_title),
                                                subtitle = stringResource(R.string.webp_lossless_sub),
                                                checked = options.webpLossless,
                                                onCheckedChange = vm::updateWebpLossless,
                                            )
                                        }
                                        OutputFormat.JPEG -> {
                                            SheetToggleRow(
                                                title = stringResource(R.string.jpeg_progressive_title),
                                                subtitle = stringResource(R.string.jpeg_progressive_sub),
                                                checked = options.jpegProgressive,
                                                onCheckedChange = vm::updateJpegProgressive,
                                            )
                                            Text(
                                                stringResource(R.string.jpeg_subsampling_label),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                JpegSubsamplingOption.entries.forEach { sub ->
                                                    FilterChip(
                                                        selected = options.jpegSubsampling == sub,
                                                        onClick = { vm.updateJpegSubsampling(sub) },
                                                        label = { Text(sub.label) },
                                                    )
                                                }
                                            }
                                        }
                                        OutputFormat.PNG -> {
                                            SheetToggleRow(
                                                title = stringResource(R.string.png_optimize_title),
                                                subtitle = stringResource(R.string.png_optimize_sub),
                                                checked = options.optimizePng,
                                                onCheckedChange = vm::updateOptimizePng,
                                            )
                                            if (options.optimizePng) {
                                                IntSliderRow(
                                                    label = stringResource(R.string.png_level_label),
                                                    valueText = "${options.pngLevel}",
                                                    value = options.pngLevel,
                                                    range = 0..6,
                                                    steps = 5,
                                                    onValueChange = vm::updatePngLevel,
                                                )
                                            }
                                        }
                                        OutputFormat.JXL -> {
                                            IntSliderRow(
                                                label = stringResource(R.string.jxl_effort_label),
                                                valueText = stringResource(R.string.jxl_effort_value, options.jxlEffort),
                                                value = options.jxlEffort,
                                                range = 1..9,
                                                steps = 7,
                                                onValueChange = vm::updateJxlEffort,
                                            )
                                        }
                                        OutputFormat.GIF -> {
                                            IntSliderRow(
                                                label = stringResource(R.string.gif_speed_label),
                                                valueText = stringResource(R.string.gif_speed_value, options.gifSpeed),
                                                value = options.gifSpeed,
                                                range = 1..30,
                                                steps = 0,
                                                onValueChange = vm::updateGifSpeed,
                                            )
                                            Text(
                                                stringResource(R.string.gif_repeat_label),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                GifRepeatMode.entries.forEach { mode ->
                                                    FilterChip(
                                                        selected = options.gifRepeatMode == mode,
                                                        onClick = { vm.updateGifRepeatMode(mode) },
                                                        label = { Text(mode.label) },
                                                    )
                                                }
                                            }
                                            if (options.gifRepeatMode == GifRepeatMode.FINITE) {
                                                IntSliderRow(
                                                    label = stringResource(R.string.gif_repeat_count_label),
                                                    valueText = "${options.gifRepeatCount}",
                                                    value = options.gifRepeatCount.coerceIn(1, 20),
                                                    range = 1..20,
                                                    steps = 18,
                                                    onValueChange = vm::updateGifRepeatCount,
                                                )
                                            }
                                        }
                                        OutputFormat.BMP -> {
                                            Text(
                                                stringResource(R.string.bmp_bpp_label),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                BmpBppOption.entries.forEach { bpp ->
                                                    FilterChip(
                                                        selected = options.bmpBpp == bpp,
                                                        onClick = { vm.updateBmpBpp(bpp) },
                                                        label = { Text(bpp.label) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Expandable Pro codec card (joined seamlessly in the same grouped card!)
                    Surface(
                        shape = groupedItemShape(1, 2),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                onClick = { proExpanded = !proExpanded },
                                color = cardColor,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    GroupedIconBadge(iconRes = R.drawable.ic_tune)
                                    Text(
                                        text = stringResource(R.string.section_pro_options),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        painter = painterResource(R.drawable.ic_expand),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .graphicsLayer { rotationZ = if (proExpanded) 180f else 0f },
                                    )
                                }
                            }

                            AnimatedVisibility(visible = proExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .padding(bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = stringResource(R.string.resize_filter_label),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ResizeFilterOption.entries.forEach { filter ->
                                                FilterChip(
                                                    selected = options.resizeFilter == filter,
                                                    onClick = { vm.updateResizeFilter(filter) },
                                                    label = { Text(filter.label) },
                                                )
                                            }
                                        }
                                    }

                                    when (options.format) {
                                        OutputFormat.WEBP -> {
                                            IntSliderRow(
                                                label = stringResource(R.string.webp_method_label),
                                                valueText = stringResource(R.string.webp_method_value, options.webpMethod),
                                                value = options.webpMethod,
                                                range = 0..6,
                                                steps = 5,
                                                onValueChange = vm::updateWebpMethod,
                                            )
                                            SheetToggleRow(
                                                title = stringResource(R.string.webp_exact_title),
                                                subtitle = stringResource(R.string.webp_exact_sub),
                                                checked = options.webpLossless || options.webpExact,
                                                enabled = !options.webpLossless,
                                                onCheckedChange = vm::updateWebpExact,
                                            )
                                        }
                                        OutputFormat.AVIF -> {
                                            IntSliderRow(
                                                label = stringResource(R.string.avif_speed_label),
                                                valueText = stringResource(R.string.avif_speed_value, options.avifSpeed),
                                                value = options.avifSpeed,
                                                range = 1..10,
                                                steps = 8,
                                                onValueChange = vm::updateAvifSpeed,
                                            )
                                            Text(
                                                stringResource(R.string.avif_color_model_label),
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                AvifColorModelOption.entries.forEach { model ->
                                                    FilterChip(
                                                        selected = options.avifColorModel == model,
                                                        onClick = { vm.updateAvifColorModel(model) },
                                                        label = { Text(model.label) },
                                                    )
                                                }
                                            }
                                            Text(
                                                stringResource(R.string.avif_alpha_mode_label),
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                AvifAlphaModeOption.entries.forEach { mode ->
                                                    FilterChip(
                                                        selected = options.avifAlphaMode == mode,
                                                        onClick = { vm.updateAvifAlphaMode(mode) },
                                                        label = { Text(mode.label) },
                                                    )
                                                }
                                            }
                                            SheetToggleRow(
                                                title = stringResource(R.string.avif_alpha_quality_title),
                                                subtitle = stringResource(R.string.avif_alpha_quality_sub),
                                                checked = options.avifAlphaQuality != null,
                                                onCheckedChange = { enabled ->
                                                    vm.updateAvifAlphaQuality(if (enabled) options.quality else null)
                                                },
                                            )
                                            options.avifAlphaQuality?.let { aq ->
                                                IntSliderRow(
                                                    label = stringResource(R.string.avif_alpha_quality_title),
                                                    valueText = "$aq",
                                                    value = aq,
                                                    range = 1..100,
                                                    steps = 0,
                                                    onValueChange = vm::updateAvifAlphaQuality,
                                                )
                                            }
                                        }
                                        OutputFormat.JPEG -> {
                                            IntSliderRow(
                                                label = stringResource(R.string.jpeg_smoothing_label),
                                                valueText = stringResource(R.string.jpeg_smoothing_value, options.jpegSmoothing),
                                                value = options.jpegSmoothing,
                                                range = 0..100,
                                                steps = 0,
                                                onValueChange = vm::updateJpegSmoothing,
                                            )
                                        }
                                        OutputFormat.PNG -> {
                                            SheetToggleRow(
                                                title = stringResource(R.string.png_interlace_title),
                                                subtitle = stringResource(R.string.png_interlace_sub),
                                                checked = options.pngInterlace,
                                                onCheckedChange = vm::updatePngInterlace,
                                            )
                                        }
                                        else -> {
                                            Text(
                                                text = stringResource(R.string.no_extra_codec_options, options.format.label),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Metadata (EXIF Remove / Preserve)
                GroupedSection(title = stringResource(R.string.section_metadata)) {
                    GroupedSwitchCard(
                        shape = groupedItemShape(0, 1),
                        containerColor = cardColor,
                        iconRes = R.drawable.ic_info,
                        title = stringResource(R.string.exif_preserve_title),
                        subtitle = stringResource(R.string.exif_preserve_sub),
                        checked = options.preserveExif,
                        onCheckedChange = vm::updatePreserveExif,
                    )
                }

                Text(
                    text = stringResource(
                        if (options.preserveExif) R.string.exif_preserve_note else R.string.exif_strip_note,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }

            // Sticky thumb-zone action bar (elevated surface matching the dock)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = vm::resetOptionsToDefaults,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_reset_defaults))
                    }
                    FilledTonalButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_done))
                    }
                    Button(
                        onClick = {
                            onDismiss()
                            onConvert()
                        },
                        enabled = !state.isBusy && state.resizeError == null && state.nativeLoaded,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_convert))
                    }
                }
            }
        }
    }

    if (showSavePresetDialog) {
        SavePresetDialog(
            summary = options.shortSummary(),
            onSave = { name ->
                showSavePresetDialog = false
                vm.saveCustomPreset(name)
            },
            onDismiss = { showSavePresetDialog = false },
        )
    }
}

@Composable
private fun SavePresetDialog(
    summary: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val nameState = rememberTextFieldState()
    val currentName = nameState.text.toString().trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_save_preset_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedTextField(
                    state = nameState,
                    label = { Text(stringResource(R.string.action_save_preset_hint)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation.maxLengthTrim(28),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(currentName) },
                enabled = currentName.isNotEmpty(),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IntSliderRow(
    label: String,
    valueText: String,
    value: Int,
    range: IntRange,
    steps: Int,
    onValueChange: (Int) -> Unit,
) {
    val sliderState = rememberSliderState(
        value = value.toFloat(),
        steps = steps,
        trackRange = range.first.toFloat()..range.last.toFloat(),
    )
    LaunchedEffect(value) {
        if (sliderState.value.roundToInt() != value) {
            sliderState.value = value.toFloat()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(valueText, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        Slider(
            state = sliderState,
            onValueChange = { newValue ->
                sliderState.value = newValue
                val next = newValue.roundToInt().coerceIn(range.first, range.last)
                if (next != value) onValueChange(next)
            },
        )
    }
}

@Composable
private fun SheetToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}
