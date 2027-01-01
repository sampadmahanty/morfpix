package com.morfpix.app

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class SelectedInput(
    val name: String,
    val file: File,
    val format: String,
    val width: Int?,
    val height: Int?,
    val animated: Boolean,
    val sizeBytes: Long,
    val preview: Bitmap?,
)

data class ConversionOutput(
    val file: File,
    val meta: ConversionMeta,
    val outputName: String,
    val mimeType: String,
    val gallerySupported: Boolean,
    val preview: Bitmap?,
    val isStale: Boolean = false,
    val isSaved: Boolean = false,
)

enum class BatchItemStatus {
    PENDING,
    WORKING,
    DONE,
    ERROR,
}

data class BatchItem(
    val id: String = UUID.randomUUID().toString(),
    val input: SelectedInput,
    val output: ConversionOutput? = null,
    val status: BatchItemStatus = BatchItemStatus.PENDING,
    val error: String? = null,
)

enum class QuickPreset(
    @param:StringRes val labelRes: Int,
    @param:StringRes val subtitleRes: Int,
) {
    SMALLER(R.string.preset_smaller, R.string.preset_smaller_sub),
    TINY(R.string.preset_tiny, R.string.preset_tiny_sub),
    SHARP(R.string.preset_sharp, R.string.preset_sharp_sub),
    LOSSLESS(R.string.preset_lossless, R.string.preset_lossless_sub),
}

@StringRes
fun qualityHintRes(quality: Int): Int = when {
    quality < 65 -> R.string.quality_compact
    quality < 85 -> R.string.quality_balanced
    quality < 95 -> R.string.quality_high
    else -> R.string.quality_best
}

sealed class UiEvent {
    data class Snackbar(
        val message: String,
        val actionLabel: String? = null,
        val actionUri: Uri? = null,
        val actionMimeType: String? = null,
        val undoAction: Boolean = false,
    ) : UiEvent()

    data class LaunchShare(
        val uri: Uri,
        val mimeType: String,
        val title: String,
    ) : UiEvent()

    data class LaunchShareMultiple(
        val uris: List<Uri>,
        val mimeType: String,
        val title: String,
    ) : UiEvent()

    data object RequestLegacyStoragePermission : UiEvent()
}

private data class UndoSnapshot(
    val input: SelectedInput? = null,
    val output: ConversionOutput? = null,
    val options: EncodeOptions,
    val widthText: String,
    val heightText: String,
    val activePreset: QuickPreset?,
    val activeCustomPresetId: String?,
)

data class MorfpixUiState(
    val engineVersion: String = MorfpixNative.safeVersion(),
    val nativeLoaded: Boolean = MorfpixNative.isLoaded,
    val nativeError: String? = MorfpixNative.loadError,
    val input: SelectedInput? = null,
    val output: ConversionOutput? = null,
    val batchItems: List<BatchItem> = emptyList(),
    val batchCurrentIndex: Int = 0,
    val options: EncodeOptions = EncodeOptions(),
    val widthText: String = "",
    val heightText: String = "",
    val resizeError: String? = null,
    val predictedDims: Pair<Int, Int>? = null,
    val isUpscaling: Boolean = false,
    val previewViewMode: Int = 2,
    val showOptionsSheet: Boolean = false,
    val showSettingsSheet: Boolean = false,
    val isLoading: Boolean = false,
    val isConverting: Boolean = false,
    val isSavingOrSharing: Boolean = false,
    val elapsedSeconds: Int = 0,
    val errorMessage: String? = null,
    val activePreset: QuickPreset? = QuickPreset.SMALLER,
    val activeCustomPresetId: String? = null,
    val customPresets: List<CustomPreset> = emptyList(),
    val appPrefs: AppPreferences = AppPreferences(),
    val cacheUsageBytes: Long = 0L,
    val hasUndo: Boolean = false,
) {
    val isBusy: Boolean get() = isLoading || isConverting || isSavingOrSharing
    val isBatchMode: Boolean get() = batchItems.isNotEmpty()
}

class MorfpixViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = SettingsStore(application)

    private val _state = MutableStateFlow(MorfpixUiState())
    val state: StateFlow<MorfpixUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val inputsDir: File = FileUtils.cacheSubdir(application, "inputs")
    private val previewsDir: File = FileUtils.cacheSubdir(application, "previews")
    private val convertedDir: File = FileUtils.cacheSubdir(application, "converted")
    private val workManager: WorkManager = WorkManager.getInstance(application)
    private var activeBatchManifestFile: File? = null

    /**
     * Bounded native executor so heavy AVIF/JXL encodes never starve `Dispatchers.Default`
     * while allowing a new job to start if a prior cancelled job is draining inside an external codec.
     */
    private val nativeExecutor = Executors.newFixedThreadPool(2)
    private val nativeDispatcher = nativeExecutor.asCoroutineDispatcher()

    private val generation = AtomicLong(0L)
    private val activeJobId = AtomicLong(0L)
    private var activeJob: Job? = null
    private var tickerJob: Job? = null
    private var undoSnapshot: UndoSnapshot? = null
    private var settingsLoaded = false

    init {
        viewModelScope.launch {
            val saved = settingsStore.loadAsync()
            settingsLoaded = true
            _state.update { current ->
                // Preserve any edits made before async load finished (e.g. cold-start Share intent).
                if (current.input != null || current.batchItems.isNotEmpty()) {
                    current.copy(
                        appPrefs = saved.appPrefs,
                        customPresets = saved.customPresets,
                        previewViewMode = saved.appPrefs.previewViewMode,
                    )
                } else {
                    current.copy(
                        options = saved.options,
                        activePreset = saved.preset,
                        appPrefs = saved.appPrefs,
                        customPresets = saved.customPresets,
                        previewViewMode = saved.appPrefs.previewViewMode,
                    )
                }
            }
            refreshCacheUsage()
            observeBatchWork()
            withContext(Dispatchers.IO) {
                val activeWork = runCatching {
                    workManager.getWorkInfosForUniqueWork(BatchConversionWorker.UNIQUE_WORK_NAME).get()
                }.getOrDefault(emptyList())
                    .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
                if (!activeWork) {
                    val keep = currentKeepPaths()
                    FileUtils.pruneCacheDir(inputsDir, keepPaths = keep)
                    FileUtils.pruneCacheDir(previewsDir, keepPaths = keep)
                    FileUtils.pruneCacheDir(convertedDir, keepPaths = keep)
                    FileUtils.pruneCacheDir(FileUtils.cacheSubdir(getApplication(), "batch_jobs"), keepPaths = emptySet())
                }
            }
            refreshCacheUsage()
        }
    }

    override fun onCleared() {
        cancelActiveAndBumpGen()
        nativeDispatcher.close()
        nativeExecutor.shutdown()
        super.onCleared()
    }

    private fun str(@StringRes resId: Int, vararg args: Any): String =
        getApplication<Application>().getString(resId, *args)

    private fun currentKeepPaths(): Set<String> {
        val s = _state.value
        val u = undoSnapshot
        return buildSet {
            s.input?.file?.absolutePath?.let(::add)
            s.output?.file?.absolutePath?.let(::add)
            s.batchItems.forEach {
                add(it.input.file.absolutePath)
                it.output?.file?.absolutePath?.let(::add)
            }
            u?.input?.file?.absolutePath?.let(::add)
            u?.output?.file?.absolutePath?.let(::add)
        }
    }

    private fun refreshCacheUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            val size = FileUtils.directorySizeBytes(inputsDir, previewsDir, convertedDir)
            _state.update { it.copy(cacheUsageBytes = size) }
        }
    }

    private fun persistOptions(options: EncodeOptions, preset: QuickPreset?) {
        settingsStore.saveOptions(options, preset)
    }

    private fun setUndoSnapshot(snapshot: UndoSnapshot?) {
        val prev = undoSnapshot
        undoSnapshot = snapshot
        // Delete orphaned files held only by the replaced undo snapshot.
        val keep = currentKeepPaths()
        if (prev != null) {
            viewModelScope.launch(Dispatchers.IO) {
                prev.input?.file?.takeIf { it.absolutePath !in keep }?.let { runCatching { it.delete() } }
                prev.output?.file?.takeIf { it.absolutePath !in keep }?.let { deleteOutputFileAndParent(it) }
            }
        }
        _state.update { it.copy(hasUndo = snapshot != null) }
    }

    private fun deleteOutputFileAndParent(file: File) {
        val parent = file.parentFile
        runCatching { file.delete() }
        if (parent != null && parent.canonicalPath != convertedDir.canonicalPath &&
            parent.name.startsWith("out_") && (parent.listFiles()?.isEmpty() == true)
        ) {
            runCatching { parent.delete() }
        }
    }

    fun performUndo() {
        val snap = undoSnapshot ?: return
        undoSnapshot = null
        _state.update { current ->
            val (w, h, err) = parseResizeInputs(snap.widthText, snap.heightText, snap.options.format)
            val predicted = computePredictedDims(snap.input, w, h, err)
            val upscaling = computeIsUpscaling(snap.input, predicted)
            current.copy(
                input = snap.input ?: current.input,
                output = snap.output ?: current.output,
                options = snap.options.copy(width = w, height = h),
                widthText = snap.widthText,
                heightText = snap.heightText,
                resizeError = err,
                predictedDims = predicted,
                isUpscaling = upscaling,
                activePreset = snap.activePreset,
                activeCustomPresetId = snap.activeCustomPresetId,
                errorMessage = null,
                hasUndo = false,
            )
        }
        persistOptions(_state.value.options, _state.value.activePreset)
    }

    fun openOptionsSheet() {
        _state.update { it.copy(showOptionsSheet = true) }
    }

    fun dismissOptionsSheet() {
        _state.update { it.copy(showOptionsSheet = false) }
    }

    fun openSettingsSheet() {
        refreshCacheUsage()
        _state.update { it.copy(showSettingsSheet = true) }
    }

    fun dismissSettingsSheet() {
        _state.update { it.copy(showSettingsSheet = false) }
    }

    fun setPreviewViewMode(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        _state.update { current ->
            val nextPrefs = current.appPrefs.copy(previewViewMode = clamped)
            settingsStore.saveAppPreferences(nextPrefs)
            current.copy(previewViewMode = clamped, appPrefs = nextPrefs)
        }
    }

    fun pasteFromClipboard() {
        val app = getApplication<Application>()
        val uri = FileUtils.readClipboardImageUri(app)
        if (uri == null) {
            _events.tryEmit(UiEvent.Snackbar(str(R.string.clipboard_empty)))
            return
        }
        loadUri(uri)
    }

    fun loadUri(uri: Uri) {
        if (!MorfpixNative.isLoaded) {
            // Permanent !nativeLoaded banner already displays the load error — don't duplicate it.
            return
        }

        val gen = cancelActiveAndBumpGen()
        activeJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoading = true,
                    isConverting = false,
                    elapsedSeconds = 0,
                    errorMessage = null,
                    showOptionsSheet = false,
                )
            }
            try {
                val loaded = loadSelectedInput(uri)
                if (generation.get() != gen) {
                    runCatching { loaded.file.delete() }
                    return@launch
                }

                var shouldAutoConvert = false
                val filesToDelete = mutableListOf<File>()
                val outputsToDelete = mutableListOf<File>()
                _state.update { current ->
                    val prevInput = current.input?.file
                    val prevOutput = current.output?.file
                    val keepUndo = undoSnapshot
                    if (prevInput != null && prevInput.absolutePath != loaded.file.absolutePath &&
                        prevInput.absolutePath != keepUndo?.input?.file?.absolutePath
                    ) {
                        filesToDelete += prevInput
                    }
                    if (prevOutput != null && prevOutput.absolutePath != keepUndo?.output?.file?.absolutePath) {
                        outputsToDelete += prevOutput
                    }
                    current.batchItems.forEach { item ->
                        filesToDelete += item.input.file
                        item.output?.file?.let(outputsToDelete::add)
                    }

                    // Keep user's chosen format valid without silently hijacking JXL/GIF/BMP.
                    val nextFormat = current.options.format
                    val wText = if (loaded.animated) "" else current.widthText
                    val hText = if (loaded.animated) "" else current.heightText
                    val (validatedW, validatedH, resizeErr) = parseResizeInputs(wText, hText, nextFormat)
                    val predicted = computePredictedDims(loaded, validatedW, validatedH, resizeErr)
                    val upscaling = computeIsUpscaling(loaded, predicted)
                    shouldAutoConvert = current.appPrefs.autoConvertOnImport
                    current.copy(
                        input = loaded,
                        output = null,
                        batchItems = emptyList(),
                        batchCurrentIndex = 0,
                        options = current.options.copy(
                            format = nextFormat,
                            width = validatedW,
                            height = validatedH,
                        ),
                        widthText = wText,
                        heightText = hText,
                        resizeError = resizeErr,
                        predictedDims = predicted,
                        isUpscaling = upscaling,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
                if (filesToDelete.isNotEmpty() || outputsToDelete.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        filesToDelete.forEach { runCatching { it.delete() } }
                        outputsToDelete.forEach(::deleteOutputFileAndParent)
                    }
                }
                refreshCacheUsage()
                if (shouldAutoConvert) {
                    convert()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (generation.get() == gen) {
                    _state.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = t.message ?: str(R.string.error_failed_load),
                        )
                    }
                }
            }
        }
    }

    fun loadMultipleUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (uris.size == 1) {
            loadUri(uris.first())
            return
        }
        if (!MorfpixNative.isLoaded) return

        val gen = cancelActiveAndBumpGen()
        activeJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoading = true,
                    isConverting = false,
                    errorMessage = null,
                    showOptionsSheet = false,
                )
            }
            val loadedItems = mutableListOf<BatchItem>()
            var firstError: String? = null
            try {
                for (uri in uris) {
                    if (generation.get() != gen) break
                    runCatching { loadSelectedInput(uri, thumbMaxDim = 320) }
                        .onSuccess { input -> loadedItems += BatchItem(input = input) }
                        .onFailure { err ->
                            if (firstError == null) firstError = err.message ?: str(R.string.error_failed_load)
                        }
                }
                if (generation.get() != gen) {
                    loadedItems.forEach { runCatching { it.input.file.delete() } }
                    return@launch
                }
                if (loadedItems.isEmpty()) {
                    _state.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = firstError ?: str(R.string.error_failed_load),
                        )
                    }
                    return@launch
                }
                if (loadedItems.size == 1) {
                    val single = loadedItems.first().input
                    _state.update { current ->
                        current.input?.file?.let { runCatching { it.delete() } }
                        current.output?.file?.let(::deleteOutputFileAndParent)
                        current.copy(
                            input = single,
                            output = null,
                            batchItems = emptyList(),
                            isLoading = false,
                            errorMessage = firstError,
                        )
                    }
                    return@launch
                }
                _state.update { current ->
                    current.input?.file?.let { runCatching { it.delete() } }
                    current.output?.file?.let(::deleteOutputFileAndParent)
                    current.copy(
                        input = null,
                        output = null,
                        batchItems = current.batchItems + loadedItems,
                        isLoading = false,
                        errorMessage = firstError,
                    )
                }
                refreshCacheUsage()
                if (_state.value.appPrefs.autoConvertOnImport) {
                    convertBatch()
                }
            } catch (e: CancellationException) {
                loadedItems.forEach { runCatching { it.input.file.delete() } }
                throw e
            }
        }
    }

    fun removeBatchItem(id: String) {
        var removedInput: File? = null
        var removedOutput: File? = null
        _state.update { current ->
            val target = current.batchItems.firstOrNull { it.id == id }
            removedInput = target?.input?.file
            removedOutput = target?.output?.file
            current.copy(batchItems = current.batchItems.filterNot { it.id == id })
        }
        if (removedInput != null || removedOutput != null) {
            viewModelScope.launch(Dispatchers.IO) {
                removedInput?.let { runCatching { it.delete() } }
                removedOutput?.let(::deleteOutputFileAndParent)
                refreshCacheUsage()
            }
        }
    }

    private fun observeBatchWork() {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(BatchConversionWorker.UNIQUE_WORK_NAME)
                .collect { infos ->
                    val info = infos.firstOrNull() ?: return@collect
                    val manifestPath = info.outputData.getString(BatchConversionWorker.KEY_MANIFEST_PATH)
                        ?: info.progress.getString(BatchConversionWorker.KEY_MANIFEST_PATH)
                        ?: activeBatchManifestFile?.absolutePath
                    val manifest = if (manifestPath != null) {
                        withContext(Dispatchers.IO) { BatchJobManifest.readOrNull(File(manifestPath)) }
                    } else {
                        null
                    }
                    if (manifest != null) {
                        syncBatchManifestToState(manifest, info)
                    } else if (info.state == WorkInfo.State.FAILED) {
                        val err = info.outputData.getString(BatchConversionWorker.KEY_ERROR)
                            ?: str(R.string.error_conversion_failed)
                        tickerJob?.cancel()
                        tickerJob = null
                        _state.update {
                            it.copy(isConverting = false, elapsedSeconds = 0, errorMessage = err)
                        }
                    } else if (info.state == WorkInfo.State.CANCELLED) {
                        tickerJob?.cancel()
                        tickerJob = null
                        _state.update {
                            it.copy(
                                isConverting = false,
                                elapsedSeconds = 0,
                                batchItems = it.batchItems.map { item ->
                                    if (item.status == BatchItemStatus.WORKING) {
                                        item.copy(status = BatchItemStatus.PENDING)
                                    } else {
                                        item
                                    }
                                },
                            )
                        }
                    }
                }
        }
    }

    private suspend fun syncBatchManifestToState(manifest: BatchJobManifest, info: WorkInfo) {
        val currentItems = _state.value.batchItems
        if (currentItems.isEmpty()) return

        val byId = manifest.items.associateBy { it.id }
        val updatedItems = withContext(Dispatchers.IO) {
            currentItems.map { existing ->
                val jobItem = byId[existing.id] ?: return@map existing
                val output = when {
                    jobItem.status == BatchItemStatus.DONE && jobItem.outputPath != null && jobItem.metaJson != null -> {
                        val outFile = File(jobItem.outputPath)
                        if (existing.output?.file?.absolutePath == outFile.absolutePath) {
                            existing.output
                        } else if (outFile.exists()) {
                            runCatching {
                                val meta = ConversionMeta.fromJson(jobItem.metaJson)
                                val fmt = OutputFormat.entries.firstOrNull { it.id == jobItem.outputFormatId }
                                    ?: OutputFormat.WEBP
                                val preview = FileUtils.decodeThumbnail(
                                    file = outFile,
                                    format = jobItem.outputFormatId,
                                    maxDim = 320,
                                    previewCacheDir = previewsDir,
                                )
                                ConversionOutput(
                                    file = outFile,
                                    meta = meta,
                                    outputName = jobItem.outputName,
                                    mimeType = jobItem.mimeType,
                                    gallerySupported = MorfpixNative.isGallerySupportedOnDevice(fmt),
                                    preview = preview,
                                    isStale = false,
                                    isSaved = jobItem.isSaved,
                                )
                            }.getOrNull()
                        } else {
                            existing.output
                        }
                    }
                    else -> existing.output
                }
                existing.copy(
                    status = if (info.state == WorkInfo.State.CANCELLED && jobItem.status == BatchItemStatus.WORKING) {
                        BatchItemStatus.PENDING
                    } else {
                        jobItem.status
                    },
                    output = output,
                    error = jobItem.error,
                )
            }
        }

        val currentIdx = info.progress.getInt(
            BatchConversionWorker.KEY_CURRENT_INDEX,
            manifest.items.count { it.status == BatchItemStatus.DONE || it.status == BatchItemStatus.ERROR },
        )
        val running = info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.RUNNING
        if (!running) {
            tickerJob?.cancel()
            tickerJob = null
            refreshCacheUsage()
        }
        _state.update { s ->
            s.copy(
                isConverting = running,
                elapsedSeconds = if (running) s.elapsedSeconds else 0,
                batchCurrentIndex = currentIdx.coerceIn(0, manifest.items.size),
                batchItems = updatedItems,
            )
        }
    }

    fun convertBatch() {
        val current = _state.value
        if (current.batchItems.isEmpty() || !MorfpixNative.isLoaded) return
        if (current.resizeError != null) {
            _state.update { it.copy(errorMessage = current.resizeError) }
            return
        }

        cancelActiveAndBumpGen()
        val optionsSnapshot = current.options
        val template = current.appPrefs.filenameTemplate
        persistOptions(optionsSnapshot, current.activePreset)

        val batchId = UUID.randomUUID().toString()
        val app = getApplication<Application>()
        val manifestFile = BatchJobManifest.manifestFile(app, batchId)
        activeBatchManifestFile = manifestFile

        val jobItems = current.batchItems.map { item ->
            val itemOptions = if (item.input.animated) {
                optionsSnapshot.copy(width = null, height = null)
            } else {
                optionsSnapshot
            }
            val optsJson = MorfpixNative.buildOptionsJson(
                options = itemOptions,
                isSvg = item.input.format == "svg",
            )
            val outName = FileUtils.buildOutputFileNameWithTemplate(
                inputName = item.input.name,
                inputFormat = item.input.format,
                outputFormat = itemOptions.format,
                template = template,
                width = itemOptions.width,
                height = itemOptions.height,
                quality = itemOptions.quality,
            )
            BatchJobItem(
                id = item.id,
                inputName = item.input.name,
                inputPath = item.input.file.absolutePath,
                inputFormat = item.input.format,
                outputFormatId = itemOptions.format.id,
                mimeType = itemOptions.format.mimeType,
                outputName = outName,
                optionsJson = optsJson,
                status = BatchItemStatus.PENDING,
            )
        }
        // Pass auto-save preference & destination folder to the background worker.
        val manifest = BatchJobManifest(
            batchId = batchId,
            items = jobItems,
            autoSave = current.appPrefs.autoSaveBatch,
            saveTreeUri = current.appPrefs.defaultSaveTreeUri,
        )

        _state.update { s ->
            s.copy(
                isConverting = true,
                elapsedSeconds = 0,
                batchCurrentIndex = 0,
                errorMessage = null,
                showOptionsSheet = false,
                batchItems = s.batchItems.map { it.copy(status = BatchItemStatus.PENDING, error = null) },
            )
        }

        val gen = generation.get()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                if (generation.get() == gen) {
                    _state.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1) }
                }
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            BatchJobManifest.writeAtomic(manifestFile, manifest)
            val request = OneTimeWorkRequestBuilder<BatchConversionWorker>()
                .setInputData(
                    workDataOf(
                        BatchConversionWorker.KEY_MANIFEST_PATH to manifestFile.absolutePath,
                        BatchConversionWorker.KEY_BATCH_ID to batchId,
                    ),
                )
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            workManager.enqueueUniqueWork(
                BatchConversionWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    fun saveBatchAll() {
        val current = _state.value
        val ready = current.batchItems.mapNotNull { item ->
            item.output?.takeIf { !it.isSaved }?.let { item.id to it }
        }
        if (ready.isEmpty()) return
        val app = getApplication<Application>()
        val treeUri = current.appPrefs.defaultSaveTreeUri?.let(Uri::parse)
        if (treeUri == null && FileUtils.needsLegacyStoragePermission(app)) {
            _events.tryEmit(UiEvent.RequestLegacyStoragePermission)
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSavingOrSharing = true) }
            var savedCount = 0
            val savedIds = mutableSetOf<String>()
            withContext(Dispatchers.IO) {
                ready.forEach { (id, out) ->
                    val res = saveOutputFile(out, treeUri)
                    if (res.isSuccess) {
                        savedCount += 1
                        savedIds += id
                    }
                }
            }
            _state.update { s ->
                s.copy(
                    isSavingOrSharing = false,
                    batchItems = s.batchItems.map { item ->
                        if (item.id in savedIds && item.output != null) {
                            item.copy(output = item.output.copy(isSaved = true))
                        } else {
                            item
                        }
                    },
                )
            }
            _events.tryEmit(UiEvent.Snackbar(str(R.string.saved_batch_success, savedCount, ready.size)))
        }
    }

    fun shareBatchAll() {
        val ready = _state.value.batchItems.mapNotNull { it.output }
        if (ready.isEmpty()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(isSavingOrSharing = true) }
            val uris = withContext(Dispatchers.IO) {
                ready.mapNotNull { out ->
                    runCatching {
                        FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", out.file)
                    }.getOrNull()
                }
            }
            _state.update { it.copy(isSavingOrSharing = false) }
            if (uris.isNotEmpty()) {
                val distinctMimes = ready.map { it.mimeType }.toSet()
                val mime = if (distinctMimes.size == 1) distinctMimes.first() else "image/*"
                _events.tryEmit(
                    UiEvent.LaunchShareMultiple(
                        uris = uris,
                        mimeType = mime,
                        title = str(R.string.action_share_all),
                    ),
                )
            }
        }
    }

    private suspend fun loadSelectedInput(uri: Uri, thumbMaxDim: Int = 1024): SelectedInput {
        val app = getApplication<Application>()
        return withContext(Dispatchers.IO) {
            val tempFile = FileUtils.copyUriToTempFile(app, uri, inputsDir)
            val displayName = FileUtils.resolveDisplayName(app, uri) ?: "image"
            val inspect = InspectInfo.fromJson(MorfpixNative.inspectPath(tempFile.absolutePath))
            if (inspect.error != null) {
                runCatching { tempFile.delete() }
                throw IllegalArgumentException(inspect.error)
            }
            if (inspect.format == "unknown") {
                runCatching { tempFile.delete() }
                throw IllegalArgumentException(str(R.string.error_unsupported_format))
            }
            val preview = FileUtils.decodeThumbnail(
                file = tempFile,
                format = inspect.format,
                maxDim = thumbMaxDim,
                previewCacheDir = previewsDir,
            )
            SelectedInput(
                name = displayName,
                file = tempFile,
                format = inspect.format,
                width = inspect.width,
                height = inspect.height,
                animated = inspect.animated,
                sizeBytes = inspect.sizeBytes,
                preview = preview,
            )
        }
    }

    fun selectFormat(format: OutputFormat) {
        updateOptions(persist = true) { copy(format = format) }
    }

    /** Updates quality in memory during slider drags without spamming disk writes. */
    fun previewQuality(quality: Int) {
        val clamped = quality.coerceIn(1, 100)
        _state.update { current ->
            val updated = current.options.copy(quality = clamped)
            current.copy(
                options = updated,
                activePreset = null,
                activeCustomPresetId = null,
                output = current.output?.copy(isStale = true),
                batchItems = markBatchPending(current.batchItems),
                errorMessage = null,
            )
        }
    }

    /** Persists the current quality once the user finishes dragging or taps ±. */
    fun commitQuality() {
        val s = _state.value
        persistOptions(s.options, s.activePreset)
    }

    fun stepQuality(delta: Int) {
        val next = (_state.value.options.quality + delta).coerceIn(1, 100)
        previewQuality(next)
        commitQuality()
    }

    fun updateOptimizePng(optimize: Boolean) {
        updateOptions(persist = true) { copy(optimizePng = optimize) }
    }

    fun updatePngLevel(level: Int) {
        updateOptions(persist = true) { copy(pngLevel = level.coerceIn(0, 6)) }
    }

    fun updatePngInterlace(interlace: Boolean) {
        updateOptions(persist = true) { copy(pngInterlace = interlace) }
    }

    fun updateWebpLossless(lossless: Boolean) {
        updateOptions(persist = true) { copy(webpLossless = lossless) }
    }

    fun updateWebpMethod(method: Int) {
        updateOptions(persist = true) { copy(webpMethod = method.coerceIn(0, 6)) }
    }

    fun updateWebpExact(exact: Boolean) {
        updateOptions(persist = true) { copy(webpExact = exact) }
    }

    fun updateJpegProgressive(progressive: Boolean) {
        updateOptions(persist = true) { copy(jpegProgressive = progressive) }
    }

    fun updateJpegSubsampling(subsampling: JpegSubsamplingOption) {
        updateOptions(persist = true) { copy(jpegSubsampling = subsampling) }
    }

    fun updateJpegSmoothing(smoothing: Int) {
        updateOptions(persist = true) { copy(jpegSmoothing = smoothing.coerceIn(0, 100)) }
    }

    fun updateAvifSpeed(speed: Int) {
        updateOptions(persist = true) { copy(avifSpeed = speed.coerceIn(1, 10)) }
    }

    fun updateAvifBitDepth(depth: AvifBitDepthOption) {
        updateOptions(persist = true) { copy(avifBitDepth = depth) }
    }

    fun updateAvifColorModel(model: AvifColorModelOption) {
        updateOptions(persist = true) { copy(avifColorModel = model) }
    }

    fun updateAvifAlphaMode(mode: AvifAlphaModeOption) {
        updateOptions(persist = true) { copy(avifAlphaMode = mode) }
    }

    fun updateAvifAlphaQuality(quality: Int?) {
        updateOptions(persist = true) { copy(avifAlphaQuality = quality?.coerceIn(1, 100)) }
    }

    fun updateJxlEffort(effort: Int) {
        updateOptions(persist = true) { copy(jxlEffort = effort.coerceIn(1, 9)) }
    }

    fun updateGifSpeed(speed: Int) {
        updateOptions(persist = true) { copy(gifSpeed = speed.coerceIn(1, 30)) }
    }

    fun updateGifRepeatMode(mode: GifRepeatMode) {
        updateOptions(persist = true) { copy(gifRepeatMode = mode) }
    }

    fun updateGifRepeatCount(count: Int) {
        updateOptions(persist = true) { copy(gifRepeatCount = count.coerceIn(1, 65535)) }
    }

    fun updateBmpBpp(bpp: BmpBppOption) {
        updateOptions(persist = true) { copy(bmpBpp = bpp) }
    }

    fun updateSvgScale(scale: Float) {
        updateOptions(persist = true) { copy(svgScale = scale.coerceIn(1f, 4f)) }
    }

    fun updateResizeFilter(filter: ResizeFilterOption) {
        updateOptions(persist = true) { copy(resizeFilter = filter) }
    }

    fun updatePreserveExif(preserve: Boolean) {
        updateOptions(persist = true) { copy(preserveExif = preserve) }
    }

    fun updateResizeWidth(raw: String) {
        val filtered = raw.filter(Char::isDigit).take(6)
        updateResize(filtered, _state.value.heightText)
    }

    fun updateResizeHeight(raw: String) {
        val filtered = raw.filter(Char::isDigit).take(6)
        updateResize(_state.value.widthText, filtered)
    }

    fun clearResize(offerUndo: Boolean = false) {
        val current = _state.value
        if (current.widthText.isBlank() && current.heightText.isBlank()) return
        if (offerUndo) {
            setUndoSnapshot(
                UndoSnapshot(
                    options = current.options,
                    widthText = current.widthText,
                    heightText = current.heightText,
                    activePreset = current.activePreset,
                    activeCustomPresetId = current.activeCustomPresetId,
                ),
            )
            _events.tryEmit(
                UiEvent.Snackbar(
                    message = str(R.string.resize_cleared),
                    actionLabel = str(R.string.action_undo),
                    undoAction = true,
                ),
            )
        }
        updateResize("", "")
    }

    fun applyResizePreset(maxEdge: Int?, percent: Int? = null) {
        val input = _state.value.input ?: return
        if (input.animated) return
        if (percent != null && input.width != null && input.height != null) {
            val targetW = ((input.width * percent) / 100).coerceAtLeast(1)
            val targetH = ((input.height * percent) / 100).coerceAtLeast(1)
            updateResize(targetW.toString(), targetH.toString())
        } else if (maxEdge != null) {
            updateResize(maxEdge.toString(), maxEdge.toString())
        } else {
            updateResize("", "")
        }
    }

    fun resetOptionsToDefaults() {
        val current = _state.value
        setUndoSnapshot(
            UndoSnapshot(
                options = current.options,
                widthText = current.widthText,
                heightText = current.heightText,
                activePreset = current.activePreset,
                activeCustomPresetId = current.activeCustomPresetId,
            ),
        )
        val defaults = EncodeOptions(threads = current.options.threads)
        _state.update { s ->
            s.copy(
                options = defaults,
                widthText = "",
                heightText = "",
                resizeError = null,
                predictedDims = computePredictedDims(s.input, null, null, null),
                isUpscaling = false,
                activePreset = QuickPreset.SMALLER,
                activeCustomPresetId = null,
                output = s.output?.copy(isStale = true),
                batchItems = markBatchPending(s.batchItems),
                errorMessage = null,
            )
        }
        persistOptions(defaults, QuickPreset.SMALLER)
    }

    fun applyQuickPreset(preset: QuickPreset) {
        val current = _state.value
        val previousOptions = current.options
        val next = when (preset) {
            QuickPreset.SMALLER -> previousOptions.copy(
                format = OutputFormat.WEBP,
                quality = 78,
                webpLossless = false,
                webpMethod = 4,
            )
            QuickPreset.TINY -> previousOptions.copy(
                format = OutputFormat.AVIF,
                quality = 62,
                avifSpeed = AvifSpeedPreset.BALANCED.speed,
                avifBitDepth = AvifBitDepthOption.EIGHT,
                avifColorModel = AvifColorModelOption.YCBCR,
                avifAlphaMode = AvifAlphaModeOption.CLEAN,
                avifAlphaQuality = null,
            )
            QuickPreset.SHARP -> previousOptions.copy(
                format = OutputFormat.WEBP,
                quality = 90,
                webpLossless = false,
                webpMethod = 4,
            )
            QuickPreset.LOSSLESS -> previousOptions.copy(
                format = OutputFormat.PNG,
                optimizePng = true,
                pngLevel = 2,
                pngInterlace = false,
            )
        }
        if (next == previousOptions && current.activePreset == preset) return

        setUndoSnapshot(
            UndoSnapshot(
                options = previousOptions,
                widthText = current.widthText,
                heightText = current.heightText,
                activePreset = current.activePreset,
                activeCustomPresetId = current.activeCustomPresetId,
            ),
        )
        _state.update { s ->
            val (w, h, err) = parseResizeInputs(s.widthText, s.heightText, next.format)
            s.copy(
                options = next.copy(width = w, height = h),
                resizeError = err,
                predictedDims = computePredictedDims(s.input, w, h, err),
                isUpscaling = computeIsUpscaling(s.input, computePredictedDims(s.input, w, h, err)),
                activePreset = preset,
                activeCustomPresetId = null,
                output = s.output?.copy(isStale = true),
                batchItems = markBatchPending(s.batchItems),
                errorMessage = null,
            )
        }
        persistOptions(next, preset)
        // Undo button is always visible inline in Quick presets — skip blocking snackbar over the slider.
    }

    fun saveCustomPreset(rawName: String) {
        val name = rawName.trim().take(28)
        if (name.isEmpty()) return
        val current = _state.value
        val preset = CustomPreset(
            id = UUID.randomUUID().toString(),
            name = name,
            options = current.options,
        )
        val updated = (current.customPresets + preset).takeLast(12)
        settingsStore.saveCustomPresets(updated)
        _state.update {
            it.copy(
                customPresets = updated,
                activePreset = null,
                activeCustomPresetId = preset.id,
            )
        }
        _events.tryEmit(UiEvent.Snackbar(str(R.string.preset_saved, name)))
    }

    fun applyCustomPreset(preset: CustomPreset) {
        val current = _state.value
        setUndoSnapshot(
            UndoSnapshot(
                options = current.options,
                widthText = current.widthText,
                heightText = current.heightText,
                activePreset = current.activePreset,
                activeCustomPresetId = current.activeCustomPresetId,
            ),
        )
        val wText = preset.options.width?.toString().orEmpty()
        val hText = preset.options.height?.toString().orEmpty()
        val merged = preset.options.copy(threads = current.options.threads)
        _state.update { s ->
            val (w, h, err) = parseResizeInputs(wText, hText, merged.format)
            val predicted = computePredictedDims(s.input, w, h, err)
            s.copy(
                options = merged.copy(width = w, height = h),
                widthText = wText,
                heightText = hText,
                resizeError = err,
                predictedDims = predicted,
                isUpscaling = computeIsUpscaling(s.input, predicted),
                activePreset = null,
                activeCustomPresetId = preset.id,
                output = s.output?.copy(isStale = true),
                batchItems = markBatchPending(s.batchItems),
                errorMessage = null,
            )
        }
        persistOptions(merged, null)
    }

    fun deleteCustomPreset(id: String) {
        val current = _state.value
        val target = current.customPresets.firstOrNull { it.id == id } ?: return
        val updated = current.customPresets.filterNot { it.id == id }
        settingsStore.saveCustomPresets(updated)
        _state.update {
            it.copy(
                customPresets = updated,
                activeCustomPresetId = if (it.activeCustomPresetId == id) null else it.activeCustomPresetId,
            )
        }
        _events.tryEmit(UiEvent.Snackbar(str(R.string.preset_deleted, target.name)))
    }

    fun updateAppPrefs(transform: AppPreferences.() -> AppPreferences) {
        var latest: AppPreferences? = null
        _state.update { current ->
            val updated = current.appPrefs.transform()
            latest = updated
            current.copy(appPrefs = updated)
        }
        latest?.let(settingsStore::saveAppPreferences)
    }

    fun updateThreads(threads: Int) {
        val clamped = threads.coerceIn(1, 4)
        _state.update { current ->
            val updated = current.options.copy(threads = clamped)
            persistOptions(updated, current.activePreset)
            current.copy(options = updated)
        }
    }

    fun setDefaultSaveFolder(treeUri: Uri?) {
        val app = getApplication<Application>()
        if (treeUri != null) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        updateAppPrefs { copy(defaultSaveTreeUri = treeUri?.toString()) }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val freed = FileUtils.clearCacheDirs(
                dirs = listOf(inputsDir, previewsDir, convertedDir),
                keepPaths = currentKeepPaths(),
            )
            val remaining = FileUtils.directorySizeBytes(inputsDir, previewsDir, convertedDir)
            _state.update { it.copy(cacheUsageBytes = remaining) }
            _events.tryEmit(UiEvent.Snackbar(str(R.string.cache_cleared, FileUtils.formatBytes(freed))))
        }
    }

    private fun updateResize(wText: String, hText: String) {
        _state.update { current ->
            val (w, h, err) = parseResizeInputs(wText, hText, current.options.format)
            val predicted = computePredictedDims(current.input, w, h, err)
            val upscaling = computeIsUpscaling(current.input, predicted)
            current.copy(
                widthText = wText,
                heightText = hText,
                resizeError = err,
                predictedDims = predicted,
                isUpscaling = upscaling,
                options = current.options.copy(width = w, height = h),
                output = current.output?.copy(isStale = true),
                batchItems = markBatchPending(current.batchItems),
                errorMessage = null,
            )
        }
    }

    private fun computePredictedDims(
        input: SelectedInput?,
        w: Int?,
        h: Int?,
        err: String?,
    ): Pair<Int, Int>? {
        if (input == null || input.animated || input.width == null || input.height == null || err != null) {
            return null
        }
        return FileUtils.calculatePredictedDimensions(input.width, input.height, w, h)
    }

    private fun computeIsUpscaling(input: SelectedInput?, predicted: Pair<Int, Int>?): Boolean {
        if (input == null || input.animated || input.width == null || input.height == null || predicted == null) {
            return false
        }
        return FileUtils.isUpscaling(input.width, input.height, predicted.first, predicted.second)
    }

    private fun parseResizeInputs(
        wText: String,
        hText: String,
        format: OutputFormat,
    ): Triple<Int?, Int?, String?> {
        val maxDim = MorfpixNative.maxDimensionFor(format)
        val w: Int? = if (wText.isBlank()) {
            null
        } else {
            val parsed = wText.toIntOrNull()
            when {
                parsed == null || parsed <= 0 ->
                    return Triple(null, null, str(R.string.error_width_range, maxDim))
                parsed > maxDim ->
                    return Triple(null, null, str(R.string.error_width_range, maxDim))
                else -> parsed
            }
        }
        val h: Int? = if (hText.isBlank()) {
            null
        } else {
            val parsed = hText.toIntOrNull()
            when {
                parsed == null || parsed <= 0 ->
                    return Triple(null, null, str(R.string.error_height_range, maxDim))
                parsed > maxDim ->
                    return Triple(null, null, str(R.string.error_height_range, maxDim))
                else -> parsed
            }
        }
        if (w != null && h != null && (w.toLong() * h.toLong()) > 100_000_000L) {
            return Triple(w, h, str(R.string.error_megapixel_limit))
        }
        return Triple(w, h, null)
    }

    private fun markBatchPending(items: List<BatchItem>): List<BatchItem> {
        if (items.isEmpty()) return items
        return items.map { item ->
            if (item.status == BatchItemStatus.DONE || item.status == BatchItemStatus.ERROR) {
                item.copy(status = BatchItemStatus.PENDING)
            } else {
                item
            }
        }
    }

    private fun updateOptions(persist: Boolean, transform: EncodeOptions.() -> EncodeOptions) {
        var latestOptions: EncodeOptions? = null
        _state.update { current ->
            val updated = current.options.transform()
            val (w, h, err) = parseResizeInputs(current.widthText, current.heightText, updated.format)
            val predicted = computePredictedDims(current.input, w, h, err)
            val upscaling = computeIsUpscaling(current.input, predicted)
            val finalOpts = updated.copy(width = w, height = h)
            latestOptions = finalOpts
            current.copy(
                options = finalOpts,
                resizeError = err,
                predictedDims = predicted,
                isUpscaling = upscaling,
                activePreset = null,
                activeCustomPresetId = null,
                output = current.output?.copy(isStale = true),
                batchItems = markBatchPending(current.batchItems),
                errorMessage = null,
            )
        }
        if (persist) {
            latestOptions?.let { persistOptions(it, null) }
        }
    }

    private suspend fun executeConversion(
        jobId: Long,
        input: SelectedInput,
        options: EncodeOptions,
        template: String,
        thumbMaxDim: Int,
    ): ConversionOutput {
        val optsJson = MorfpixNative.buildOptionsJson(
            options = options,
            isSvg = input.format == "svg",
        )
        val outName = FileUtils.buildOutputFileNameWithTemplate(
            inputName = input.name,
            inputFormat = input.format,
            outputFormat = options.format,
            template = template,
            width = options.width,
            height = options.height,
            quality = options.quality,
        )
        return withContext(nativeDispatcher) {
            convertedDir.mkdirs()
            val destFile = FileUtils.allocateUniqueOutputFile(convertedDir, jobId, outName)
            try {
                val response = MorfpixNative.convertFileWithJob(
                    jobId = jobId,
                    inputPath = input.file.absolutePath,
                    outputPath = destFile.absolutePath,
                    optionsJson = optsJson,
                    baseDir = null,
                ) ?: throw IllegalStateException("Native engine returned an empty response")

                if (response.error != null) {
                    throw IllegalStateException(response.error)
                }
                val metaJson = response.resultJson
                    ?: throw IllegalStateException("Conversion metadata missing")
                val meta = ConversionMeta.fromJson(metaJson)
                val preview = FileUtils.decodeThumbnail(
                    file = destFile,
                    format = options.format.id,
                    maxDim = thumbMaxDim,
                    previewCacheDir = previewsDir,
                )
                ConversionOutput(
                    file = destFile,
                    meta = meta,
                    outputName = outName,
                    mimeType = options.format.mimeType,
                    gallerySupported = MorfpixNative.isGallerySupportedOnDevice(options.format),
                    preview = preview,
                    isStale = false,
                    isSaved = false,
                )
            } catch (t: Throwable) {
                deleteOutputFileAndParent(destFile)
                throw t
            }
        }
    }

    fun convert(shareWhenDone: Boolean = false) {
        val current = _state.value
        val currentInput = current.input ?: return
        if (current.resizeError != null) {
            _state.update { it.copy(errorMessage = current.resizeError) }
            return
        }
        if (!MorfpixNative.isLoaded) return

        val gen = cancelActiveAndBumpGen()
        val jobId = activeJobId.incrementAndGet()
        val optionsSnapshot = current.options
        val template = current.appPrefs.filenameTemplate
        persistOptions(optionsSnapshot, current.activePreset)

        _state.update {
            it.copy(
                isConverting = true,
                elapsedSeconds = 0,
                errorMessage = null,
                showOptionsSheet = false,
            )
        }

        tickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                if (generation.get() == gen) {
                    _state.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1) }
                }
            }
        }

        activeJob = viewModelScope.launch {
            try {
                val result = executeConversion(
                    jobId = jobId,
                    input = currentInput,
                    options = optionsSnapshot,
                    template = template,
                    thumbMaxDim = 1024,
                )
                if (generation.get() != gen) {
                    deleteOutputFileAndParent(result.file)
                    return@launch
                }

                val previousOutputFile = _state.value.output?.file
                _state.update {
                    it.copy(
                        output = result,
                        isConverting = false,
                        elapsedSeconds = 0,
                    )
                }
                if (previousOutputFile != null &&
                    previousOutputFile.absolutePath != result.file.absolutePath &&
                    previousOutputFile.absolutePath != undoSnapshot?.output?.file?.absolutePath
                ) {
                    withContext(Dispatchers.IO) { deleteOutputFileAndParent(previousOutputFile) }
                }
                withContext(Dispatchers.IO) {
                    FileUtils.pruneCacheDir(convertedDir, keepPaths = currentKeepPaths())
                }
                refreshCacheUsage()
                if (shareWhenDone) {
                    shareOutput()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (generation.get() == gen && t.message != MorfpixNative.CANCELLED_ERROR_SENTINEL) {
                    _state.update {
                        it.copy(
                            isConverting = false,
                            elapsedSeconds = 0,
                            errorMessage = t.message ?: str(R.string.error_conversion_failed),
                        )
                    }
                } else if (generation.get() == gen) {
                    _state.update { it.copy(isConverting = false, elapsedSeconds = 0) }
                }
            } finally {
                tickerJob?.cancel()
                tickerJob = null
            }
        }
    }

    fun cancelActive() {
        cancelActiveAndBumpGen()
        workManager.cancelUniqueWork(BatchConversionWorker.UNIQUE_WORK_NAME)
        _state.update {
            it.copy(
                isLoading = false,
                isConverting = false,
                elapsedSeconds = 0,
                batchItems = it.batchItems.map { item ->
                    if (item.status == BatchItemStatus.WORKING) {
                        item.copy(status = BatchItemStatus.PENDING)
                    } else {
                        item
                    }
                },
            )
        }
    }

    fun clearAll(offerUndo: Boolean = true) {
        val current = _state.value
        cancelActiveAndBumpGen()
        if (current.isBatchMode) {
            workManager.cancelUniqueWork(BatchConversionWorker.UNIQUE_WORK_NAME)
            val manifestToDelete = activeBatchManifestFile
            activeBatchManifestFile = null
            val toDelete = current.batchItems.toList()
            viewModelScope.launch(Dispatchers.IO) {
                manifestToDelete?.let { runCatching { it.delete() } }
                toDelete.forEach { item ->
                    runCatching { item.input.file.delete() }
                    item.output?.file?.let(::deleteOutputFileAndParent)
                }
                refreshCacheUsage()
            }
            _state.update {
                it.copy(
                    batchItems = emptyList(),
                    batchCurrentIndex = 0,
                    errorMessage = null,
                    showOptionsSheet = false,
                    isLoading = false,
                    isConverting = false,
                    elapsedSeconds = 0,
                )
            }
            return
        }

        if (offerUndo && current.input != null) {
            setUndoSnapshot(
                UndoSnapshot(
                    input = current.input,
                    output = current.output,
                    options = current.options,
                    widthText = current.widthText,
                    heightText = current.heightText,
                    activePreset = current.activePreset,
                    activeCustomPresetId = current.activeCustomPresetId,
                ),
            )
            _events.tryEmit(
                UiEvent.Snackbar(
                    message = str(R.string.cleared_image),
                    actionLabel = str(R.string.action_undo),
                    undoAction = true,
                ),
            )
        } else {
            current.input?.file?.let { runCatching { it.delete() } }
            current.output?.file?.let(::deleteOutputFileAndParent)
        }

        _state.update {
            it.copy(
                input = null,
                output = null,
                widthText = "",
                heightText = "",
                resizeError = null,
                predictedDims = null,
                isUpscaling = false,
                errorMessage = null,
                showOptionsSheet = false,
                isLoading = false,
                isConverting = false,
                elapsedSeconds = 0,
            )
        }
        refreshCacheUsage()
    }

    fun dismissError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun reportLegacyStoragePermissionDenied() {
        _state.update { it.copy(errorMessage = str(R.string.error_legacy_storage_permission)) }
    }

    private fun saveOutputFile(output: ConversionOutput, treeUri: Uri?): Result<Uri> {
        val app = getApplication<Application>()
        return if (treeUri != null) {
            FileUtils.saveToTreeUri(app, treeUri, output.file, output.outputName, output.mimeType)
        } else {
            FileUtils.saveToGallery(app, output.file, output.outputName, output.mimeType)
        }
    }

    fun savePrimary(forceSaveCopy: Boolean = false) {
        val current = _state.value
        val currentOutput = current.output ?: return
        if (currentOutput.isSaved && !forceSaveCopy) return

        val app = getApplication<Application>()
        val treeUri = current.appPrefs.defaultSaveTreeUri?.let(Uri::parse)
        if (treeUri == null && FileUtils.needsLegacyStoragePermission(app)) {
            _events.tryEmit(UiEvent.RequestLegacyStoragePermission)
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSavingOrSharing = true) }
            val result = withContext(Dispatchers.IO) {
                saveOutputFile(currentOutput, treeUri)
            }
            _state.update { it.copy(isSavingOrSharing = false) }
            result.onSuccess { uri ->
                _state.update { s ->
                    if (s.output?.file?.absolutePath == currentOutput.file.absolutePath) {
                        s.copy(output = s.output.copy(isSaved = true))
                    } else {
                        s
                    }
                }
                val message = if (treeUri != null) {
                    str(R.string.saved_folder_success, currentOutput.outputName)
                } else {
                    str(R.string.saved_gallery_success)
                }
                _events.tryEmit(
                    UiEvent.Snackbar(
                        message = message,
                        actionLabel = str(R.string.action_open),
                        actionUri = uri,
                        actionMimeType = currentOutput.mimeType,
                    ),
                )
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: str(R.string.error_save_gallery)) }
            }
        }
    }

    fun saveToUri(destUri: Uri) {
        val currentOutput = _state.value.output ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(isSavingOrSharing = true) }
            val result = withContext(Dispatchers.IO) {
                FileUtils.writeFileToUri(app, currentOutput.file, destUri)
            }
            _state.update { it.copy(isSavingOrSharing = false) }
            result.onSuccess {
                _state.update { s ->
                    if (s.output?.file?.absolutePath == currentOutput.file.absolutePath) {
                        s.copy(output = s.output.copy(isSaved = true))
                    } else {
                        s
                    }
                }
                _events.tryEmit(
                    UiEvent.Snackbar(
                        message = str(R.string.saved_file_success, currentOutput.outputName),
                        actionLabel = str(R.string.action_open),
                        actionUri = destUri,
                        actionMimeType = currentOutput.mimeType,
                    ),
                )
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: str(R.string.error_save_file)) }
            }
        }
    }

    fun shareOutput() {
        val currentOutput = _state.value.output ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(isSavingOrSharing = true) }
            val shareResult = withContext(Dispatchers.IO) {
                runCatching {
                    // Output already lives in its own unique converted/out_<id>/<outputName> folder —
                    // zero file copy, zero collision, never prunes active URIs.
                    FileProvider.getUriForFile(
                        app,
                        "${app.packageName}.fileprovider",
                        currentOutput.file,
                    )
                }
            }
            _state.update { it.copy(isSavingOrSharing = false) }
            shareResult.onSuccess { uri ->
                _events.tryEmit(
                    UiEvent.LaunchShare(
                        uri = uri,
                        mimeType = currentOutput.mimeType,
                        title = "Share ${currentOutput.outputName}",
                    ),
                )
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: str(R.string.error_share)) }
            }
        }
    }

    private fun cancelActiveAndBumpGen(): Long {
        tickerJob?.cancel()
        tickerJob = null
        val jobId = activeJobId.get()
        if (jobId > 0L && MorfpixNative.isLoaded) {
            runCatching { MorfpixNative.cancelJob(jobId) }
        }
        activeJob?.cancel()
        activeJob = null
        return generation.incrementAndGet()
    }
}
