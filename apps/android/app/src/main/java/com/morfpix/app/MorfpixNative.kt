package com.morfpix.app

import org.json.JSONObject

/**
 * Raw JNI response constructed by `crates/android-ffi`.
 * Constructor signature must match `RESPONSE_CTOR_SIG` in `crates/android-ffi/src/lib.rs`.
 */
class ConvertResponse(
    val bytes: ByteArray?,
    val resultJson: String?,
    val error: String?,
)

enum class OutputFormat(
    val id: String,
    val label: String,
    val extension: String,
    val mimeType: String,
    val supportsQuality: Boolean,
    val badge: String? = null,
    val gallerySupported: Boolean = false,
) {
    WEBP("webp", "WebP", "webp", "image/webp", true, gallerySupported = true),
    JPEG("jpeg", "JPEG", "jpg", "image/jpeg", true, gallerySupported = true),
    PNG("png", "PNG", "png", "image/png", false, badge = "Lossless", gallerySupported = true),
    AVIF("avif", "AVIF", "avif", "image/avif", true, badge = "CPU", gallerySupported = true),
    JXL("jxl", "JXL", "jxl", "image/jxl", false, badge = "Lossless"),
    GIF("gif", "GIF", "gif", "image/gif", false),
    BMP("bmp", "BMP", "bmp", "image/bmp", false),
}

enum class AvifSpeedPreset(val speed: Int, val label: String) {
    FAST(8, "Fast"),
    BALANCED(6, "Balanced"),
    SMALLEST(4, "Smallest"),
}

enum class AvifBitDepthOption(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    EIGHT("8", "8-bit"),
    TEN("10", "10-bit"),
}

enum class AvifColorModelOption(val id: String, val label: String) {
    YCBCR("ycbcr", "YCbCr"),
    RGB("rgb", "RGB"),
}

enum class AvifAlphaModeOption(val id: String, val label: String) {
    CLEAN("clean", "Clean"),
    DIRTY("dirty", "Dirty"),
}

enum class JpegSubsamplingOption(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    S420("420", "4:2:0"),
    S422("422", "4:2:2"),
    S440("440", "4:4:0"),
    S444("444", "4:4:4"),
}

enum class ResizeFilterOption(val id: String, val label: String) {
    LANCZOS3("lanczos3", "Lanczos3"),
    CATMULL_ROM("catmullrom", "Catmull-Rom"),
    TRIANGLE("triangle", "Bilinear"),
    NEAREST("nearest", "Nearest"),
    GAUSSIAN("gaussian", "Gaussian"),
}

enum class GifRepeatMode(val id: String, val label: String) {
    INFINITE("infinite", "Infinite"),
    NONE("none", "Once"),
    FINITE("finite", "Custom"),
}

enum class BmpBppOption(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    BPP8("8", "8-bit"),
    BPP24("24", "24-bit"),
    BPP32("32", "32-bit"),
}

data class InspectInfo(
    val format: String,
    val width: Int?,
    val height: Int?,
    val animated: Boolean,
    val sizeBytes: Long,
    val error: String?,
) {
    companion object {
        fun fromJson(raw: String?): InspectInfo {
            if (raw.isNullOrBlank()) {
                return InspectInfo("unknown", null, null, false, 0L, "Failed to inspect file")
            }
            return runCatching {
                val json = JSONObject(raw)
                val w = if (json.has("width") && !json.isNull("width")) json.optInt("width") else null
                val h = if (json.has("height") && !json.isNull("height")) json.optInt("height") else null
                val err = if (json.has("error") && !json.isNull("error")) json.optString("error") else null
                InspectInfo(
                    format = json.optString("format", "unknown"),
                    width = w?.takeIf { it > 0 },
                    height = h?.takeIf { it > 0 },
                    animated = json.optBoolean("animated", false),
                    sizeBytes = json.optLong("size_bytes", 0L),
                    error = err?.takeIf { it.isNotBlank() },
                )
            }.getOrElse {
                InspectInfo("unknown", null, null, false, 0L, "Malformed inspection response")
            }
        }
    }
}

data class ConversionMeta(
    val inputFormat: String,
    val outputFormat: String,
    val width: Int,
    val height: Int,
    val inputSizeBytes: Long,
    val outputSizeBytes: Long,
    val savedBytes: Long,
    val savedPercent: Double,
    val durationMs: Long,
) {
    companion object {
        fun fromJson(raw: String): ConversionMeta {
            val json = JSONObject(raw)
            return ConversionMeta(
                inputFormat = json.optString("input_format", "unknown"),
                outputFormat = json.optString("output_format", "unknown"),
                width = json.optInt("width", 0),
                height = json.optInt("height", 0),
                inputSizeBytes = json.optLong("input_size_bytes", 0L),
                outputSizeBytes = json.optLong("output_size_bytes", 0L),
                savedBytes = json.optLong("saved_bytes", 0L),
                savedPercent = json.optDouble("saved_percent", 0.0),
                durationMs = json.optLong("duration_ms", 0L),
            )
        }
    }
}

