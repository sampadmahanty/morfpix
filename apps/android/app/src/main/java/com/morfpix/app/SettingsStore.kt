package com.morfpix.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ThemeMode(val id: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    AMOLED("amoled", "AMOLED"),
}

data class CustomPreset(
    val id: String,
    val name: String,
    val options: EncodeOptions,
)

data class AppPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val autoConvertOnImport: Boolean = false,
    val autoSaveBatch: Boolean = false,
    val showProByDefault: Boolean = false,
    val defaultSaveTreeUri: String? = null,
    val filenameTemplate: String = DEFAULT_FILENAME_TEMPLATE,
    val previewViewMode: Int = 2,
) {
    companion object {
        const val DEFAULT_FILENAME_TEMPLATE = "{name}"
    }
}

data class SavedDefaults(
    val options: EncodeOptions = EncodeOptions(),
    val preset: QuickPreset? = QuickPreset.SMALLER,
    val appPrefs: AppPreferences = AppPreferences(),
    val customPresets: List<CustomPreset> = emptyList(),
)

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("morfpix_defaults", Context.MODE_PRIVATE)

    suspend fun loadAsync(): SavedDefaults = withContext(Dispatchers.IO) { load() }

    fun load(): SavedDefaults {
        val fmtId = prefs.getString(KEY_FORMAT, OutputFormat.WEBP.id)
        val format = OutputFormat.entries.firstOrNull { it.id == fmtId } ?: OutputFormat.WEBP
        val speedVal = prefs.getInt(KEY_AVIF_SPEED, AvifSpeedPreset.BALANCED.speed).coerceIn(1, 10)
        val depthId = prefs.getString(KEY_AVIF_BIT_DEPTH, AvifBitDepthOption.EIGHT.id)
        val avifBitDepth = AvifBitDepthOption.entries.firstOrNull { it.id == depthId }
            ?: AvifBitDepthOption.EIGHT
        val colorId = prefs.getString(KEY_AVIF_COLOR_MODEL, AvifColorModelOption.YCBCR.id)
        val avifColorModel = AvifColorModelOption.entries.firstOrNull { it.id == colorId }
            ?: AvifColorModelOption.YCBCR
        val alphaModeId = prefs.getString(KEY_AVIF_ALPHA_MODE, AvifAlphaModeOption.CLEAN.id)
        val avifAlphaMode = AvifAlphaModeOption.entries.firstOrNull { it.id == alphaModeId }
            ?: AvifAlphaModeOption.CLEAN
        val avifAlphaQuality = prefs.getInt(KEY_AVIF_ALPHA_QUALITY, -1).takeIf { it in 1..100 }
        val subId = prefs.getString(KEY_JPEG_SUBSAMPLING, JpegSubsamplingOption.AUTO.id)
        val jpegSubsampling = JpegSubsamplingOption.entries.firstOrNull { it.id == subId }
            ?: JpegSubsamplingOption.AUTO
        val filterId = prefs.getString(KEY_RESIZE_FILTER, ResizeFilterOption.LANCZOS3.id)
        val resizeFilter = ResizeFilterOption.entries.firstOrNull { it.id == filterId }
            ?: ResizeFilterOption.LANCZOS3
        val gifRepeatId = prefs.getString(KEY_GIF_REPEAT_MODE, GifRepeatMode.INFINITE.id)
        val gifRepeatMode = GifRepeatMode.entries.firstOrNull { it.id == gifRepeatId }
            ?: GifRepeatMode.INFINITE
        val bmpBppId = prefs.getString(KEY_BMP_BPP, BmpBppOption.AUTO.id)
        val bmpBpp = BmpBppOption.entries.firstOrNull { it.id == bmpBppId } ?: BmpBppOption.AUTO

        // Distinguish first launch (key absent → SMALLER) from explicitly cleared custom ("" → null).
        val preset = if (!prefs.contains(KEY_PRESET)) {
            QuickPreset.SMALLER
        } else {
            val rawPreset = prefs.getString(KEY_PRESET, "").orEmpty()
            QuickPreset.entries.firstOrNull { it.name == rawPreset }
        }

        val options = EncodeOptions(
            format = format,
            quality = prefs.getInt(KEY_QUALITY, 78).coerceIn(1, 100),
            optimizePng = prefs.getBoolean(KEY_PNG_OPTIMIZE, true),
            pngLevel = prefs.getInt(KEY_PNG_LEVEL, 2).coerceIn(0, 6),
            pngInterlace = prefs.getBoolean(KEY_PNG_INTERLACE, false),
            webpLossless = prefs.getBoolean(KEY_WEBP_LOSSLESS, false),
            webpMethod = prefs.getInt(KEY_WEBP_METHOD, 4).coerceIn(0, 6),
            webpExact = prefs.getBoolean(KEY_WEBP_EXACT, false),
            jpegProgressive = prefs.getBoolean(KEY_JPEG_PROGRESSIVE, true),
            jpegSubsampling = jpegSubsampling,
            jpegSmoothing = prefs.getInt(KEY_JPEG_SMOOTHING, 0).coerceIn(0, 100),
            avifSpeed = speedVal,
            avifBitDepth = avifBitDepth,
            avifColorModel = avifColorModel,
            avifAlphaMode = avifAlphaMode,
            avifAlphaQuality = avifAlphaQuality,
            jxlEffort = prefs.getInt(KEY_JXL_EFFORT, 4).coerceIn(1, 9),
            gifSpeed = prefs.getInt(KEY_GIF_SPEED, 10).coerceIn(1, 30),
            gifRepeatMode = gifRepeatMode,
            gifRepeatCount = prefs.getInt(KEY_GIF_REPEAT_COUNT, 3).coerceIn(1, 65535),
            bmpBpp = bmpBpp,
            threads = prefs.getInt(KEY_THREADS, 2).coerceIn(1, 4),
            svgScale = prefs.getFloat(KEY_SVG_SCALE, 2f).coerceIn(1f, 4f),
            resizeFilter = resizeFilter,
            preserveExif = prefs.getBoolean(KEY_PRESERVE_EXIF, false),
        )

        val themeId = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.id)
        val themeMode = ThemeMode.entries.firstOrNull { it.id == themeId } ?: ThemeMode.SYSTEM
        val appPrefs = AppPreferences(
            themeMode = themeMode,
            dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, true),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
            autoConvertOnImport = prefs.getBoolean(KEY_AUTO_CONVERT, false),
            autoSaveBatch = prefs.getBoolean(KEY_AUTO_SAVE_BATCH, false),
            showProByDefault = prefs.getBoolean(KEY_SHOW_PRO, false),
            defaultSaveTreeUri = prefs.getString(KEY_SAVE_TREE_URI, null)?.takeIf { it.isNotBlank() },
            filenameTemplate = prefs.getString(
                KEY_FILENAME_TEMPLATE,
                AppPreferences.DEFAULT_FILENAME_TEMPLATE,
            ).orEmpty().ifBlank { AppPreferences.DEFAULT_FILENAME_TEMPLATE },
            previewViewMode = prefs.getInt(KEY_VIEW_MODE, 2).coerceIn(0, 2),
        )

        val customPresets = loadCustomPresets(prefs.getString(KEY_CUSTOM_PRESETS, null))
        return SavedDefaults(options, preset, appPrefs, customPresets)
    }

    fun saveOptions(options: EncodeOptions, preset: QuickPreset?) {
        prefs.edit()
            .putString(KEY_FORMAT, options.format.id)
            .putInt(KEY_QUALITY, options.quality.coerceIn(1, 100))
            .putBoolean(KEY_PNG_OPTIMIZE, options.optimizePng)
            .putInt(KEY_PNG_LEVEL, options.pngLevel.coerceIn(0, 6))
            .putBoolean(KEY_PNG_INTERLACE, options.pngInterlace)
            .putBoolean(KEY_WEBP_LOSSLESS, options.webpLossless)
            .putInt(KEY_WEBP_METHOD, options.webpMethod.coerceIn(0, 6))
            .putBoolean(KEY_WEBP_EXACT, options.webpExact)
            .putBoolean(KEY_JPEG_PROGRESSIVE, options.jpegProgressive)
            .putString(KEY_JPEG_SUBSAMPLING, options.jpegSubsampling.id)
            .putInt(KEY_JPEG_SMOOTHING, options.jpegSmoothing.coerceIn(0, 100))
            .putInt(KEY_AVIF_SPEED, options.avifSpeed.coerceIn(1, 10))
            .putString(KEY_AVIF_BIT_DEPTH, options.avifBitDepth.id)
            .putString(KEY_AVIF_COLOR_MODEL, options.avifColorModel.id)
            .putString(KEY_AVIF_ALPHA_MODE, options.avifAlphaMode.id)
            .putInt(KEY_AVIF_ALPHA_QUALITY, options.avifAlphaQuality ?: -1)
            .putInt(KEY_JXL_EFFORT, options.jxlEffort.coerceIn(1, 9))
            .putInt(KEY_GIF_SPEED, options.gifSpeed.coerceIn(1, 30))
            .putString(KEY_GIF_REPEAT_MODE, options.gifRepeatMode.id)
            .putInt(KEY_GIF_REPEAT_COUNT, options.gifRepeatCount.coerceIn(1, 65535))
            .putString(KEY_BMP_BPP, options.bmpBpp.id)
            .putInt(KEY_THREADS, options.threads.coerceIn(1, 4))
            .putFloat(KEY_SVG_SCALE, options.svgScale.coerceIn(1f, 4f))
            .putString(KEY_RESIZE_FILTER, options.resizeFilter.id)
            .putBoolean(KEY_PRESERVE_EXIF, options.preserveExif)
            .putString(KEY_PRESET, preset?.name.orEmpty())
            .apply()
    }

    fun saveAppPreferences(appPrefs: AppPreferences) {
        prefs.edit()
            .putString(KEY_THEME_MODE, appPrefs.themeMode.id)
            .putBoolean(KEY_DYNAMIC_COLOR, appPrefs.dynamicColor)
            .putBoolean(KEY_HAPTICS, appPrefs.hapticsEnabled)
            .putBoolean(KEY_AUTO_CONVERT, appPrefs.autoConvertOnImport)
            .putBoolean(KEY_AUTO_SAVE_BATCH, appPrefs.autoSaveBatch)
            .putBoolean(KEY_SHOW_PRO, appPrefs.showProByDefault)
            .putString(KEY_SAVE_TREE_URI, appPrefs.defaultSaveTreeUri.orEmpty())
            .putString(
                KEY_FILENAME_TEMPLATE,
                appPrefs.filenameTemplate.ifBlank { AppPreferences.DEFAULT_FILENAME_TEMPLATE },
            )
            .putInt(KEY_VIEW_MODE, appPrefs.previewViewMode.coerceIn(0, 2))
            .apply()
    }

    fun saveCustomPresets(presets: List<CustomPreset>) {
        prefs.edit()
            .putString(KEY_CUSTOM_PRESETS, serializeCustomPresets(presets))
            .apply()
    }

    private fun serializeCustomPresets(presets: List<CustomPreset>): String {
        val arr = JSONArray()
        presets.forEach { preset ->
            val o = preset.options
            arr.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("format", o.format.id)
                    put("quality", o.quality)
                    put("png_optimize", o.optimizePng)
                    put("png_level", o.pngLevel)
                    put("png_interlace", o.pngInterlace)
                    put("webp_lossless", o.webpLossless)
                    put("webp_method", o.webpMethod)
                    put("webp_exact", o.webpExact)
                    put("jpeg_progressive", o.jpegProgressive)
                    put("jpeg_subsampling", o.jpegSubsampling.id)
                    put("jpeg_smoothing", o.jpegSmoothing)
                    put("avif_speed", o.avifSpeed)
                    put("avif_bit_depth", o.avifBitDepth.id)
                    put("avif_color_model", o.avifColorModel.id)
                    put("avif_alpha_mode", o.avifAlphaMode.id)
                    if (o.avifAlphaQuality != null) put("avif_alpha_quality", o.avifAlphaQuality)
                    put("jxl_effort", o.jxlEffort)
                    put("gif_speed", o.gifSpeed)
                    put("gif_repeat_mode", o.gifRepeatMode.id)
                    put("gif_repeat_count", o.gifRepeatCount)
                    put("bmp_bpp", o.bmpBpp.id)
                    put("svg_scale", o.svgScale.toDouble())
                    put("resize_filter", o.resizeFilter.id)
                    put("preserve_exif", o.preserveExif)
                    if (o.width != null) put("width", o.width)
                    if (o.height != null) put("height", o.height)
                },
            )
        }
        return arr.toString()
    }

    private fun loadCustomPresets(raw: String?): List<CustomPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fmt = OutputFormat.entries.firstOrNull { it.id == obj.optString("format") }
                        ?: OutputFormat.WEBP
                    val name = obj.optString("name").trim().take(28)
                    if (name.isEmpty()) continue
                    val opts = EncodeOptions(
                        format = fmt,
                        quality = obj.optInt("quality", 78).coerceIn(1, 100),
                        optimizePng = obj.optBoolean("png_optimize", true),
                        pngLevel = obj.optInt("png_level", 2).coerceIn(0, 6),
                        pngInterlace = obj.optBoolean("png_interlace", false),
                        webpLossless = obj.optBoolean("webp_lossless", false),
                        webpMethod = obj.optInt("webp_method", 4).coerceIn(0, 6),
                        webpExact = obj.optBoolean("webp_exact", false),
                        jpegProgressive = obj.optBoolean("jpeg_progressive", true),
                        jpegSubsampling = JpegSubsamplingOption.entries.firstOrNull {
                            it.id == obj.optString("jpeg_subsampling")
                        } ?: JpegSubsamplingOption.AUTO,
                        jpegSmoothing = obj.optInt("jpeg_smoothing", 0).coerceIn(0, 100),
                        avifSpeed = obj.optInt("avif_speed", 6).coerceIn(1, 10),
                        avifBitDepth = AvifBitDepthOption.entries.firstOrNull {
                            it.id == obj.optString("avif_bit_depth")
                        } ?: AvifBitDepthOption.AUTO,
                        avifColorModel = AvifColorModelOption.entries.firstOrNull {
                            it.id == obj.optString("avif_color_model")
                        } ?: AvifColorModelOption.YCBCR,
                        avifAlphaMode = AvifAlphaModeOption.entries.firstOrNull {
                            it.id == obj.optString("avif_alpha_mode")
                        } ?: AvifAlphaModeOption.CLEAN,
                        avifAlphaQuality = if (obj.has("avif_alpha_quality")) {
                            obj.optInt("avif_alpha_quality").takeIf { it in 1..100 }
                        } else {
                            null
                        },
                        jxlEffort = obj.optInt("jxl_effort", 4).coerceIn(1, 9),
                        gifSpeed = obj.optInt("gif_speed", 10).coerceIn(1, 30),
                        gifRepeatMode = GifRepeatMode.entries.firstOrNull {
                            it.id == obj.optString("gif_repeat_mode")
                        } ?: GifRepeatMode.INFINITE,
                        gifRepeatCount = obj.optInt("gif_repeat_count", 3).coerceIn(1, 65535),
                        bmpBpp = BmpBppOption.entries.firstOrNull {
                            it.id == obj.optString("bmp_bpp")
                        } ?: BmpBppOption.AUTO,
                        svgScale = obj.optDouble("svg_scale", 2.0).toFloat().coerceIn(1f, 4f),
                        resizeFilter = ResizeFilterOption.entries.firstOrNull {
                            it.id == obj.optString("resize_filter")
                        } ?: ResizeFilterOption.LANCZOS3,
                        preserveExif = obj.optBoolean("preserve_exif", false),
                        width = if (obj.has("width")) obj.optInt("width").takeIf { it > 0 } else null,
                        height = if (obj.has("height")) obj.optInt("height").takeIf { it > 0 } else null,
                    )
                    add(
                        CustomPreset(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            name = name,
                            options = opts,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_FORMAT = "last_format"
        const val KEY_QUALITY = "last_quality"
        const val KEY_PNG_OPTIMIZE = "last_png_optimize"
        const val KEY_PNG_LEVEL = "last_png_level"
        const val KEY_PNG_INTERLACE = "last_png_interlace"
        const val KEY_WEBP_LOSSLESS = "last_webp_lossless"
        const val KEY_WEBP_METHOD = "last_webp_method"
        const val KEY_WEBP_EXACT = "last_webp_exact"
        const val KEY_JPEG_PROGRESSIVE = "last_jpeg_progressive"
        const val KEY_JPEG_SUBSAMPLING = "last_jpeg_subsampling"
        const val KEY_JPEG_SMOOTHING = "last_jpeg_smoothing"
        const val KEY_AVIF_SPEED = "last_avif_speed"
        const val KEY_AVIF_BIT_DEPTH = "last_avif_bit_depth"
        const val KEY_AVIF_COLOR_MODEL = "last_avif_color_model"
        const val KEY_AVIF_ALPHA_MODE = "last_avif_alpha_mode"
        const val KEY_AVIF_ALPHA_QUALITY = "last_avif_alpha_quality"
        const val KEY_JXL_EFFORT = "last_jxl_effort"
        const val KEY_GIF_SPEED = "last_gif_speed"
        const val KEY_GIF_REPEAT_MODE = "last_gif_repeat_mode"
        const val KEY_GIF_REPEAT_COUNT = "last_gif_repeat_count"
        const val KEY_BMP_BPP = "last_bmp_bpp"
        const val KEY_THREADS = "last_threads"
        const val KEY_SVG_SCALE = "last_svg_scale"
        const val KEY_RESIZE_FILTER = "last_resize_filter"
        const val KEY_PRESERVE_EXIF = "last_preserve_exif"
        const val KEY_PRESET = "last_preset"
        const val KEY_THEME_MODE = "pref_theme_mode"
        const val KEY_DYNAMIC_COLOR = "pref_dynamic_color"
        const val KEY_HAPTICS = "pref_haptics"
        const val KEY_AUTO_CONVERT = "pref_auto_convert"
        const val KEY_AUTO_SAVE_BATCH = "pref_auto_save_batch"
        const val KEY_SHOW_PRO = "pref_show_pro"
        const val KEY_SAVE_TREE_URI = "pref_save_tree_uri"
        const val KEY_FILENAME_TEMPLATE = "pref_filename_template"
        const val KEY_VIEW_MODE = "pref_view_mode"
        const val KEY_CUSTOM_PRESETS = "custom_presets_json"
    }
}
