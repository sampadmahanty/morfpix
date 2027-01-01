package com.morfpix.app.ui

import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morfpix.app.AppPreferences
import com.morfpix.app.FileUtils
import com.morfpix.app.MorfpixUiState
import com.morfpix.app.MorfpixViewModel
import com.morfpix.app.R
import com.morfpix.app.ThemeMode
import kotlinx.coroutines.flow.distinctUntilChanged

private val OuterRadius = 24.dp
private val InnerRadius = 4.dp
private val GroupItemGap = 2.dp
private val FilenameTokens = listOf("{name}", "{format}", "{w}", "{h}", "{q}")

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun SettingsBottomSheet(
    state: MorfpixUiState,
    vm: MorfpixViewModel,
    onPickSaveFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        SheetValue.Hidden,
        setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val prefs = state.appPrefs
    val hapticsEnabled = prefs.hapticsEnabled
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val sheetColor = MaterialTheme.colorScheme.surfaceContainerLow
    val cardColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    val appVersionName = remember(context) {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName.orEmpty().ifBlank { "—" }
        }.getOrDefault("—")
    }

    val folderSubtitle = remember(prefs.defaultSaveTreeUri) {
        val raw = prefs.defaultSaveTreeUri ?: return@remember null
        runCatching {
            val segment = Uri.decode(Uri.parse(raw).lastPathSegment.orEmpty())
            segment.substringAfter(':').substringAfterLast('/').takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    val tick: () -> Unit = {
        if (hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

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
            // Clean header with close affordance
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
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

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Appearance
                SettingsSection(title = stringResource(R.string.settings_appearance)) {
                    val hasDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    val count = if (hasDynamicColor) 2 else 1

                    Surface(
                        shape = settingsItemShape(0, count),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                SettingsIconBadge(iconRes = R.drawable.ic_palette)
                                Text(
                                    text = stringResource(R.string.settings_theme_label),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            ) {
                                val modes = ThemeMode.entries
                                modes.forEachIndexed { index, mode ->
                                    val shapes = when (index) {
                                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    }
                                    ToggleButton(
                                        checked = prefs.themeMode == mode,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                tick()
                                                vm.updateAppPrefs { copy(themeMode = mode) }
                                            }
                                        },
                                        shapes = shapes,
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 42.dp),
                                    ) {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (hasDynamicColor) {
                        SettingsSwitchCard(
                            shape = settingsItemShape(1, count),
                            containerColor = cardColor,
                            iconRes = null,
                            title = stringResource(R.string.settings_dynamic_color_title),
                            subtitle = stringResource(R.string.settings_dynamic_color_sub),
                            checked = prefs.dynamicColor,
                            onCheckedChange = { enabled ->
                                tick()
                                vm.updateAppPrefs { copy(dynamicColor = enabled) }
                            },
                        )
                    }
                }

                // Workflow
                SettingsSection(title = stringResource(R.string.settings_workflow)) {
                    SettingsSwitchCard(
                        shape = settingsItemShape(0, 3),
                        containerColor = cardColor,
                        iconRes = R.drawable.ic_vibration,
                        title = stringResource(R.string.settings_haptics_title),
                        subtitle = stringResource(R.string.settings_haptics_sub),
                        checked = prefs.hapticsEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            vm.updateAppPrefs { copy(hapticsEnabled = enabled) }
                        },
                    )
                    SettingsSwitchCard(
                        shape = settingsItemShape(1, 3),
                        containerColor = cardColor,
                        iconRes = R.drawable.ic_bolt,
                        title = stringResource(R.string.settings_auto_convert_title),
                        subtitle = stringResource(R.string.settings_auto_convert_sub),
                        checked = prefs.autoConvertOnImport,
                        onCheckedChange = { enabled ->
                            tick()
                            vm.updateAppPrefs { copy(autoConvertOnImport = enabled) }
                        },
                    )
                    SettingsSwitchCard(
                        shape = settingsItemShape(2, 3),
                        containerColor = cardColor,
                        iconRes = R.drawable.ic_tune,
                        title = stringResource(R.string.settings_pro_default_title),
                        subtitle = stringResource(R.string.settings_pro_default_sub),
                        checked = prefs.showProByDefault,
                        onCheckedChange = { enabled ->
                            tick()
                            vm.updateAppPrefs { copy(showProByDefault = enabled) }
                        },
                    )
                }

                // Output
                SettingsSection(title = stringResource(R.string.settings_output)) {
                    Surface(
                        shape = settingsItemShape(0, 2),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                SettingsIconBadge(iconRes = R.drawable.ic_folder)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_save_dest_title),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = if (prefs.defaultSaveTreeUri != null) {
                                            folderSubtitle ?: stringResource(R.string.settings_save_dest_custom)
                                        } else {
                                            stringResource(R.string.settings_save_dest_gallery)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onPickSaveFolder,
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    modifier = Modifier.heightIn(min = 40.dp),
                                ) {
                                    Text(stringResource(R.string.settings_choose_action))
                                }
                            }
                            if (prefs.defaultSaveTreeUri != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(
                                        onClick = {
                                            tick()
                                            vm.setDefaultSaveFolder(null)
                                        },
                                        modifier = Modifier.heightIn(min = 36.dp),
                                    ) {
                                        Text(stringResource(R.string.action_use_gallery))
                                    }
                                }
                            }
                        }
                    }

                    // Filename template card
                    val templateState = rememberTextFieldState(initialText = prefs.filenameTemplate)
                    val latestTemplate by rememberUpdatedState(prefs.filenameTemplate)
                    LaunchedEffect(templateState) {
                        snapshotFlow { templateState.text.toString() }
                            .distinctUntilChanged()
                            .collect { text ->
                                if (text.isNotBlank() && text != latestTemplate) {
                                    vm.updateAppPrefs { copy(filenameTemplate = text) }
                                }
                            }
                    }

                    Surface(
                        shape = settingsItemShape(1, 2),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                state = templateState,
                                label = { Text(stringResource(R.string.settings_filename_template_label)) },
                                lineLimits = TextFieldLineLimits.SingleLine,
                                inputTransformation = InputTransformation.maxLengthTrim(48),
                                shape = RoundedCornerShape(14.dp),
                                trailingIcon = if (templateState.text.toString() != AppPreferences.DEFAULT_FILENAME_TEMPLATE) {
                                    {
                                        IconButton(
                                            onClick = {
                                                tick()
                                                templateState.edit {
                                                    replace(0, length, AppPreferences.DEFAULT_FILENAME_TEMPLATE)
                                                }
                                                vm.updateAppPrefs {
                                                    copy(filenameTemplate = AppPreferences.DEFAULT_FILENAME_TEMPLATE)
                                                }
                                            },
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_undo),
                                                contentDescription = stringResource(R.string.settings_filename_reset),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(0.dp),
                            ) {
                                FilenameTokens.forEach { token ->
                                    SuggestionChip(
                                        onClick = {
                                            tick()
                                            val current = templateState.text.toString()
                                            val next = if (current.length + token.length <= 48) {
                                                if (current.isEmpty() || current.endsWith("_") || current.endsWith("-")) {
                                                    current + token
                                                } else {
                                                    "${current}_$token"
                                                }
                                            } else {
                                                current
                                            }
                                            if (next != current && next.length <= 48) {
                                                templateState.edit { replace(0, length, next) }
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        label = {
                                            Text(
                                                text = token,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                    )
                                }
                            }

                            val effectiveTemplate = templateState.text.toString()
                                .ifBlank { AppPreferences.DEFAULT_FILENAME_TEMPLATE }
                            val example = FileUtils.buildOutputFileNameWithTemplate(
                                inputName = "photo.jpg",
                                inputFormat = "jpeg",
                                outputFormat = state.options.format,
                                template = effectiveTemplate,
                                width = state.options.width ?: 1920,
                                height = state.options.height ?: 1080,
                                quality = state.options.quality,
                            )
                            Text(
                                text = stringResource(R.string.settings_filename_example, example),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Performance
                SettingsSection(title = stringResource(R.string.settings_performance)) {
                    Surface(
                        shape = settingsItemShape(0, 1),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_threads_label),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = stringResource(R.string.settings_threads_sub),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            ) {
                                val counts = listOf(1, 2, 3, 4)
                                counts.forEachIndexed { index, count ->
                                    val shapes = when (index) {
                                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        counts.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    }
                                    ToggleButton(
                                        checked = state.options.threads == count,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                tick()
                                                vm.updateThreads(count)
                                            }
                                        },
                                        shapes = shapes,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 42.dp),
                                    ) {
                                        Text("$count")
                                    }
                                }
                            }
                            Text(
                                text = stringResource(R.string.settings_threads_helper),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Storage
                SettingsSection(title = stringResource(R.string.settings_storage)) {
                    Surface(
                        shape = settingsItemShape(0, 1),
                        color = cardColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 68.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            SettingsIconBadge(iconRes = R.drawable.ic_delete)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_cache_title),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.settings_cache_sub,
                                        FileUtils.formatBytes(state.cacheUsageBytes),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    tick()
                                    vm.clearCache()
                                },
                                enabled = state.cacheUsageBytes > 0L,
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                modifier = Modifier.heightIn(min = 40.dp),
                            ) {
                                Text(stringResource(R.string.settings_clear_action))
                            }
                        }
                    }
                }

                // About
                SettingsSection(title = stringResource(R.string.settings_about)) {
                    SettingsInfoCard(
                        shape = settingsItemShape(0, 3),
                        containerColor = cardColor,
                        iconRes = R.drawable.ic_info,
                        label = stringResource(R.string.settings_app_version_label),
                        value = appVersionName,
                    )
                    SettingsInfoCard(
                        shape = settingsItemShape(1, 3),
                        containerColor = cardColor,
                        iconRes = null,
                        label = stringResource(R.string.settings_engine_version_label),
                        value = state.engineVersion,
                    )
                    SettingsInfoCard(
                        shape = settingsItemShape(2, 3),
                        containerColor = cardColor,
                        iconRes = null,
                        label = stringResource(R.string.settings_processing_label),
                        value = stringResource(R.string.settings_processing_value),
                    )
                }
            }
        }
    }
}

