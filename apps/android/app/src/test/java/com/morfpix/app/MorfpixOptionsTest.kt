package com.morfpix.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MorfpixOptionsTest {
    @Test
    fun savedDefaults_alignWithSmallerPreset() {
        val defaults = SavedDefaults()
        assertEquals(QuickPreset.SMALLER, defaults.preset)
        assertEquals(OutputFormat.WEBP, defaults.options.format)
        assertEquals(78, defaults.options.quality)
        assertEquals(AvifBitDepthOption.EIGHT, defaults.options.avifBitDepth)
    }

    @Test
    fun avifGallerySupport_requiresAndroid12() {
        assertFalse(MorfpixNative.isGallerySupportedOnDevice(OutputFormat.AVIF, sdkInt = 30))
        assertTrue(MorfpixNative.isGallerySupportedOnDevice(OutputFormat.AVIF, sdkInt = 31))
        assertTrue(MorfpixNative.isGallerySupportedOnDevice(OutputFormat.WEBP, sdkInt = 26))
        assertFalse(MorfpixNative.isGallerySupportedOnDevice(OutputFormat.JXL, sdkInt = 35))
    }

    @Test
    fun maxDimensionFor_enforcesWebpLimit() {
        assertEquals(16_383, MorfpixNative.maxDimensionFor(OutputFormat.WEBP))
        assertEquals(16_384, MorfpixNative.maxDimensionFor(OutputFormat.JPEG))
        assertEquals(16_384, MorfpixNative.maxDimensionFor(OutputFormat.PNG))
        assertEquals(16_384, MorfpixNative.maxDimensionFor(OutputFormat.AVIF))
    }

    @Test
    fun buildOptionsJson_serializesAllCodecsAndProOptions() {
        val avifJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(
                format = OutputFormat.AVIF,
                quality = 65,
                avifSpeed = 3,
                avifBitDepth = AvifBitDepthOption.TEN,
                avifColorModel = AvifColorModelOption.RGB,
                avifAlphaMode = AvifAlphaModeOption.DIRTY,
                avifAlphaQuality = 90,
                threads = 4,
                width = 1280,
                resizeFilter = ResizeFilterOption.NEAREST,
            ),
            isSvg = false,
        )
        assertTrue(avifJson.contains("\"format\":\"avif\""))
        assertTrue(avifJson.contains("\"speed\":3"))
        assertTrue(avifJson.contains("\"bit_depth\":\"10\""))
        assertTrue(avifJson.contains("\"color_model\":\"rgb\""))
        assertTrue(avifJson.contains("\"alpha_mode\":\"dirty\""))
        assertTrue(avifJson.contains("\"alpha_quality\":90"))
        assertTrue(avifJson.contains("\"threads\":4"))
        assertTrue(avifJson.contains("\"filter\":\"nearest\""))

        val webpJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.WEBP, webpLossless = false, webpMethod = 6, webpExact = true),
            isSvg = true,
        )
        assertTrue(webpJson.contains("\"method\":6"))
        assertTrue(webpJson.contains("\"exact\":true"))
        assertTrue(webpJson.contains("\"svg\":{\"scale\":2.0}"))

        val jpegJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.JPEG, jpegSubsampling = JpegSubsamplingOption.S422, jpegSmoothing = 15),
            isSvg = false,
        )
        assertTrue(jpegJson.contains("\"subsampling\":\"422\""))
        assertTrue(jpegJson.contains("\"smoothing\":15"))

        val pngJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.PNG, optimizePng = true, pngLevel = 5, pngInterlace = true),
            isSvg = false,
        )
        assertFalse(pngJson.contains("\"quality\""))
        assertTrue(pngJson.contains("\"interlace\":true"))

        val jxlJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.JXL, jxlEffort = 7, threads = 3),
            isSvg = false,
        )
        assertTrue(jxlJson.contains("\"jxl\":{\"effort\":7,\"threads\":3}"))

        val gifFinite = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.GIF, gifSpeed = 5, gifRepeatMode = GifRepeatMode.FINITE, gifRepeatCount = 4),
            isSvg = false,
        )
        assertTrue(gifFinite.contains("\"repeat\":{\"finite\":4}"))

        val gifOnce = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.GIF, gifRepeatMode = GifRepeatMode.NONE),
            isSvg = false,
        )
        assertTrue(gifOnce.contains("\"repeat\":null"))

        val bmpJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.BMP, bmpBpp = BmpBppOption.BPP24),
            isSvg = false,
        )
        assertTrue(bmpJson.contains("\"bmp\":{\"bpp\":\"24\"}"))
    }

    @Test
    fun hasProOverrides_detectsNonDefaultSettings() {
        assertFalse(EncodeOptions().hasProOverrides)
        assertTrue(EncodeOptions(resizeFilter = ResizeFilterOption.NEAREST).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.WEBP, webpMethod = 6).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.PNG, pngInterlace = true).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.JPEG, jpegSmoothing = 10).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.AVIF, avifColorModel = AvifColorModelOption.RGB).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.JXL, jxlEffort = 8).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.GIF, gifRepeatMode = GifRepeatMode.NONE).hasProOverrides)
        assertTrue(EncodeOptions(format = OutputFormat.BMP, bmpBpp = BmpBppOption.BPP8).hasProOverrides)
    }

    @Test
    fun buildOptionsJson_includesPreserveExifOnlyWhenEnabled() {
        val defaultJson = MorfpixNative.buildOptionsJson(EncodeOptions(), isSvg = false)
        assertFalse(defaultJson.contains("\"preserve_exif\""))

        val preservedJson = MorfpixNative.buildOptionsJson(
            EncodeOptions(format = OutputFormat.JPEG, preserveExif = true),
            isSvg = false,
        )
        assertTrue(preservedJson.contains("\"preserve_exif\":true"))
    }
}
