package com.hypericon.app.root

import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MiuiHomeStorageSyncAndRefreshTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `saveIconAndConfig atomically writes files and repairs ownership, permissions, and SELinux`() = runBlocking {
        val recordedBatches = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                recordedBatches.add(commands.toList())
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val sync = MiuiHomeStorageSync(
            stagingDir = tempFolder.newFolder("staging"),
            previewCacheDir = tempFolder.newFolder("previews"),
            appUid = 10300,
            miuiHomeUidProvider = { 10123 },
            shell = shell,
        )

        val png = PngValidatorTest.buildMinimalPng(512, 512)
        val config = HyperIconConfig(
            icons = mapOf("com.tencent.mm_0" to CustomIconEntry("com.tencent.mm", 0)),
        )
        val result = sync.saveIconAndConfig(
            packageName = "com.tencent.mm",
            userId = 0,
            span = HyperIconProtocol.IconSpan.SPAN_1X1,
            pngBytes = png,
            updatedConfig = config,
            skipAndroidDecodeCheck = true,
        )

        assertTrue(result.isSuccess)
        val commands = recordedBatches.single()
        assertTrue(commands.any { it.contains("mv -f") && it.contains("com.tencent.mm_0_1x1.png") })
        assertTrue(commands.any { it.contains("mv -f") && it.contains("config.json") })
        assertTrue(commands.any { it.startsWith("chown -R 10123:10123 ") })
        assertTrue(commands.any { it.startsWith("chmod 755 ") })
        assertTrue(commands.any { it.contains("chmod 644") })
        assertTrue(commands.any { it.startsWith("restorecon -R ") })
    }

    @Test
    fun `deleteIconAndUpdateConfig removes span PNGs, writes config, and repairs permissions`() = runBlocking {
        val recordedBatches = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                recordedBatches.add(commands.toList())
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val sync = MiuiHomeStorageSync(
            stagingDir = tempFolder.newFolder("staging2"),
            previewCacheDir = tempFolder.newFolder("previews2"),
            appUid = 10300,
            miuiHomeUidProvider = { 10123 },
            shell = shell,
        )

        val result = sync.deleteIconAndUpdateConfig(
            packageName = "com.tencent.mm",
            userId = 999,
            updatedConfig = HyperIconConfig(),
        )

        assertTrue(result.isSuccess)
        val commands = recordedBatches.single()
        assertTrue(commands.any { it.startsWith("rm -f ") && it.contains("com.tencent.mm_999_1x1.png") })
        assertTrue(commands.any { it.startsWith("chown -R 10123:10123 ") })
        assertTrue(commands.any { it.startsWith("restorecon -R ") })
    }

    @Test
    fun `fallbackRestartLauncher clears only validated cache paths and never invokes pm clear`() = runBlocking {
        val executed = mutableListOf<String>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                executed.addAll(commands)
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }

        val ok = LauncherRefreshController.fallbackRestartLauncher(shell)
        assertTrue(ok.isSuccess)
        assertTrue(executed.any { it == "am force-stop com.miui.home" })
        assertTrue(executed.none { it.contains("pm clear") })
        assertTrue(executed.none { it.contains("launcher") })

        val rejected = LauncherRefreshController.fallbackRestartLauncher(
            shell,
            iconCachePaths = listOf("/data/user/0/com.miui.home/databases/launcher.db"),
        )
        assertTrue(rejected.isFailure)
    }
}
