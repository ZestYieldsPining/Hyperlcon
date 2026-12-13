package com.hypericon.app.root

import com.hypericon.app.data.HyperIconProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThemeIconSyncAndRefreshTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `applyIcon writes atomically with chmod 644 and theme_data_file context without chown`() = runBlocking {
        val batches = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                batches.add(commands.toList())
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val sync = ThemeIconSync(shell)
        val vaultPng = File(tempFolder.newFolder("vault"), "com.example.refsnap_1x1.png").apply {
            writeBytes(PngValidatorTest.buildMinimalPng(512, 512))
        }

        val result = sync.applyIcon("com.example.refsnap", vaultPng)
        assertTrue(result.isSuccess)

        val cmds = batches.single()
        assertTrue(cmds.any { it.contains("mv -f") && it.contains("/data/system/theme_magic/customized_icons/com.example.refsnap.png") })
        assertTrue(cmds.any { it.startsWith("chmod 644 ") && it.contains("com.example.refsnap.png") })
        assertTrue(cmds.any { it.startsWith("chcon '${HyperIconProtocol.THEME_SELINUX_CONTEXT}'") })
        assertTrue(cmds.none { it.contains("chown ") })
    }

    @Test
    fun `removeIcons deletes only explicitly named files and never uses wildcards`() = runBlocking {
        val batches = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                batches.add(commands.toList())
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }
        val sync = ThemeIconSync(shell)

        val count = sync.removeIcons(listOf("com.example.refsnap", "com.tencent.mm")).getOrThrow()
        assertEquals(2, count)
        val cmds = batches.single()
        assertEquals(2, cmds.size)
        assertTrue(cmds[0].startsWith("rm -f '/data/system/theme_magic/customized_icons/com.example.refsnap.png'"))
        assertTrue(cmds[1].startsWith("rm -f '/data/system/theme_magic/customized_icons/com.tencent.mm.png'"))
        assertTrue(cmds.none { it.contains("*") })
    }

    @Test
    fun `triggerThemeReload and fallbackForceStopLauncher emit exact safe commands`() = runBlocking {
        val executed = mutableListOf<String>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                executed.addAll(commands)
                return ShellCommandResult(true, 0, emptyList(), emptyList())
            }
        }

        assertTrue(LauncherRefreshController.triggerThemeReload(shell).isSuccess)
        assertTrue(LauncherRefreshController.fallbackForceStopLauncher(shell).isSuccess)

        assertEquals(
            "am broadcast -a miui.intent.action.ACTION_THEME_CHANGED -p com.miui.home",
            executed[0],
        )
        assertEquals("am force-stop com.miui.home", executed[1])
        assertTrue(executed.none { it.contains("pm clear") || it.contains("launcher") })
    }
}
