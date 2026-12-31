package com.morfpix.app.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morfpix.app.MorfpixUiState
import com.morfpix.app.MorfpixViewModel
import com.morfpix.app.R
import com.morfpix.app.UiEvent
import kotlin.coroutines.cancellation.CancellationException

/**
 * Custom CreateDocument contract passing the exact output MIME type at launch time
 * so OEM file managers preserve `.avif`, `.jxl`, and `.webp` extensions.
 */
private class CreateTypedDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent {
        val (fileName, mimeType) = input
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MorfpixApp(vm: MorfpixViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var backProgress by remember { mutableFloatStateOf(0f) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) vm.loadUri(uri)
    }

    val multiPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20),
    ) { uris ->
        if (uris.isNotEmpty()) vm.loadMultipleUris(uris)
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) vm.loadUri(uri)
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = CreateTypedDocument(),
    ) { uri ->
        if (uri != null) vm.saveToUri(uri)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) vm.setDefaultSaveFolder(uri)
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (state.isBatchMode) vm.saveBatchAll() else vm.savePrimary()
        } else {
            vm.reportLegacyStoragePermissionDenied()
        }
    }

    LaunchedEffect(state.isConverting) {
        if (state.isConverting) {
            snackbarHostState.currentSnackbarData?.dismiss()
        }
    }

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is UiEvent.Snackbar -> {
                    val res = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        duration = if (event.undoAction) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        if (event.undoAction) {
                            vm.performUndo()
                        } else if (event.actionUri != null) {
                            val mime = event.actionMimeType ?: "image/*"
                            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(event.actionUri, mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                context.startActivity(viewIntent)
                            } catch (_: ActivityNotFoundException) {
                                snackbarHostState.showSnackbar(
                                    message = context.getString(R.string.no_viewer_found, mime),
                                    duration = SnackbarDuration.Short,
                                )
                            } catch (_: Throwable) {
                                snackbarHostState.showSnackbar(
                                    message = context.getString(R.string.no_viewer_found, mime),
                                    duration = SnackbarDuration.Short,
                                )
                            }
                        }
                    }
                }
                is UiEvent.LaunchShare -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = event.mimeType
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, event.title))
                    }
                }
                is UiEvent.LaunchShareMultiple -> {
                    val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = event.mimeType
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(event.uris))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, event.title))
                    }
                }
                UiEvent.RequestLegacyStoragePermission -> {
                    legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
        }
    }

    val interceptBack = state.showSettingsSheet ||
        state.showOptionsSheet ||
        state.isConverting ||
        state.isLoading ||
        state.input != null ||
        state.isBatchMode

    PredictiveBackHandler(enabled = interceptBack) { progressFlow ->
        try {
            progressFlow.collect { event ->
                backProgress = event.progress
            }
            backProgress = 0f
            when {
                state.showSettingsSheet -> vm.dismissSettingsSheet()
                state.showOptionsSheet -> vm.dismissOptionsSheet()
                state.isConverting || state.isLoading -> vm.cancelActive()
                else -> vm.clearAll(offerUndo = true)
            }
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    val openPhotoPicker: () -> Unit = {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }
    val openMultiPhotoPicker: () -> Unit = {
        multiPhotoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }
    val openFileBrowser: () -> Unit = {
        // Include octet-stream so SAF providers that mislabel `.jxl` still allow selecting it.
        openDocLauncher.launch(arrayOf("image/*", "image/svg+xml", "application/octet-stream"))
    }
    val launchSaveAs: () -> Unit = {
        state.output?.let { out ->
            saveLauncher.launch(out.outputName to out.mimeType)
        }
    }

    val hasContent = state.input != null || state.isBatchMode

    Scaffold(
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .graphicsLayer {
                val scale = 1f - (backProgress * 0.03f)
                scaleX = scale
                scaleY = scale
                alpha = 1f - (backProgress * 0.08f)
            },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = if (hasContent) 92.dp else 16.dp),
            )
        },
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = stringResource(R.string.app_tagline, state.engineVersion),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    if (hasContent) {
                        IconButton(
                            onClick = { vm.clearAll(offerUndo = true) },
                            enabled = !state.isSavingOrSharing,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.action_reset),
                            )
                        }
                    }
                    IconButton(
                        onClick = vm::openSettingsSheet,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = stringResource(R.string.action_settings),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (!state.nativeLoaded) {
                    ErrorBanner(
                        message = stringResource(
                            R.string.native_load_error,
                            state.nativeError ?: "unknown",
                        ),
                        onDismiss = null,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }

                if (state.errorMessage != null) {
                    ErrorBanner(
                        message = state.errorMessage ?: "",
                        onDismiss = { vm.dismissError() },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                if (!hasContent) {
                    EmptyHeroView(
                        isLoading = state.isLoading,
                        onPickPhoto = openPhotoPicker,
                        onPickMultiple = openMultiPhotoPicker,
                        onBrowseFiles = openFileBrowser,
                        onPaste = vm::pasteFromClipboard,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val isWide = maxWidth >= 600.dp
                        val previewMaxHeight = if (maxWidth >= 840.dp) 520.dp else 400.dp

                        if (isWide) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState())
                                        .padding(bottom = 32.dp),
                                ) {
                                    if (state.isBatchMode) {
                                        BatchQueueView(
                                            items = state.batchItems,
                                            isConverting = state.isConverting,
                                            currentIndex = state.batchCurrentIndex,
                                            onAddMore = openMultiPhotoPicker,
                                            onRemove = vm::removeBatchItem,
                                        )
                                    } else {
                                        state.input?.let { input ->
                                            PreviewStage(
                                                input = input,
                                                output = state.output,
                                                viewMode = state.previewViewMode,
                                                onViewModeChanged = vm::setPreviewViewMode,
                                                hapticsEnabled = state.appPrefs.hapticsEnabled,
                                                maxImageHeight = previewMaxHeight,
                                            )
                                        }
                                    }
                                }

                                // Right pane owns both controls AND bottom thumb toolbar (never straddles foldable hinge)
                                Box(modifier = Modifier.weight(1f)) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(bottom = 112.dp),
                                    ) {
                                        ControlDeck(
                                            state = state,
                                            input = state.input,
                                            onPresetSelected = vm::applyQuickPreset,
                                            onCustomPresetSelected = vm::applyCustomPreset,
                                            onCustomPresetDelete = vm::deleteCustomPreset,
                                            onFormatSelected = vm::selectFormat,
                                            onQualityPreview = vm::previewQuality,
                                            onQualityCommit = vm::commitQuality,
                                            onQualityStep = vm::stepQuality,
                                            onUndo = vm::performUndo,
                                            onOpenSheet = vm::openOptionsSheet,
                                            onClearResizeWithUndo = { vm.clearResize(offerUndo = true) },
                                        )
                                    }

                                    FloatingThumbActionBar(
                                        state = state,
                                        onChange = if (state.isBatchMode) openMultiPhotoPicker else openPhotoPicker,
                                        onTune = vm::openOptionsSheet,
                                        onConvert = { if (state.isBatchMode) vm.convertBatch() else vm.convert() },
                                        onConvertAndShare = { vm.convert(shareWhenDone = true) },
                                        onCancel = vm::cancelActive,
                                        onSavePrimary = {
                                            if (state.isBatchMode) vm.saveBatchAll() else vm.savePrimary()
                                        },
                                        onSaveCopy = { vm.savePrimary(forceSaveCopy = true) },
                                        onSaveAs = launchSaveAs,
                                        onShare = {
                                            if (state.isBatchMode) vm.shareBatchAll() else vm.shareOutput()
                                        },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .navigationBarsPadding()
                                            .padding(bottom = 12.dp),
                                    )
                                }
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp)
                                        .padding(bottom = 116.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (state.isBatchMode) {
                                        BatchQueueView(
                                            items = state.batchItems,
                                            isConverting = state.isConverting,
                                            currentIndex = state.batchCurrentIndex,
                                            onAddMore = openMultiPhotoPicker,
                                            onRemove = vm::removeBatchItem,
                                        )
                                    } else {
                                        state.input?.let { input ->
                                            PreviewStage(
                                                input = input,
                                                output = state.output,
                                                viewMode = state.previewViewMode,
                                                onViewModeChanged = vm::setPreviewViewMode,
                                                hapticsEnabled = state.appPrefs.hapticsEnabled,
                                                maxImageHeight = 320.dp,
                                            )
                                        }
                                    }
                                    ControlDeck(
                                        state = state,
                                        input = state.input,
                                        onPresetSelected = vm::applyQuickPreset,
                                        onCustomPresetSelected = vm::applyCustomPreset,
                                        onCustomPresetDelete = vm::deleteCustomPreset,
                                        onFormatSelected = vm::selectFormat,
                                        onQualityPreview = vm::previewQuality,
                                        onQualityCommit = vm::commitQuality,
                                        onQualityStep = vm::stepQuality,
                                        onUndo = vm::performUndo,
                                        onOpenSheet = vm::openOptionsSheet,
                                        onClearResizeWithUndo = { vm.clearResize(offerUndo = true) },
                                    )
                                }

                                FloatingThumbActionBar(
                                    state = state,
                                    onChange = if (state.isBatchMode) openMultiPhotoPicker else openPhotoPicker,
                                    onTune = vm::openOptionsSheet,
                                    onConvert = { if (state.isBatchMode) vm.convertBatch() else vm.convert() },
                                    onConvertAndShare = { vm.convert(shareWhenDone = true) },
                                    onCancel = vm::cancelActive,
                                    onSavePrimary = {
                                        if (state.isBatchMode) vm.saveBatchAll() else vm.savePrimary()
                                    },
                                    onSaveCopy = { vm.savePrimary(forceSaveCopy = true) },
                                    onSaveAs = launchSaveAs,
                                    onShare = {
                                        if (state.isBatchMode) vm.shareBatchAll() else vm.shareOutput()
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.showOptionsSheet && hasContent) {
        OptionsBottomSheet(
            state = state,
            input = state.input,
            vm = vm,
            onConvert = { if (state.isBatchMode) vm.convertBatch() else vm.convert() },
            onDismiss = vm::dismissOptionsSheet,
        )
    }

    if (state.showSettingsSheet) {
        SettingsBottomSheet(
            state = state,
            vm = vm,
            onPickSaveFolder = { folderPickerLauncher.launch(null) },
            onDismiss = vm::dismissSettingsSheet,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun EmptyHeroView(
    isLoading: Boolean,
    onPickPhoto: () -> Unit,
    onPickMultiple: () -> Unit,
    onBrowseFiles: () -> Unit,
    onPaste: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.weight(0.75f))

        Card(
            onClick = { if (!isLoading) onPickPhoto() },
            shape = RoundedCornerShape(30.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isLoading) {
                    ContainedLoadingIndicator(modifier = Modifier.size(64.dp))
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(72.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_photo),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.empty_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = stringResource(R.string.empty_tap_hint),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.privacy_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.weight(0.95f))

        // Thumb-anchored Pick Photo SplitButton + Paste shortcut
        Row(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                SplitButtonLayout(
                    leadingButton = {
                        SplitButtonDefaults.LeadingButton(
                            onClick = onPickPhoto,
                            enabled = !isLoading,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_photo),
                                contentDescription = null,
                                modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize),
                            )
                            Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.action_pick_photo))
                        }
                    },
                    trailingButton = {
                        SplitButtonDefaults.TrailingButton(
                            checked = menuExpanded,
                            onCheckedChange = { menuExpanded = it },
                            enabled = !isLoading,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_expand),
                                contentDescription = stringResource(R.string.action_more_pick_options),
                                modifier = Modifier
                                    .size(SplitButtonDefaults.TrailingIconSize)
                                    .graphicsLayer { rotationZ = if (menuExpanded) 180f else 0f },
                            )
                        }
                    },
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_pick_multiple)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_layers),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onPickMultiple()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_browse_files)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onBrowseFiles()
                        },
                    )
                }
            }

            FilledTonalButton(
                onClick = onPaste,
                enabled = !isLoading,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_paste),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_paste))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FloatingThumbActionBar(
    state: MorfpixUiState,
    onChange: () -> Unit,
    onTune: () -> Unit,
    onConvert: () -> Unit,
    onConvertAndShare: () -> Unit,
    onCancel: () -> Unit,
    onSavePrimary: () -> Unit,
    onSaveCopy: () -> Unit,
    onSaveAs: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled = state.appPrefs.hapticsEnabled
    val output = state.output
    val batchReady = state.isBatchMode && state.batchItems.any { it.output != null }
    val batchAllUnsaved = state.batchItems.count { it.output != null && !it.output.isSaved }
    val showResultActions = if (state.isBatchMode) {
        batchReady && !state.isConverting
    } else {
        output != null && !output.isStale && !state.isConverting
    }
    var saveMenuExpanded by remember { mutableStateOf(false) }
    var convertMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.isConverting) {
            LinearWavyProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
            )
        }

        // Crisp elevated floating dock: high-contrast icon circles, symmetric padding, zero dead gap.
        val iconBtnColors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
        val splitLeadingShape = RoundedCornerShape(
            topStart = 24.dp,
            bottomStart = 24.dp,
            topEnd = 6.dp,
            bottomEnd = 6.dp,
        )
        val splitTrailingShape = RoundedCornerShape(
            topStart = 6.dp,
            bottomStart = 6.dp,
            topEnd = 24.dp,
            bottomEnd = 24.dp,
        )

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Fixed Anchor 1: Change / Add photo
                FilledTonalIconButton(
                    onClick = onChange,
                    enabled = !state.isBusy,
                    colors = iconBtnColors,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(if (state.isBatchMode) R.drawable.ic_add else R.drawable.ic_photo),
                        contentDescription = stringResource(if (state.isBatchMode) R.string.action_add_more else R.string.action_change),
                    )
                }

                // Fixed Anchor 2: Tune & resize
                FilledTonalIconButton(
                    onClick = onTune,
                    enabled = !state.isConverting && !state.isSavingOrSharing,
                    colors = iconBtnColors,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tune),
                        contentDescription = stringResource(R.string.action_tune_resize),
                    )
                }

                // Flexible primary action slot (no AnimatedContent crossfade jank, no dead gap!)
                when {
                    state.isConverting -> Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text(stringResource(R.string.action_cancel), maxLines = 1)
                        }
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.action_converting, state.elapsedSeconds),
                                maxLines = 1,
                            )
                        }
                    }

                    showResultActions -> {
                        val isSaved = !state.isBatchMode && output?.isSaved == true
                        val hasCustomFolder = state.appPrefs.defaultSaveTreeUri != null
                        Box(modifier = Modifier.weight(1f)) {
                            if (state.isBatchMode) {
                                Button(
                                    onClick = {
                                        if (hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                        }
                                        onSavePrimary()
                                    },
                                    enabled = !state.isSavingOrSharing && batchAllUnsaved > 0,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(
                                            if (batchAllUnsaved == 0) R.drawable.ic_check else R.drawable.ic_download,
                                        ),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                                    Text(
                                        text = if (batchAllUnsaved == 0) {
                                            stringResource(R.string.action_saved)
                                        } else {
                                            stringResource(R.string.action_save_all, batchAllUnsaved)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Button(
                                        onClick = {
                                            if (hapticsEnabled) {
                                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                            }
                                            when {
                                                isSaved -> Unit
                                                output?.gallerySupported == true || hasCustomFolder -> onSavePrimary()
                                                else -> onSaveAs()
                                            }
                                        },
                                        enabled = !state.isSavingOrSharing && !isSaved,
                                        shape = splitLeadingShape,
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(
                                                if (isSaved) R.drawable.ic_check else R.drawable.ic_download,
                                            ),
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = when {
                                                isSaved -> stringResource(R.string.action_saved)
                                                output?.gallerySupported == true || hasCustomFolder -> stringResource(R.string.action_save)
                                                else -> stringResource(R.string.action_save_as)
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    FilledIconButton(
                                        onClick = { saveMenuExpanded = true },
                                        enabled = !state.isSavingOrSharing,
                                        shape = splitTrailingShape,
                                        modifier = Modifier.size(width = 44.dp, height = 48.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_expand),
                                            contentDescription = stringResource(R.string.action_more_options),
                                            modifier = Modifier
                                                .size(20.dp)
                                                .graphicsLayer {
                                                    rotationZ = if (saveMenuExpanded) 180f else 0f
                                                },
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = saveMenuExpanded,
                                    onDismissRequest = { saveMenuExpanded = false },
                                ) {
                                    if (output?.gallerySupported == true || hasCustomFolder) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        if (isSaved) R.string.action_save_again else R.string.action_save_gallery,
                                                    ),
                                                )
                                            },
                                            onClick = {
                                                saveMenuExpanded = false
                                                if (isSaved) onSaveCopy() else onSavePrimary()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_save_as)) },
                                        onClick = {
                                            saveMenuExpanded = false
                                            onSaveAs()
                                        },
                                    )
                                }
                            }
                        }

                        FilledTonalIconButton(
                            onClick = onShare,
                            enabled = !state.isSavingOrSharing,
                            colors = iconBtnColors,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_share),
                                contentDescription = stringResource(
                                    if (state.isBatchMode) R.string.action_share_all else R.string.action_share,
                                ),
                            )
                        }
                    }

                    else -> Box(modifier = Modifier.weight(1f)) {
                        if (state.isBatchMode) {
                            Button(
                                onClick = {
                                    if (hapticsEnabled) {
                                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                    }
                                    onConvert()
                                },
                                enabled = !state.isBusy && state.resizeError == null && state.nativeLoaded,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.action_convert_all, state.batchItems.size),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = {
                                        if (hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                        }
                                        onConvert()
                                    },
                                    enabled = !state.isBusy && state.resizeError == null && state.nativeLoaded,
                                    shape = splitLeadingShape,
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) {
                                    Text(
                                        text = if (output != null && output.isStale) {
                                            stringResource(R.string.action_reconvert)
                                        } else {
                                            stringResource(R.string.action_convert_to, state.options.format.label)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FilledIconButton(
                                    onClick = { convertMenuExpanded = true },
                                    enabled = !state.isBusy && state.resizeError == null && state.nativeLoaded,
                                    shape = splitTrailingShape,
                                    modifier = Modifier.size(width = 48.dp, height = 48.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_expand),
                                        contentDescription = stringResource(R.string.action_more_convert_options),
                                        modifier = Modifier
                                            .size(20.dp)
                                            .graphicsLayer {
                                                rotationZ = if (convertMenuExpanded) 180f else 0f
                                            },
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = convertMenuExpanded,
                                onDismissRequest = { convertMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_convert_share)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_share),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        convertMenuExpanded = false
                                        onConvertAndShare()
                                    },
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
private fun ErrorBanner(
    message: String,
    onDismiss: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (onDismiss != null) 4.dp else 12.dp, top = 4.dp, bottom = 4.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_warning),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_dismiss),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