private fun settingsItemShape(index: Int, count: Int): Shape {
    if (count <= 1) return RoundedCornerShape(OuterRadius)
    return when (index) {
        0 -> RoundedCornerShape(
            topStart = OuterRadius,
            topEnd = OuterRadius,
            bottomStart = InnerRadius,
            bottomEnd = InnerRadius,
        )
        count - 1 -> RoundedCornerShape(
            topStart = InnerRadius,
            topEnd = InnerRadius,
            bottomStart = OuterRadius,
            bottomEnd = OuterRadius,
        )
        else -> RoundedCornerShape(InnerRadius)
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(GroupItemGap)) {
            content()
        }
    }
}

@Composable
private fun SettingsIconBadge(
    @DrawableRes iconRes: Int,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.size(36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SettingsSwitchCard(
    shape: Shape,
    containerColor: Color,
    @DrawableRes iconRes: Int?,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = shape,
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (iconRes != null) {
                SettingsIconBadge(iconRes = iconRes)
            } else {
                Spacer(modifier = Modifier.width(36.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
            )
        }
    }
}

@Composable
private fun SettingsInfoCard(
    shape: Shape,
    containerColor: Color,
    @DrawableRes iconRes: Int?,
    label: String,
    value: String,
) {
    Surface(
        shape = shape,
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (iconRes != null) {
                SettingsIconBadge(iconRes = iconRes)
            } else {
                Spacer(modifier = Modifier.width(36.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
