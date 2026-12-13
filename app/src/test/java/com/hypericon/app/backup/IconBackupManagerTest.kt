package com.hypericon.app.backup

import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconJson
import com.hypericon.app.root.PngValidatorTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `packDirectoryToZip and unpackZipToDirectory round-trip config and valid PNGs`() {
        val srcDir = tempFolder.newFolder("src")
        val dstDir = tempFolder.newFolder("dst")

        val config = HyperIconConfig(
            globalEnabled = true,
            icons = mapOf("com.tencent.mm_0" to CustomIconEntry("com.tencent.mm", 0)),
        )
        File(srcDir, "config.json").writeText(HyperIconJson.encodeConfig(config))
        File(srcDir, "com.tencent.mm_0_1x1.png").writeBytes(PngValidatorTest.buildMinimalPng(512, 512))
        File(srcDir, "unrelated.txt").writeText("ignored")

        val zipOut = ByteArrayOutputStream()
        val packed = ZipBackupCodec.packDirectoryToZip(srcDir, zipOut)
        assertEquals(2, packed)

        val unpacked = ZipBackupCodec.unpackZipToDirectory(
            ByteArrayInputStream(zipOut.toByteArray()),
            dstDir,
        )
        assertTrue(unpacked.hasConfig)
        assertEquals(listOf("com.tencent.mm_0_1x1.png"), unpacked.iconFileNames)
        assertEquals(0, unpacked.skippedEntries)
        assertTrue(File(dstDir, "config.json").exists())
        assertTrue(File(dstDir, "com.tencent.mm_0_1x1.png").exists())
    }

    @Test
    fun `unpackZipToDirectory skips Zip Slip, bad dimensions, and malformed JSON`() {
        val dstDir = tempFolder.newFolder("dst_sec")
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            // Zip Slip entries
            zos.putNextEntry(ZipEntry("../evil.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("subdir/com.tencent.mm_0_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()

            // Wrong dimension PNG
            zos.putNextEntry(ZipEntry("com.tencent.mm_0_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(256, 256))
            zos.closeEntry()

            // Malformed config.json
            zos.putNextEntry(ZipEntry("config.json"))
            zos.write("{not valid json".toByteArray())
            zos.closeEntry()

            // Valid dual-app PNG
            zos.putNextEntry(ZipEntry("com.tencent.mm_999_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()
        }

        val unpacked = ZipBackupCodec.unpackZipToDirectory(
            ByteArrayInputStream(zipOut.toByteArray()),
            dstDir,
        )
        assertFalse(unpacked.hasConfig)
        assertEquals(listOf("com.tencent.mm_999_1x1.png"), unpacked.iconFileNames)
        assertEquals(4, unpacked.skippedEntries)
        assertFalse(File(dstDir, "evil.png").exists())
        assertFalse(File(dstDir, "config.json").exists())
        assertTrue(File(dstDir, "com.tencent.mm_999_1x1.png").exists())
    }
}
