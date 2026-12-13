package com.hypericon.app.backup

import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.GridWidgetBinding
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconJson
import com.hypericon.app.data.IconVaultStore
import com.hypericon.app.root.PngValidatorTest
import com.hypericon.app.root.RootShellClient
import com.hypericon.app.root.ShellCommandResult
import com.hypericon.app.root.ThemeIconSync
import kotlinx.coroutines.runBlocking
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
    fun `packDirectoryToZip and unpackZipToDirectory round-trip multi-span v3 config and valid PNGs`() {
        val srcDir = tempFolder.newFolder("src")
        val dstDir = tempFolder.newFolder("dst")

        val config = HyperIconConfig(
            globalEnabled = true,
            icons = mapOf(
                "com.tencent.mm" to CustomIconEntry(
                    packageName = "com.tencent.mm",
                    activeSpan = "2x1",
                    availableSpans = listOf("1x1", "2x1", "1x2", "2x2"),
                ),
            ),
        )
        File(srcDir, "config.json").writeText(HyperIconJson.encodeConfig(config))
        File(srcDir, "com.tencent.mm_1x1.png").writeBytes(PngValidatorTest.buildMinimalPng(512, 512))
        File(srcDir, "com.tencent.mm_2x1.png").writeBytes(PngValidatorTest.buildMinimalPng(1024, 512))
        File(srcDir, "com.tencent.mm_1x2.png").writeBytes(PngValidatorTest.buildMinimalPng(512, 1024))
        File(srcDir, "com.tencent.mm_2x2.png").writeBytes(PngValidatorTest.buildMinimalPng(1024, 1024))
        File(srcDir, "unrelated.txt").writeText("ignored")

        val zipOut = ByteArrayOutputStream()
        val packed = ZipBackupCodec.packDirectoryToZip(srcDir, zipOut)
        assertEquals(5, packed)

        val unpacked = ZipBackupCodec.unpackZipToDirectory(
            ByteArrayInputStream(zipOut.toByteArray()),
            dstDir,
        )
        assertNotNull(unpacked.config)
        assertEquals(
            listOf(
                "com.tencent.mm_1x1.png",
                "com.tencent.mm_1x2.png",
                "com.tencent.mm_2x1.png",
                "com.tencent.mm_2x2.png",
            ),
            unpacked.iconFileNames,
        )
        assertEquals(0, unpacked.skippedEntries)
        assertTrue(File(dstDir, "config.json").exists())
        assertTrue(File(dstDir, "com.tencent.mm_2x1.png").exists())
        assertTrue(File(dstDir, "com.tencent.mm_2x2.png").exists())
    }

    @Test
    fun `importBackupFromStream preserves local widget bindings and syncs only 1x1 PNGs to theme dir`() = runBlocking {
        val vaultDir = tempFolder.newFolder("vault_import")
        val cacheDir = tempFolder.newFolder("cache_import")
        val store = IconVaultStore(vaultDir)
        val localBinding = GridWidgetBinding(
            packageName = "com.tencent.mm",
            preferredSpan = "2x1",
            showLabel = true,
            updatedAt = 999L,
        )
        store.writeConfig(
            HyperIconConfig(widgets = mapOf("77" to localBinding)),
        )

        val executedCmds = mutableListOf<String>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                executedCmds.addAll(commands)
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val manager = IconBackupManager(cacheDir, store, ThemeIconSync(shell))

        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            val remoteConfig = HyperIconConfig(
                globalEnabled = true,
                icons = mapOf(
                    "com.tencent.mm" to CustomIconEntry(
                        packageName = "com.tencent.mm",
                        activeSpan = "2x1",
                        availableSpans = listOf("1x1", "2x1"),
                    ),
                ),
                widgets = mapOf(
                    "101" to GridWidgetBinding("com.foreign.widget", "1x1", false, 1L),
                ),
            )
            zos.putNextEntry(ZipEntry("config.json"))
            zos.write(HyperIconJson.encodeConfig(remoteConfig).toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("com.tencent.mm_1x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(512, 512))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("com.tencent.mm_2x1.png"))
            zos.write(PngValidatorTest.buildMinimalPng(1024, 512))
            zos.closeEntry()
        }

        val report = manager.importBackupFromStream(ByteArrayInputStream(zipOut.toByteArray())).getOrThrow()
        assertEquals(2, report.restoredIconCount)
        assertEquals(1, report.syncedToThemeDir)

        val finalConfig = store.readConfig()
        assertEquals(setOf("77"), finalConfig.widgets.keys)
        assertEquals(localBinding, finalConfig.widgets.getValue("77"))
        assertTrue(executedCmds.any { it.contains("com.tencent.mm_1x1.png") })
        assertTrue(executedCmds.none { it.contains("_2x1.png") })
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