data class EncodeOptions(
    val format: OutputFormat = OutputFormat.WEBP,
    val quality: Int = 78,
    val optimizePng: Boolean = true,
    val pngLevel: Int = 2,
    val pngInterlace: Boolean = false,
    val webpLossless: Boolean = false,
    val webpMethod: Int = 4,
    val webpExact: Boolean = false,
    val jpegProgressive: Boolean = true,
    val jpegSubsampling: JpegSubsamplingOption = JpegSubsamplingOption.AUTO,
    val jpegSmoothing: Int = 0,
    val avifSpeed: Int = AvifSpeedPreset.BALANCED.speed,
    val avifBitDepth: AvifBitDepthOption = AvifBitDepthOption.EIGHT,
    val avifColorModel: AvifColorModelOption = AvifColorModelOption.YCBCR,
    val avifAlphaMode: AvifAlphaModeOption = AvifAlphaModeOption.CLEAN,
    val avifAlphaQuality: Int? = null,
    val jxlEffort: Int = 4,
    val gifSpeed: Int = 10,
    val gifRepeatMode: GifRepeatMode = GifRepeatMode.INFINITE,
    val gifRepeatCount: Int = 3,
    val bmpBpp: BmpBppOption = BmpBppOption.AUTO,
    val threads: Int = 2,
    val svgScale: Float = 2f,
    val width: Int? = null,
    val height: Int? = null,
    val resizeFilter: ResizeFilterOption = ResizeFilterOption.LANCZOS3,
    val preserveExif: Boolean = false,
) {
    /** True when any non-default advanced/pro codec or resampling flag is active. */
    val hasProOverrides: Boolean
        get() = resizeFilter != ResizeFilterOption.LANCZOS3 ||
            when (format) {
                OutputFormat.WEBP -> webpMethod != 4 || (webpExact && !webpLossless)
                OutputFormat.PNG -> pngInterlace
                OutputFormat.JPEG -> jpegSmoothing > 0 ||
                    jpegSubsampling == JpegSubsamplingOption.S422 ||
                    jpegSubsampling == JpegSubsamplingOption.S440
                OutputFormat.AVIF -> avifColorModel != AvifColorModelOption.YCBCR ||
                    avifAlphaMode != AvifAlphaModeOption.CLEAN ||
                    avifAlphaQuality != null ||
                    avifSpeed !in listOf(4, 6, 8)
                OutputFormat.JXL -> jxlEffort != 4
                OutputFormat.GIF -> gifSpeed != 10 || gifRepeatMode != GifRepeatMode.INFINITE
                OutputFormat.BMP -> bmpBpp != BmpBppOption.AUTO
            }

    fun avifSpeedPresetOrNull(): AvifSpeedPreset? =
        AvifSpeedPreset.entries.firstOrNull { it.speed == avifSpeed }

    fun shortSummary(): String = when (format) {
        OutputFormat.PNG -> if (optimizePng) "PNG L$pngLevel" else "PNG"
        OutputFormat.JXL -> "JXL E$jxlEffort"
        OutputFormat.GIF -> "GIF S$gifSpeed"
        OutputFormat.BMP -> if (bmpBpp == BmpBppOption.AUTO) "BMP" else "BMP ${bmpBpp.label}"
        OutputFormat.WEBP -> if (webpLossless) "WebP Lossless" else "WebP $quality"
        OutputFormat.JPEG -> "JPEG $quality"
        OutputFormat.AVIF -> "AVIF $quality"
    }
}

object MorfpixNative {
    const val MAX_INPUT_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_DIMENSION: Int = 16_384
    const val MAX_WEBP_DIMENSION: Int = 16_383
    const val CANCELLED_ERROR_SENTINEL: String = "Conversion cancelled"

    fun maxDimensionFor(format: OutputFormat): Int =
        if (format == OutputFormat.WEBP) MAX_WEBP_DIMENSION else MAX_DIMENSION

    /** AVIF MediaStore/Gallery support requires Android 12 (API 31+). */
    fun isGallerySupportedOnDevice(format: OutputFormat, sdkInt: Int = android.os.Build.VERSION.SDK_INT): Boolean =
        when (format) {
            OutputFormat.AVIF -> sdkInt >= android.os.Build.VERSION_CODES.S
            else -> format.gallerySupported
        }

    private val loadResult: Result<Unit> = runCatching {
        System.loadLibrary("morfpix_android")
    }

    val isLoaded: Boolean
        get() = loadResult.isSuccess

