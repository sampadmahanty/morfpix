package com.morfpix.app

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private const val IO_BUFFER_SIZE = 64 * 1024
private const val CACHE_MAX_AGE_MS = 24L * 60 * 60 * 1000L
private const val CACHE_MAX_FILES = 16

object FileUtils {
    fun cacheSubdir(context: Context, name: String): File {
        return File(context.cacheDir, name).apply { mkdirs() }
    }

    fun pruneCacheDir(
        dir: File,
        maxAgeMs: Long = CACHE_MAX_AGE_MS,
        maxFiles: Int = CACHE_MAX_FILES,
        keepPaths: Set<String> = emptySet(),
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val now = System.currentTimeMillis()
        val entries = dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?: return
        var kept = 0
        entries.forEach { entry ->
            val path = entry.absolutePath
            if (keepPaths.any { it == path || it.startsWith(path + File.separator) }) {
                kept += 1
                return@forEach
            }
            if (kept >= maxFiles || (now - entry.lastModified()) > maxAgeMs) {
                runCatching { entry.deleteRecursively() }
            } else {
                kept += 1
            }
        }
    }

    fun directorySizeBytes(vararg dirs: File): Long {
        var total = 0L
        dirs.forEach { dir ->
            if (!dir.exists()) return@forEach
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                total += file.length()
            }
        }
        return total
    }

    fun clearCacheDirs(dirs: List<File>, keepPaths: Set<String> = emptySet()): Long {
        var freed = 0L
        dirs.forEach { dir ->
            if (!dir.exists()) return@forEach
            dir.listFiles()?.forEach { entry ->
                val path = entry.absolutePath
                if (keepPaths.any { it == path || it.startsWith(path + File.separator) }) {
                    return@forEach
                }
                val bytes = if (entry.isDirectory) {
                    entry.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                } else {
                    entry.length()
                }
                if (runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                    freed += bytes
                }
            }
        }
        return freed
    }

    fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    fun resolveFileSize(context: Context, uri: Uri): Long? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    cursor.getLong(0).takeIf { it > 0L }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun readClipboardImageUri(context: Context): Uri? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            if (mime.startsWith("image/") || uri.scheme == "content" || uri.scheme == "file") {
                return uri
            }
        }
        return null
    }

    fun sanitizeStem(raw: String?, fallback: String = "morfpix_image"): String {
        val base = raw
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?.trim()
            .orEmpty()
        val withoutExt = if (base.startsWith(".") && base.indexOf('.', 1) == -1) {
            ""
        } else {
            base.substringBeforeLast('.', base)
        }
        val cleaned = withoutExt
            .replace(Regex("""[^A-Za-z0-9._-]+"""), "_")
            .replace(Regex("""\.{2,}"""), "_")
            .trim('.', '_', ' ')
            .take(80)
        return cleaned.ifBlank { fallback }
    }

    fun buildOutputFileName(
        inputName: String,
        inputFormat: String,
        outputFormat: OutputFormat,
    ): String {
        val stem = sanitizeStem(inputName)
        return if (inputFormat.equals(outputFormat.id, ignoreCase = true)) {
            "$stem-compressed.${outputFormat.extension}"
        } else {
            "$stem.${outputFormat.extension}"
        }
    }

    fun buildOutputFileNameWithTemplate(
        inputName: String,
        inputFormat: String,
        outputFormat: OutputFormat,
        template: String,
        width: Int? = null,
        height: Int? = null,
        quality: Int? = null,
    ): String {
        val cleanTemplate = template.trim()
        if (cleanTemplate.isBlank() || cleanTemplate == AppPreferences.DEFAULT_FILENAME_TEMPLATE) {
            return buildOutputFileName(inputName, inputFormat, outputFormat)
        }
        val stem = sanitizeStem(inputName)
        val rendered = cleanTemplate
            .replace("{name}", stem)
            .replace("{format}", outputFormat.id)
            .replace("{w}", width?.toString().orEmpty())
            .replace("{h}", height?.toString().orEmpty())
            .replace("{q}", if (outputFormat.supportsQuality && quality != null) quality.toString() else "")
            .replace(Regex("""[^A-Za-z0-9._-]+"""), "_")
            .replace(Regex("""_{2,}"""), "_")
            .replace(Regex("""\.{2,}"""), "_")
            .trim('.', '_', '-')
            .take(80)
        val finalStem = rendered.ifBlank { stem }
        val suffix = if (
            inputFormat.equals(outputFormat.id, ignoreCase = true) &&
            finalStem.equals(stem, ignoreCase = true)
        ) {
            "-compressed"
        } else {
            ""
        }
        return "$finalStem$suffix.${outputFormat.extension}"
    }

    fun safeChildFile(dir: File, fileName: String): File {
        val safeName = fileName
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(Regex("""[^A-Za-z0-9._-]+"""), "_")
            .replace(Regex("""\.{2,}"""), "_")
            .trimStart('.')
            .ifBlank { "output.bin" }
        val target = File(dir, safeName)
        val dirCanonical = dir.canonicalPath + File.separator
        val targetCanonical = target.canonicalPath
        require(targetCanonical.startsWith(dirCanonical)) {
            "Resolved output path escapes cache directory"
        }
        return target
    }

    fun copyUriToTempFile(
        context: Context,
        uri: Uri,
        destDir: File,
        maxBytes: Long = MorfpixNative.MAX_INPUT_BYTES,
    ): File {
        destDir.mkdirs()
        val reportedSize = resolveFileSize(context, uri)
        if (reportedSize != null && reportedSize > maxBytes) {
            val mb = reportedSize / (1024.0 * 1024.0)
            val maxMb = maxBytes / (1024L * 1024L)
            throw IllegalArgumentException(
                String.format(
                    Locale.US,
                    "File is too large for mobile processing (%.1f MB; max %d MB)",
                    mb,
                    maxMb,
                ),
            )
        }

        val tempFile = File.createTempFile("in_", ".bin", destDir)
        var totalBytes = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Could not open selected file")
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        totalBytes += read
                        if (totalBytes > maxBytes) {
                            val maxMb = maxBytes / (1024L * 1024L)
                            throw IllegalArgumentException(
                                "File exceeds maximum mobile limit ($maxMb MB)",
                            )
                        }
                        dst.write(buffer, 0, read)
                    }
                    dst.flush()
                }
            }
            if (totalBytes == 0L) {
                throw IllegalArgumentException("Selected file is empty")
            }
            return tempFile
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }
    }

    fun decodeThumbnail(
        file: File,
        format: String,
        maxDim: Int = 1024,
        previewCacheDir: File,
    ): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null

        val androidBitmap = if (format != "svg" && format != "jxl") {
            decodeWithPlatform(file, maxDim)
        } else {
            null
        }
        if (androidBitmap != null) return androidBitmap

        // Fallback via morfpix-engine in-memory PNG bytes (avoids writing temp files to disk).
        if (format == "svg" || format == "jxl" || format == "avif") {
            val bound = maxDim.coerceIn(64, 1024)
            val pngBytes = runCatching {
                MorfpixNative.renderPreviewBytes(file.absolutePath, bound)
            }.getOrNull()
            if (pngBytes != null && pngBytes.isNotEmpty()) {
                val decoded = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(pngBytes))
                        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                        }
                    } else {
                        BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
                    }
                }.getOrNull()
                if (decoded != null) return decoded
            }
        }
        return null
    }

    private fun decodeWithPlatform(file: File, maxDim: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    // Hardware bitmaps stay in GPU memory for faster display & lower RAM usage.
                    decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                    val w = info.size.width
                    val h = info.size.height
                    if (w > maxDim || h > maxDim) {
                        val scale = maxDim.toFloat() / max(w, h).toFloat()
                        val targetW = (w * scale).roundToInt().coerceAtLeast(1)
                        val targetH = (h * scale).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching null

            var sampleSize = 1
            while ((srcW / sampleSize) > maxDim * 2 || (srcH / sampleSize) > maxDim * 2) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
            applyExifOrientation(file, raw)
        }.getOrNull()
    }

    private fun applyExifOrientation(file: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }

        return runCatching {
            val rotated = Bitmap.createBitmap(
                bitmap,
                0,
                0,
                bitmap.width,
                bitmap.height,
                matrix,
                true,
            )
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }.getOrDefault(bitmap)
    }

    fun needsLegacyStoragePermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return false
        return ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) != PackageManager.PERMISSION_GRANTED
    }

    fun writeFileToUri(context: Context, sourceFile: File, destUri: Uri): Result<Unit> = runCatching {
        val out = context.contentResolver.openOutputStream(destUri)
            ?: throw IllegalStateException("Could not open destination")
        out.use { dst ->
            FileInputStream(sourceFile).use { src ->
                src.copyTo(dst, IO_BUFFER_SIZE)
            }
            dst.flush()
        }
    }

    fun saveToTreeUri(
        context: Context,
        treeUri: Uri,
        sourceFile: File,
        displayName: String,
        mimeType: String,
    ): Result<Uri> = runCatching {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            mimeType,
            displayName,
        ) ?: throw IllegalStateException("Could not create file in chosen folder")
        writeFileToUri(context, sourceFile, created).getOrElse { err ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, created) }
            throw err
        }
        created
    }

    fun saveToGallery(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
    ): Result<Uri> = runCatching {
        if (needsLegacyStoragePermission(context)) {
            throw SecurityException("Storage permission is required to save on Android 8–9.")
        }
        val resolver = context.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.SIZE, sourceFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/morfpix",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Could not create gallery entry")
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("Could not open gallery output stream")
            out.use { dst ->
                FileInputStream(sourceFile).use { src ->
                    src.copyTo(dst, IO_BUFFER_SIZE)
                }
                dst.flush()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, publish, null, null)
            }
            uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /**
     * Allocates a unique subdirectory inside `convertedDir` so the file keeps its exact
     * clean display name (no prefix, no collision, zero copy needed when sharing).
     */
    fun allocateUniqueOutputFile(convertedDir: File, jobId: Long, outputName: String): File {
        val jobDir = File(convertedDir, "out_$jobId").apply { mkdirs() }
        return safeChildFile(jobDir, outputName)
    }

    fun calculatePredictedDimensions(
        origW: Int,
        origH: Int,
        targetW: Int?,
        targetH: Int?,
    ): Pair<Int, Int>? {
        if (origW <= 0 || origH <= 0) return null
        if (targetW == null && targetH == null) return origW to origH
        if ((targetW != null && targetW <= 0) || (targetH != null && targetH <= 0)) return null
        return when {
            targetW != null && targetH == null -> {
                val h = ((origH.toDouble() * targetW.toDouble()) / origW.toDouble())
                    .roundToInt()
                    .coerceAtLeast(1)
                targetW to h
            }
            targetW == null && targetH != null -> {
                val w = ((origW.toDouble() * targetH.toDouble()) / origH.toDouble())
                    .roundToInt()
                    .coerceAtLeast(1)
                w to targetH
            }
            else -> {
                val bw = targetW!!
                val bh = targetH!!
                val scale = minOf(bw.toDouble() / origW.toDouble(), bh.toDouble() / origH.toDouble())
                val w = (origW.toDouble() * scale).roundToInt().coerceIn(1, bw)
                val h = (origH.toDouble() * scale).roundToInt().coerceIn(1, bh)
                w to h
            }
        }
    }

    fun isUpscaling(origW: Int, origH: Int, predictedW: Int, predictedH: Int): Boolean {
        return predictedW > origW || predictedH > origH
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }
}
