package com.morfpix.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.morfpix.app.AppPreferences
import com.morfpix.app.FileUtils
import com.morfpix.app.MorfpixUiState
import com.morfpix.app.MorfpixViewModel
import com.morfpix.app.R
import com.morfpix.app.ThemeMode
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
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
    val prefs = state.appPrefs

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            HorizontalDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 14.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Appearance
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_appearance),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.settings_theme_label),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { vm.updateAppPrefs { copy(themeMode = mode) } },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_dynamic_color_title),
                            subtitle = stringResource(R.string.settings_dynamic_color_sub),
                            checked = prefs.dynamicColor,
                            onCheckedChange = { vm.updateAppPrefs { copy(dynamicColor = it) } },
                        )
                    }
                }

                HorizontalDivider()

                // Workflow & ergonomics
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_workflow),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_haptics_title),
                        subtitle = stringResource(R.string.settings_haptics_sub),
                        checked = prefs.hapticsEnabled,
                        onCheckedChange = { vm.updateAppPrefs { copy(hapticsEnabled = it) } },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_auto_convert_title),
                        subtitle = stringResource(R.string.settings_auto_convert_sub),
                        checked = prefs.autoConvertOnImport,
                        onCheckedChange = { vm.updateAppPrefs { copy(autoConvertOnImport = it) } },
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_pro_default_title),
                        subtitle = stringResource(R.string.settings_pro_default_sub),
                        checked = prefs.showProByDefault,
                        onCheckedChange = { vm.updateAppPrefs { copy(showProByDefault = it) } },
                    )
                }

                HorizontalDivider()

                // Output & naming
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_output),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.settings_save_dest_title),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                text = if (prefs.defaultSaveTreeUri != null) {
                                    stringResource(R.string.settings_save_dest_custom)
                                } else {
                                    stringResource(R.string.settings_save_dest_gallery)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onPickSaveFolder,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text(stringResource(R.string.action_choose_folder))
                        }
                    }
                    if (prefs.defaultSaveTreeUri != null) {
                        TextButton(
                            onClick = { vm.setDefaultSaveFolder(null) },
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) {
                            Text(stringResource(R.string.action_use_gallery))
                        }
                    }

                    val templateState = rememberTextFieldState(initialText = prefs.filenameTemplate)
                    val latestTemplate by rememberUpdatedState(prefs.filenameTemplate)
                    LaunchedEffect(templateState) {
                        snapshotFlow { templateState.text.toString() }
                            .distinctUntilChanged()
                            .collect { text ->
                                val next = text.ifBlank { AppPreferences.DEFAULT_FILENAME_TEMPLATE }
                                if (next != latestTemplate) {
                                    vm.updateAppPrefs { copy(filenameTemplate = next) }
                                }
                            }
                    }
                    OutlinedTextField(
                        state = templateState,
                        label = { Text(stringResource(R.string.settings_filename_template_label)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = InputTransformation.maxLengthTrim(48),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val example = FileUtils.buildOutputFileNameWithTemplate(
                        inputName = "photo.jpg",
                        inputFormat = "jpeg",
                        outputFormat = state.options.format,
                        template = prefs.filenameTemplate,
                        width = state.options.width ?: 1920,
                        height = state.options.height ?: 1080,
                        quality = state.options.quality,
                    )
                    Text(
                        text = stringResource(R.string.settings_filename_template_helper, example),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider()

                // Performance
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_performance),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.settings_threads_label),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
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
                                onCheckedChange = { if (it) vm.updateThreads(count) },
                                shapes = shapes,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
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

                HorizontalDivider()

                // Cache & engine
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_storage),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.settings_cache_usage,
                                FileUtils.formatBytes(state.cacheUsageBytes),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(
                            onClick = vm::clearCache,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.action_clear_cache))
                        }
                    }
                    Text(
                        text = stringResource(R.string.settings_engine_version, state.engineVersion),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_done))
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
