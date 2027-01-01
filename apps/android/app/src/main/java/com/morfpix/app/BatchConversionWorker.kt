package com.morfpix.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class BatchJobItem(
    val id: String,
    val inputName: String,
    val inputPath: String,
    val inputFormat: String,
    val outputFormatId: String,
    val mimeType: String,
    val outputName: String,
    val optionsJson: String,
    val status: BatchItemStatus = BatchItemStatus.PENDING,
    val outputPath: String? = null,
    val metaJson: String? = null,
    val error: String? = null,
    val isSaved: Boolean = false,
)

data class BatchJobManifest(
    val batchId: String,
    val items: List<BatchJobItem>,
    val autoSave: Boolean = false,
    val saveTreeUri: String? = null,
) {
    fun toJsonString(): String {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("inputName", item.inputName)
                    put("inputPath", item.inputPath)
                    put("inputFormat", item.inputFormat)
                    put("outputFormatId", item.outputFormatId)
                    put("mimeType", item.mimeType)
                    put("outputName", item.outputName)
                    put("optionsJson", item.optionsJson)
                    put("status", item.status.name)
                    put("isSaved", item.isSaved)
                    if (item.outputPath != null) put("outputPath", item.outputPath)
                    if (item.metaJson != null) put("metaJson", item.metaJson)
                    if (item.error != null) put("error", item.error)
                },
            )
        }
        return JSONObject().apply {
            put("batchId", batchId)
            put("autoSave", autoSave)
            if (saveTreeUri != null) put("saveTreeUri", saveTreeUri)
            put("items", arr)
        }.toString()
    }

    companion object {
        fun fromJson(raw: String): BatchJobManifest {
            val root = JSONObject(raw)
            val batchId = root.getString("batchId")
            val autoSave = root.optBoolean("autoSave", false)
            val saveTreeUri = root.optString("saveTreeUri").takeIf { it.isNotBlank() }
            val arr = root.getJSONArray("items")
            val list = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val statusName = o.optString("status", BatchItemStatus.PENDING.name)
                    val status = BatchItemStatus.entries.firstOrNull { it.name == statusName }
                        ?: BatchItemStatus.PENDING
                    add(
                        BatchJobItem(
                            id = o.getString("id"),
                            inputName = o.getString("inputName"),
                            inputPath = o.getString("inputPath"),
                            inputFormat = o.getString("inputFormat"),
                            outputFormatId = o.getString("outputFormatId"),
                            mimeType = o.getString("mimeType"),
                            outputName = o.getString("outputName"),
                            optionsJson = o.getString("optionsJson"),
                            status = status,
                            outputPath = o.optString("outputPath").takeIf { it.isNotBlank() },
                            metaJson = o.optString("metaJson").takeIf { it.isNotBlank() },
                            error = o.optString("error").takeIf { it.isNotBlank() },
                            isSaved = o.optBoolean("isSaved", false),
                        ),
                    )
                }
            }
            return BatchJobManifest(
                batchId = batchId,
                items = list,
                autoSave = autoSave,
                saveTreeUri = saveTreeUri,
            )
        }

        fun manifestFile(context: Context, batchId: String): File {
            val dir = FileUtils.cacheSubdir(context, "batch_jobs")
            return File(dir, "$batchId.json")
        }

        fun writeAtomic(file: File, manifest: BatchJobManifest) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(manifest.toJsonString())
            if (!tmp.renameTo(file)) {
                file.writeText(manifest.toJsonString())
                runCatching { tmp.delete() }
            }
        }

        fun readOrNull(file: File): BatchJobManifest? {
            if (!file.exists()) return null
            return runCatching { fromJson(file.readText()) }.getOrNull()
        }
    }
}

class BatchConversionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        ensureNotificationChannel()
        val notification = buildProgressNotification(
            currentIndex = 0,
            total = 1,
            currentName = "",
        )
        return wrapForegroundInfo(notification)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!MorfpixNative.isLoaded) {
            return@withContext Result.failure(
                workDataOf(KEY_ERROR to (MorfpixNative.loadError ?: "Native engine unavailable")),
            )
        }

        val manifestPath = inputData.getString(KEY_MANIFEST_PATH)
            ?: return@withContext Result.failure(workDataOf(KEY_ERROR to "Missing batch manifest"))
        val manifestFile = File(manifestPath)
        var manifest = BatchJobManifest.readOrNull(manifestFile)
            ?: return@withContext Result.failure(workDataOf(KEY_ERROR to "Batch manifest unreadable"))

        val total = manifest.items.size
        if (total == 0) return@withContext Result.success()

        ensureNotificationChannel()
        val convertedDir = FileUtils.cacheSubdir(applicationContext, "converted")
        convertedDir.mkdirs()

        var succeeded = manifest.items.count { it.status == BatchItemStatus.DONE }
        var savedCount = manifest.items.count { it.isSaved }
        var failed = manifest.items.count { it.status == BatchItemStatus.ERROR }
        val saveTreeUri = manifest.saveTreeUri?.let(Uri::parse)
        val activeJobIdRef = AtomicLong(0L)

        try {
            setForeground(
                wrapForegroundInfo(
                    buildProgressNotification(
                        currentIndex = (succeeded + failed).coerceAtMost(total),
                        total = total,
                        currentName = manifest.items.firstOrNull { it.status != BatchItemStatus.DONE }?.inputName.orEmpty(),
                    ),
                ),
            )

            for (idx in manifest.items.indices) {
                val item = manifest.items[idx]
                // Skip already-completed items when resuming after process death or reboot.
                if (item.status == BatchItemStatus.DONE && item.outputPath?.let { File(it).exists() } == true) {
                    continue
                }

                // Mark WORKING and persist so UI reflects live status.
                manifest = manifest.copy(
                    items = manifest.items.toMutableList().also { list ->
                        list[idx] = item.copy(status = BatchItemStatus.WORKING, error = null)
                    },
                )
                BatchJobManifest.writeAtomic(manifestFile, manifest)
                setForeground(
                    wrapForegroundInfo(
                        buildProgressNotification(
                            currentIndex = idx + 1,
                            total = total,
                            currentName = item.inputName,
                        ),
                    ),
                )
                setProgress(
                    workDataOf(
                        KEY_MANIFEST_PATH to manifestPath,
                        KEY_BATCH_ID to manifest.batchId,
                        KEY_CURRENT_INDEX to idx + 1,
                        KEY_TOTAL to total,
                        KEY_LAST_ITEM_ID to item.id,
                    ),
                )

                val jobId = jobIdCounter.incrementAndGet()
                activeJobIdRef.set(jobId)
                val destFile = FileUtils.allocateUniqueOutputFile(convertedDir, jobId, item.outputName)

                try {
                    val response = MorfpixNative.convertFileWithJob(
                        jobId = jobId,
                        inputPath = item.inputPath,
                        outputPath = destFile.absolutePath,
                        optionsJson = item.optionsJson,
                        baseDir = null,
                    ) ?: throw IllegalStateException("Native engine returned an empty response")

                    if (response.error != null) {
                        throw IllegalStateException(response.error)
                    }
                    val metaJson = response.resultJson
                        ?: throw IllegalStateException("Conversion metadata missing")

                    var savedOk = false
                    if (manifest.autoSave) {
                        val fmt = OutputFormat.entries.firstOrNull { it.id == item.outputFormatId }
                            ?: OutputFormat.WEBP
                        val canSave = saveTreeUri != null ||
                            (MorfpixNative.isGallerySupportedOnDevice(fmt) &&
                                !FileUtils.needsLegacyStoragePermission(applicationContext))
                        if (canSave) {
                            val saveRes = if (saveTreeUri != null) {
                                FileUtils.saveToTreeUri(
                                    applicationContext,
                                    saveTreeUri,
                                    destFile,
                                    item.outputName,
                                    item.mimeType,
                                )
                            } else {
                                FileUtils.saveToGallery(
                                    applicationContext,
                                    destFile,
                                    item.outputName,
                                    item.mimeType,
                                )
                            }
                            savedOk = saveRes.isSuccess
                            if (savedOk) savedCount += 1
                        }
                    }

                    manifest = manifest.copy(
                        items = manifest.items.toMutableList().also { list ->
                            list[idx] = item.copy(
                                status = BatchItemStatus.DONE,
                                outputPath = destFile.absolutePath,
                                metaJson = metaJson,
                                error = null,
                                isSaved = savedOk,
                            )
                        },
                    )
                    succeeded += 1
                } catch (ce: CancellationException) {
                    MorfpixNative.cancelJob(jobId)
                    deleteFileAndParent(destFile)
                    manifest = manifest.copy(
                        items = manifest.items.toMutableList().also { list ->
                            list[idx] = item.copy(status = BatchItemStatus.PENDING, error = null)
                        },
                    )
                    BatchJobManifest.writeAtomic(manifestFile, manifest)
                    throw ce
                } catch (t: Throwable) {
                    deleteFileAndParent(destFile)
                    val isCancelled = t.message == MorfpixNative.CANCELLED_ERROR_SENTINEL || isStopped
                    if (isCancelled) {
                        manifest = manifest.copy(
                            items = manifest.items.toMutableList().also { list ->
                                list[idx] = item.copy(status = BatchItemStatus.PENDING, error = null)
                            },
                        )
                        BatchJobManifest.writeAtomic(manifestFile, manifest)
                        throw CancellationException("Batch cancelled")
                    }
                    manifest = manifest.copy(
                        items = manifest.items.toMutableList().also { list ->
                            list[idx] = item.copy(
                                status = BatchItemStatus.ERROR,
                                error = t.message ?: applicationContext.getString(R.string.error_conversion_failed),
                            )
                        },
                    )
                    failed += 1
                } finally {
                    activeJobIdRef.set(0L)
                }

                BatchJobManifest.writeAtomic(manifestFile, manifest)
                setProgress(
                    workDataOf(
                        KEY_MANIFEST_PATH to manifestPath,
                        KEY_BATCH_ID to manifest.batchId,
                        KEY_CURRENT_INDEX to idx + 1,
                        KEY_TOTAL to total,
                        KEY_LAST_ITEM_ID to item.id,
                    ),
                )
            }

            postCompletionNotification(
                succeeded = succeeded,
                failed = failed,
                total = total,
                savedCount = savedCount,
            )
            Result.success(
                workDataOf(
                    KEY_MANIFEST_PATH to manifestPath,
                    KEY_BATCH_ID to manifest.batchId,
                    KEY_SUCCEEDED to succeeded,
                    KEY_FAILED to failed,
                    KEY_TOTAL to total,
                ),
            )
        } catch (ce: CancellationException) {
            val runningJob = activeJobIdRef.get()
            if (runningJob > 0L) MorfpixNative.cancelJob(runningJob)
            throw ce
        }
    }

    private fun wrapForegroundInfo(notification: Notification): ForegroundInfo {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> ForegroundInfo(
                PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ForegroundInfo(
                PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            else -> ForegroundInfo(PROGRESS_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.batch_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = applicationContext.getString(R.string.batch_notif_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildProgressNotification(
        currentIndex: Int,
        total: Int,
        currentName: String,
    ): Notification {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            applicationContext,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelPendingIntent = WorkManager.getInstance(applicationContext)
            .createCancelPendingIntent(id)

        val text = if (currentName.isNotBlank()) {
            applicationContext.getString(R.string.batch_notif_progress, currentIndex.coerceAtLeast(1), total, currentName)
        } else {
            applicationContext.getString(R.string.batch_progress, currentIndex.coerceAtLeast(1), total)
        }

        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_layers)
            .setContentTitle(applicationContext.getString(R.string.batch_notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(1), currentIndex.coerceIn(0, total.coerceAtLeast(1)), false)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.drawable.ic_close,
                applicationContext.getString(R.string.action_cancel),
                cancelPendingIntent,
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun postCompletionNotification(succeeded: Int, failed: Int, total: Int, savedCount: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            applicationContext,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when {
            failed > 0 -> applicationContext.getString(R.string.batch_notif_complete_errors, succeeded, failed)
            savedCount > 0 && savedCount == succeeded -> applicationContext.getString(
                R.string.batch_notif_complete_saved,
                savedCount,
                total,
            )
            else -> applicationContext.getString(R.string.batch_notif_complete, succeeded, total)
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(applicationContext.getString(R.string.app_name))
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(applicationContext)
                .notify(COMPLETE_NOTIFICATION_ID, notification)
        }
    }

    private fun deleteFileAndParent(file: File) {
        val parent = file.parentFile
        runCatching { file.delete() }
        if (parent != null && parent.listFiles().isNullOrEmpty()) {
            runCatching { parent.delete() }
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "morfpix_batch_conversion"
        const val CHANNEL_ID = "morfpix_batch_progress"
        const val PROGRESS_NOTIFICATION_ID = 4101
        const val COMPLETE_NOTIFICATION_ID = 4102

        const val KEY_MANIFEST_PATH = "manifest_path"
        const val KEY_BATCH_ID = "batch_id"
        const val KEY_CURRENT_INDEX = "current_index"
        const val KEY_TOTAL = "total"
        const val KEY_LAST_ITEM_ID = "last_item_id"
        const val KEY_SUCCEEDED = "succeeded"
        const val KEY_FAILED = "failed"
        const val KEY_ERROR = "error"

        private val jobIdCounter = AtomicLong(System.currentTimeMillis() * 1000L)
    }
}
