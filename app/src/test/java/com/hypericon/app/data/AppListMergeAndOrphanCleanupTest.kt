package com.hypericon.app.data

import com.hypericon.app.root.MiuiHomeStorageSync
import com.hypericon.app.root.RootShellClient
import com.hypericon.app.root.ShellCommandResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppListMergeAndOrphanCleanupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parsePmListPackagesOutput parses valid package lines only`() {
        val parsed = AppListRepository.parsePmListPackagesOutput(
            listOf(
                "package:com.tencent.mm",
                "  package:com.eg.android.AlipayGphone  ",
                "package:bad;injection",
                "unrelated line",
            ),
        )
        assertEquals(setOf("com.tencent.mm", "com.eg.android.AlipayGphone"), parsed)
    }

    @Test
    fun `mergeDualApps creates user 999 entries reusing main app metadata`() {
        val mainApps = listOf(
            InstalledAppInfo(
                packageName = "com.tencent.mm",
                userId = 0,
                label = "WeChat",
                isSystemApp = false,
                isDualApp = false,
                isDynamicIconApp = false,
            ),
            InstalledAppInfo(
                packageName = "com.android.calendar",
                userId = 0,
                label = "Calendar",
                isSystemApp = true,
                isDualApp = false,
                isDynamicIconApp = true,
            ),
        )

        val merged = AppListRepository.mergeDualApps(
            mainApps = mainApps,
            dualPackages = setOf("com.tencent.mm", "com.non_launcher.helper"),
        )

        assertEquals(3, merged.size)
        val dual = merged.first { it.isDualApp }
        assertEquals("com.tencent.mm", dual.packageName)
        assertEquals(999, dual.userId)
        assertEquals("WeChat", dual.label)
        assertFalse(dual.isSystemApp)
    }

    @Test
    fun `computePlan detects uninstalled main and dual apps`() {
        val loadResult = DualChannelLoadResult(
            apps = listOf(
                InstalledAppInfo("com.tencent.mm", 0, "WeChat", false, false, false),
            ),
            dualChannelSucceeded = true,
            dualPackageCount = 0,
        )
        val config = HyperIconConfig(
            icons = mapOf(
                "com.tencent.mm_0" to CustomIconEntry("com.tencent.mm", 0),
                "com.uninstalled.app_0" to CustomIconEntry("com.uninstalled.app", 0),
                "com.tencent.mm_999" to CustomIconEntry("com.tencent.mm", 999),
            ),
        )
        val files = listOf(
            "com.tencent.mm_0_1x1.png",
            "com.uninstalled.app_0_1x1.png",
            "com.tencent.mm_999_1x1.png",
        )

        val plan = OrphanCleanupManager.computePlan(loadResult, config, files)
        assertNull(plan.skippedReason)
        assertEquals(setOf("com.uninstalled.app_0", "com.tencent.mm_999"), plan.orphanConfigKeys)
        assertEquals(listOf("com.uninstalled.app_0_1x1.png", "com.tencent.mm_999_1x1.png"), plan.orphanFileNames)
    }

    @Test
    fun `computePlan aborts when main list empty and preserves dual entries when dual channel failed`() {
        val emptyMain = DualChannelLoadResult(emptyList(), dualChannelSucceeded = true, dualPackageCount = 0)
        val config = HyperIconConfig(
            icons = mapOf(
                "com.tencent.mm_0" to CustomIconEntry("com.tencent.mm", 0),
                "com.tencent.mm_999" to CustomIconEntry("com.tencent.mm", 999),
            ),
        )
        val aborted = OrphanCleanupManager.computePlan(emptyMain, config, listOf("com.tencent.mm_0_1x1.png"))
        assertEquals("main_app_list_empty", aborted.skippedReason)
        assertFalse(aborted.hasOrphans)

        val dualFailed = DualChannelLoadResult(
            apps = listOf(InstalledAppInfo("com.tencent.mm", 0, "WeChat", false, false, false)),
            dualChannelSucceeded = false,
            dualPackageCount = 0,
        )
        val preserved = OrphanCleanupManager.computePlan(
            dualFailed,
            config,
            listOf("com.tencent.mm_0_1x1.png", "com.tencent.mm_999_1x1.png"),
        )
        assertFalse(preserved.hasOrphans)
    }

    @Test
    fun `cleanupIfNeeded performs zero writes when no orphans exist`() = runBlocking {
        val executedWrites = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                val cmdList = commands.toList()
                return when {
                    cmdList.singleOrNull()?.contains("cat ") == true ->
                        ShellCommandResult(
                            true,
                            0,
                            listOf(
                                HyperIconJson.encodeConfig(
                                    HyperIconConfig(
                                        icons = mapOf("com.tencent.mm_0" to CustomIconEntry("com.tencent.mm", 0)),
                                    ),
                                ),
                            ),
                            emptyList(),
                        )
                    cmdList.singleOrNull()?.contains("ls -1") == true ->
                        ShellCommandResult(true, 0, listOf("com.tencent.mm_0_1x1.png"), emptyList())
                    else -> {
                        executedWrites.add(cmdList)
                        ShellCommandResult(true, 0, emptyList(), emptyList())
                    }
                }
            }
        }
        val sync = MiuiHomeStorageSync(
            stagingDir = tempFolder.newFolder("staging"),
            previewCacheDir = tempFolder.newFolder("previews"),
            appUid = 10300,
            miuiHomeUidProvider = { 10123 },
            shell = shell,
        )
        val loadResult = DualChannelLoadResult(
            apps = listOf(InstalledAppInfo("com.tencent.mm", 0, "WeChat", false, false, false)),
            dualChannelSucceeded = true,
            dualPackageCount = 0,
        )

        val report = OrphanCleanupManager.cleanupIfNeeded(loadResult, sync).getOrThrow()
        assertEquals(0, report.removedConfigEntries)
        assertEquals(0, report.removedFiles)
        assertTrue(executedWrites.isEmpty())
    }
}
