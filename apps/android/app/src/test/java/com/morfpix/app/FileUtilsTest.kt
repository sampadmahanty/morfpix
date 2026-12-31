package com.morfpix.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileUtilsTest {
    @Test
    fun sanitizeStem_blocksTraversalAndHandlesDotfiles() {
        assertEquals("photo", FileUtils.sanitizeStem("../../etc/photo.jpg"))
        assertEquals("my_file", FileUtils.sanitizeStem("a\\b\\my file!.png"))
        assertEquals("morfpix_image", FileUtils.sanitizeStem(".hidden"))
        assertEquals("morfpix_image", FileUtils.sanitizeStem("   "))
        assertEquals("morfpix_image", FileUtils.sanitizeStem(null))
        assertFalse(FileUtils.sanitizeStem("a..b..c.png").contains(".."))
    }

    @Test
    fun buildOutputFileName_handlesSameAndDifferentFormats() {
        assertEquals(
            "cat-compressed.webp",
            FileUtils.buildOutputFileName("cat.webp", "webp", OutputFormat.WEBP),
        )
        assertEquals(
            "cat.avif",
            FileUtils.buildOutputFileName("cat.png", "png", OutputFormat.AVIF),
        )
        assertEquals(
            "morfpix_image.png",
            FileUtils.buildOutputFileName(".svg", "svg", OutputFormat.PNG),
        )
    }

    @Test
    fun buildOutputFileNameWithTemplate_rendersTokensAndPreventsOverwrite() {
        assertEquals(
            "photo_webp_1920x1080_q78.webp",
            FileUtils.buildOutputFileNameWithTemplate(
                inputName = "photo.jpg",
                inputFormat = "jpeg",
                outputFormat = OutputFormat.WEBP,
                template = "{name}_{format}_{w}x{h}_q{q}",
                width = 1920,
                height = 1080,
                quality = 78,
            ),
        )
        assertEquals(
            "photo-compressed.jpg",
            FileUtils.buildOutputFileNameWithTemplate(
                inputName = "photo.jpg",
                inputFormat = "jpeg",
                outputFormat = OutputFormat.JPEG,
                template = "{name}",
            ),
        )
        assertEquals(
            "photo.png",
            FileUtils.buildOutputFileNameWithTemplate(
                inputName = "photo.jpg",
                inputFormat = "jpeg",
                outputFormat = OutputFormat.PNG,
                template = "{name}",
                quality = 80,
            ),
        )
    }

    @Test
    fun safeChildFile_staysInsideTargetDirectory() {
        val dir = Files.createTempDirectory("morfpix_safe_test").toFile()
        try {
            val file = FileUtils.safeChildFile(dir, "../../evil/name.png")
            assertTrue(file.canonicalPath.startsWith(dir.canonicalPath + File.separator))
            assertEquals("name.png", file.name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun allocateUniqueOutputFile_keepsCleanNameWithoutCollision() {
        val dir = Files.createTempDirectory("morfpix_unique_test").toFile()
        try {
            val first = FileUtils.allocateUniqueOutputFile(dir, 1L, "photo.webp")
            val second = FileUtils.allocateUniqueOutputFile(dir, 2L, "photo.webp")
            assertEquals("photo.webp", first.name)
            assertEquals("photo.webp", second.name)
            assertFalse(first.canonicalPath == second.canonicalPath)
            assertTrue(first.canonicalPath.startsWith(dir.canonicalPath + File.separator))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun calculatePredictedDimensions_preservesAspectRatioBoundingBox() {
        assertEquals(1000 to 500, FileUtils.calculatePredictedDimensions(2000, 1000, 1000, null))
        assertEquals(1000 to 500, FileUtils.calculatePredictedDimensions(2000, 1000, null, 500))
        assertEquals(1000 to 500, FileUtils.calculatePredictedDimensions(2000, 1000, 1000, 1000))
        assertEquals(500 to 1000, FileUtils.calculatePredictedDimensions(1000, 2000, 1000, 1000))
        assertNull(FileUtils.calculatePredictedDimensions(100, 100, 0, null))
        assertNull(FileUtils.calculatePredictedDimensions(0, 100, 50, null))
    }

    @Test
    fun isUpscaling_detectsLargerTargets() {
        assertTrue(FileUtils.isUpscaling(800, 600, 1920, 1440))
        assertTrue(FileUtils.isUpscaling(800, 600, 801, 600))
        assertFalse(FileUtils.isUpscaling(1920, 1080, 1920, 1080))
        assertFalse(FileUtils.isUpscaling(1920, 1080, 1280, 720))
    }

    @Test
    fun formatBytes_formatsUnitsCleanly() {
        assertEquals("512 B", FileUtils.formatBytes(512))
        assertEquals("1.5 KB", FileUtils.formatBytes(1536))
        assertEquals("2.00 MB", FileUtils.formatBytes(2L * 1024L * 1024L))
    }
}
