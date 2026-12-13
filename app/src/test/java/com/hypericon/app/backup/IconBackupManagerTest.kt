package com.hypericon.app.backup

import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconJson
import com.hypericon.app.root.PngValidatorTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class IconBackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `packDirectoryToZip and unpackZipToDirectory round-trip v2 config and valid PNGs`() {
        val srcDir = tempFolder.newFolder("src")
        val dstDir = tempFolder.newFolder("dst")

        val config = HyperIconConfig(
            globalEnabled = true,
            icons = mapOf("com.tencent.mm" to CustomIconEntry("com.tencent.mm")),
        )
        File(srcDir, "config.json").writeText(HyperIconJson.encodeConfig(config))
        File(srcDir, "com.tencent.mm_1x1.png").writeBytes(PngValidatorTest.buildMinimalPng(512, 512))
        File(srcDir, "unrelated.txt").writeText("ignored")

        val zipOut = ByteArrayOutputStream()
        val packed = ZipBackupCodec.packDirectoryToZip(srcDir, zipOut)
        assertEquals(2, packed)

        val unpacked = ZipBackupCodec.unpackZipToDirectory(
            ByteArrayInputStream(zipOut.toByteArray()),
            dstDir,
        )
        assertNotNull(unpacked.config)
        assertEquals(listOf("com.tencent.mm_1x1.png"), unpacked.iconFileNames)
        assertEquals(0, unpacked.skippedEntries)
        assertTrue(File(dstDir, "config.json").exists())
        assertTrue(File(dstDir, "com.tencent.mm_1x1.png").exists())
    }

    @Test
    fun `unpackZipToDirectory skips Zip Slip, bad dimensions, malformed JSON, and normalizes legacy filenames`() {
        val dstDir = tempFolder.newFolder("dst_sec")
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("subdir/com.tencent.mm_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("com.tencent.mm_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(256, 256))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("config.json"))
            zos.write("{not valid json".toByteArray())
            zos.closeEntry()

            // Legacy Stage 1/2 dual-app filename normalizes cleanly to Route A filename
            zos.putNextEntry(ZipEntry("com.tencent.mm_999_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()
        }

        val unpacked = ZipBackupCodec.unpackZipToDirectory(
            ByteArrayInputStream(zipOut.toByteArray()),
            dstDir,
        )
        assertNull(unpacked.config)
        assertEquals(listOf("com.tencent.mm_1x1.png"), unpacked.iconFileNames)
        assertEquals(4, unpacked.skippedEntries)
        assertTrue(File(dstDir, "com.tencent.mm_1x1.png").exists())
    }
}
