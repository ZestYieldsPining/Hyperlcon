package com.hypericon.app.root

import com.hypericon.app.data.HyperIconProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LargeIconSyncTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `mergeRuntimeConfigJson preserves existing third-party entries and updates target package`() {
        val existing = """
            {"com.third.party":{"packageName":"com.third.party","isPairApp":false,"path":"/data/system/theme/large_icons/0/apps/desktop/com.third.party","version":1,"updateTime":100,"localId":"xiaomi_id","isOfficialResource":true,"uuid":"xiaomi_id","size":"2x2","resourceName":"Xiaomi"}}
        """.trimIndent()

        val entry = LargeIconRuntimeEntry(
            packageName = "com.example.refsnap",
            isPairApp = false,
            path = "/data/system/theme/large_icons/0/apps/desktop/com.example.refsnap",
            version = 1,
            updateTime = 200L,
            localId = "hypericon_com.example.refsnap_2x1_200",
            isOfficialResource = false,
            uuid = "hypericon_com.example.refsnap_2x1_200",
            size = "2x1",
            resourceName = "HyperIcon",
        )

        val merged = LargeIconSync.mergeRuntimeConfigJson(existing, entry)
        val parsed = LargeIconSync.parseRuntimeConfigMap(merged)
        assertEquals(2, parsed.size)
        assertEquals("xiaomi_id", parsed.getValue("com.third.party").uuid)
        assertEquals("2x1", parsed.getValue("com.example.refsnap").size)
        assertFalse(merged.contains("\n"))
    }

    @Test
    fun `removeFromRuntimeConfigJson removes only specified packages and returns null when empty`() {
        val existing = """
            {"com.third.party":{"packageName":"com.third.party","path":"/p1","uuid":"u1","size":"2x2"},"com.example.refsnap":{"packageName":"com.example.refsnap","path":"/p2","uuid":"u2","size":"2x1"}}
        """.trimIndent()

        val remaining = LargeIconSync.removeFromRuntimeConfigJson(existing, listOf("com.example.refsnap"))
        val parsedRemaining = LargeIconSync.parseRuntimeConfigMap(remaining)
        assertEquals(setOf("com.third.party"), parsedRemaining.keys)

        val emptied = LargeIconSync.removeFromRuntimeConfigJson(remaining, listOf("com.third.party"))
        assertNull(emptied)
    }

    @Test
    fun `parseBridgeOutput parses LOCATION and CONVERT_OK status accurately`() {
        val ok = LargeIconSync.parseBridgeOutput(listOf("LOCATION=1", "CONVERT_OK=true"))
        assertTrue(ok.conversionSucceeded)
        assertEquals(1, ok.iconLocationFlags)

        val inFolder = LargeIconSync.parseBridgeOutput(listOf("LOCATION=2", "CONVERT_OK=false"))
        assertFalse(inFolder.conversionSucceeded)
        assertEquals("target_in_folder_or_hotseat", inFolder.detailMessage)
    }

    @Test
    fun `applyLargeIcon and removeLargeIconAndShrinkTo1x1 emit safe Root commands without chown or wildcards`() = runBlocking {
        val batches = mutableListOf<List<String>>()
        val shell = object : RootShellClient {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun exec(vararg commands: String): ShellCommandResult {
                batches.add(commands.toList())
                val first = commands.firstOrNull().orEmpty()
                return when {
                    first.contains("cat ") -> ShellCommandResult(true, 0, emptyList(), emptyList())
                    first.contains("LargeIconBridgeCli") -> ShellCommandResult(
                        true,
                        0,
                        listOf("LOCATION=1", "CONVERT_OK=true"),
                        emptyList(),
                    )
                    else -> ShellCommandResult(true, 0, emptyList(), emptyList())
                }
            }
        }

        val sync = LargeIconSync(shell, tempFolder.newFolder("stage"))
        val vaultPng = File(tempFolder.newFolder("vault"), "com.example.refsnap_2x1.png").apply {
            writeBytes(PngValidatorTest.buildMinimalPng(880, 320))
        }
        assertTrue(LargeIconSync.TRANSFORM_CONFIG_XML.contains("value=\"${LargeIconSync.ENABLE_SYSTEM_ICON_MASK}\""))

        val applyRes = sync.applyLargeIcon(
            apkPath = "/data/app/base.apk",
            mode = "desktop",
            packageName = "com.example.refsnap",
            span = HyperIconProtocol.IconSpan.SPAN_2X1,
            vaultPngFile = vaultPng,
            updatedAt = 12345L,
        ).getOrThrow()

        assertTrue(applyRes.conversionSucceeded)
        val stageCmds = batches[1]
        assertTrue(stageCmds.any { it.contains("/data/system/theme/large_icons/0/apps/desktop/com.example.refsnap/2x1/res/drawable-xxhdpi/com.example.refsnap.png") })
        assertTrue(stageCmds.any { it.contains("chcon -R '${HyperIconProtocol.THEME_SELINUX_CONTEXT}'") })
        assertTrue(stageCmds.none { it.contains("chown ") })
        assertTrue(batches[2].single().contains("app_process /system/bin com.hypericon.app.root.LargeIconBridgeCli apply"))

        batches.clear()
        val shrunk = sync.removeLargeIconAndShrinkTo1x1(
            apkPath = "/data/app/base.apk",
            mode = "desktop",
            packageName = "com.example.refsnap",
        ).getOrThrow()
        assertTrue(shrunk)
        assertTrue(batches[1].any { it == "rm -rf '/data/system/theme/large_icons/0/apps/desktop/com.example.refsnap'" })
        assertTrue(batches[1].none { it.contains("*") })
        assertTrue(batches[2].single().contains("restore 'desktop' 'com.example.refsnap'"))
    }
}
