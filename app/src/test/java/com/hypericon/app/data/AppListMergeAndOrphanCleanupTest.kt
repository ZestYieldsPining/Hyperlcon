package com.hypericon.app.data

import com.hypericon.app.root.RootShellClient
import com.hypericon.app.root.ShellCommandResult
import com.hypericon.app.root.ThemeIconSync
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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
    fun `annotateDualApps sets hasDualApp flag on matching main packages`() {
        val mainApps = listOf(
            InstalledAppInfo("com.tencent.mm", "WeChat", false, hasDualApp = false, isDynamicIconApp = false),
            InstalledAppInfo("com.android.calendar", "Calendar", true, hasDualApp = false, isDynamicIconApp = true),
        )
        val annotated = AppListRepository.annotateDualApps(
            mainApps = mainApps,
            dualPackages = setOf("com.tencent.mm", "com.non_launcher.helper"),
        )
        assertEquals(2, annotated.size)
        assertTrue(annotated[0].hasDualApp)
        assertFalse(annotated[1].hasDualApp)
    }

    @Test
    fun `computePlan detects uninstalled packages and aborts when app list empty`() {
        val vaultDir = tempFolder.newFolder("vault_plan")
        val keptFile = File(vaultDir, "com.tencent.mm_1x1.png").apply { writeBytes(byteArrayOf(1)) }
        val orphanFile = File(vaultDir, "com.uninstalled.app_1x1.png").apply { writeBytes(byteArrayOf(1)) }

        val apps = listOf(
            InstalledAppInfo("com.tencent.mm", "WeChat", false, hasDualApp = false, isDynamicIconApp = false),
        )
        val config = HyperIconConfig(
            icons = mapOf(
                "com.tencent.mm" to CustomIconEntry("com.tencent.mm"),
                "com.uninstalled.app" to CustomIconEntry("com.uninstalled.app"),
            ),
        )

        val plan = OrphanCleanupManager.computePlan(apps, config, listOf(keptFile, orphanFile))
        assertNull(plan.skippedReason)
        assertEquals(setOf("com.uninstalled.app"), plan.orphanPackages)
        assertEquals(listOf(orphanFile), plan.orphanVaultFiles)

        val aborted = OrphanCleanupManager.computePlan(emptyList(), config, listOf(keptFile, orphanFile))
        assertEquals("app_list_empty", aborted.skippedReason)
        assertFalse(aborted.hasOrphans)
    }

    @Test
    fun `cleanupIfNeeded performs zero Root writes when no orphans exist`() = runBlocking {
        val vaultDir = tempFolder.newFolder("vault_clean")
        val store = IconVaultStore(vaultDir)
        store.writeConfig(
            HyperIconConfig(icons = mapOf("com.tencent.mm" to CustomIconEntry("com.tencent.mm"))),
        )
        store.saveVaultIcon("com.tencent.mm", HyperIconProtocol.IconSpan.SPAN_1X1, byteArrayOf(1, 2, 3))

        val shellCalls = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                shellCalls.add(commands.toList())
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val sync = ThemeIconSync(shell)
        val apps = listOf(
            InstalledAppInfo("com.tencent.mm", "WeChat", false, hasDualApp = false, isDynamicIconApp = false),
        )

        val report = OrphanCleanupManager.cleanupIfNeeded(apps, store, sync).getOrThrow()
        assertEquals(0, report.removedConfigEntries)
        assertEquals(0, report.removedVaultFiles)
        assertEquals(0, report.removedActiveIcons)
        assertTrue(shellCalls.isEmpty())
    }

    @Test
    fun `cleanupIfNeeded removes uninstalled entries from Vault and active theme dir`() = runBlocking {
        val vaultDir = tempFolder.newFolder("vault_dirty")
        val store = IconVaultStore(vaultDir)
        store.writeConfig(
            HyperIconConfig(
                icons = mapOf(
                    "com.tencent.mm" to CustomIconEntry("com.tencent.mm"),
                    "com.deleted.app" to CustomIconEntry("com.deleted.app"),
                ),
            ),
        )
        store.saveVaultIcon("com.tencent.mm", HyperIconProtocol.IconSpan.SPAN_1X1, byteArrayOf(1))
        store.saveVaultIcon("com.deleted.app", HyperIconProtocol.IconSpan.SPAN_1X1, byteArrayOf(1))

        val shellCalls = mutableListOf<String>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                shellCalls.addAll(commands)
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val sync = ThemeIconSync(shell)
        val apps = listOf(
            InstalledAppInfo("com.tencent.mm", "WeChat", false, hasDualApp = false, isDynamicIconApp = false),
        )

        val report = OrphanCleanupManager.cleanupIfNeeded(apps, store, sync).getOrThrow()
        assertEquals(1, report.removedConfigEntries)
        assertEquals(1, report.removedVaultFiles)
        assertEquals(1, report.removedActiveIcons)
        assertFalse(File(vaultDir, "com.deleted.app_1x1.png").exists())
        assertTrue(File(vaultDir, "com.tencent.mm_1x1.png").exists())
        assertTrue(shellCalls.single().contains("/data/system/theme_magic/customized_icons/com.deleted.app.png"))
    }

    @Test
    fun `computePlan prunes widget bindings for uninstalled apps or inactive widget IDs`() {
        val apps = listOf(
            InstalledAppInfo("com.tencent.mm", "WeChat", false, hasDualApp = false, isDynamicIconApp = false),
        )
        val config = HyperIconConfig(
            icons = mapOf("com.tencent.mm" to CustomIconEntry("com.tencent.mm")),
            widgets = mapOf(
                "10" to GridWidgetBinding("com.tencent.mm", "2x1"),
                "11" to GridWidgetBinding("com.deleted.app", "1x1"),
                "12" to GridWidgetBinding("com.tencent.mm", "2x2"),
            ),
        )
        val plan = OrphanCleanupManager.computePlan(
            apps = apps,
            config = config,
            vaultFiles = emptyList(),
            activeWidgetIds = setOf(10, 11),
        )
        assertEquals(setOf("11", "12"), plan.orphanWidgetIds)
        assertTrue(plan.hasOrphans)
    }
}