    val loadError: String?
        get() = loadResult.exceptionOrNull()?.let { it.message ?: it::class.java.simpleName }

    fun safeVersion(): String {
        if (!isLoaded) return "unavailable"
        return runCatching { version() }.getOrNull().takeUnless { it.isNullOrBlank() } ?: "unknown"
    }

    private external fun version(): String?

    external fun inspectPath(inputPath: String): String?

    external fun renderPreviewBytes(
        inputPath: String,
        maxDim: Int,
    ): ByteArray?

    external fun renderPreviewFile(
        inputPath: String,
        outputPath: String,
        maxDim: Int,
    ): Boolean

    external fun cancelJob(jobId: Long)

    external fun convertFileWithJob(
        jobId: Long,
        inputPath: String,
        outputPath: String,
        optionsJson: String,
        baseDir: String?,
    ): ConvertResponse?

    external fun convertFile(
        inputPath: String,
        outputPath: String,
        optionsJson: String,
        baseDir: String?,
    ): ConvertResponse?

    external fun detectFormat(input: ByteArray): String?

    external fun getDimensions(input: ByteArray): IntArray?

    external fun convert(
        input: ByteArray,
        optionsJson: String,
        baseDir: String?,
    ): ConvertResponse?

    /**
     * Pure-Kotlin JSON serializer for engine options so JVM unit tests run without
     * Android `org.json` stubs.
     */
    fun buildOptionsJson(options: EncodeOptions, isSvg: Boolean): String {
        val threads = options.threads.coerceIn(1, 8)
        val parts = mutableListOf<String>()
        parts += "\"format\":\"${options.format.id}\""
        if (options.preserveExif) {
            parts += "\"preserve_exif\":true"
        }
        if (options.format.supportsQuality) {
            parts += "\"quality\":${options.quality.coerceIn(1, 100)}"
        }

        when (options.format) {
            OutputFormat.PNG -> {
                parts += "\"png\":{\"optimize\":${options.optimizePng},\"level\":${options.pngLevel.coerceIn(0, 6)},\"interlace\":${options.pngInterlace}}"
            }
            OutputFormat.WEBP -> {
                val exact = if (options.webpLossless) true else options.webpExact
                parts += "\"webp\":{\"lossless\":${options.webpLossless},\"method\":${options.webpMethod.coerceIn(0, 6)},\"exact\":$exact}"
            }
            OutputFormat.JPEG -> {
                parts += "\"jpeg\":{\"progressive\":${options.jpegProgressive},\"subsampling\":\"${options.jpegSubsampling.id}\",\"smoothing\":${options.jpegSmoothing.coerceIn(0, 100)}}"
            }
            OutputFormat.AVIF -> {
                val avifFields = mutableListOf(
                    "\"speed\":${options.avifSpeed.coerceIn(1, 10)}",
                    "\"bit_depth\":\"${options.avifBitDepth.id}\"",
                    "\"color_model\":\"${options.avifColorModel.id}\"",
                    "\"alpha_mode\":\"${options.avifAlphaMode.id}\"",
                    "\"threads\":$threads",
                )
                options.avifAlphaQuality?.let { aq ->
                    avifFields += "\"alpha_quality\":${aq.coerceIn(1, 100)}"
                }
                parts += "\"avif\":{${avifFields.joinToString(",")}}"
            }
            OutputFormat.JXL -> {
                parts += "\"jxl\":{\"effort\":${options.jxlEffort.coerceIn(1, 9)},\"threads\":$threads}"
            }
            OutputFormat.GIF -> {
                val repeatJson = when (options.gifRepeatMode) {
                    GifRepeatMode.INFINITE -> "\"infinite\""
                    GifRepeatMode.NONE -> "null"
                    GifRepeatMode.FINITE -> "{\"finite\":${options.gifRepeatCount.coerceIn(1, 65535)}}"
                }
                parts += "\"gif\":{\"speed\":${options.gifSpeed.coerceIn(1, 30)},\"repeat\":$repeatJson}"
            }
            OutputFormat.BMP -> {
                parts += "\"bmp\":{\"bpp\":\"${options.bmpBpp.id}\"}"
            }
        }

        if (isSvg && options.width == null && options.height == null && options.svgScale != 1.0f) {
            parts += "\"svg\":{\"scale\":${options.svgScale.toDouble()}}"
        }

        if (options.width != null || options.height != null) {
            val resizeFields = mutableListOf<String>()
            options.width?.let { resizeFields += "\"width\":$it" }
            options.height?.let { resizeFields += "\"height\":$it" }
            resizeFields += "\"filter\":\"${options.resizeFilter.id}\""
            parts += "\"resize\":{${resizeFields.joinToString(",")}}"
        }

        return "{${parts.joinToString(",")}}"
    }
}
