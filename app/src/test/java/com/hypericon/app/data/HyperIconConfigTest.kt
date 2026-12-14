package com.hypericon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIconConfigTest {

    @Test
    fun `default v3 config enables global switch and disables verbose diagnostic logging`() {
        val config = HyperIconConfig()
        assertEquals(3, config.schemaVersion)
        assertTrue(config.globalEnabled)
        assertFalse(config.verboseDiagnosticLog)
        assertEquals(0.24f, config.defaultCurvature, 0.0001f)
        assertTrue(config.icons.isEmpty())
    }

    @Test
    fun `config round-trips through JSON cleanly`() {
        val entry = CustomIconEntry(
            packageName = "com.tencent.mm",
            backgroundColorHex = "#F5F5F7",
            cornerCurvature = 0.26f,
            activeSpan = "2x1",
            updatedAt = 1_760_000_000_000L,
            availableSpans = listOf("1x1", "2x1"),
        )
        val original = HyperIconConfig(
            globalEnabled = false,
            verboseDiagnosticLog = true,
            defaultCurvature = 0.26f,
            icons = mapOf("com.tencent.mm" to entry),
        )

        val raw = HyperIconJson.encodeConfig(original)
        val decoded = HyperIconJson.decodeConfigOrDefault(raw)
        assertEquals(original, decoded)
    }

    @Test
    fun `corrupted JSON falls back safely and legacy v1 or unknown-field JSON normalizes to v3`() {
        assertEquals(HyperIconConfig(), HyperIconJson.decodeConfigOrDefault("{broken json"))

        val legacyJson = """
            {
              "schemaVersion": 1,
              "globalEnabled": true,
              "widgets": { "99": { "packageName": "com.example.old" } },
              "icons": {
                "com.tencent.mm_0": {
                  "packageName": "com.tencent.mm",
                  "backgroundColorHex": "#FFFFFF",
                  "updatedAt": 100
                }
              }
            }
        """.trimIndent()
        val normalized = HyperIconJson.decodeConfigOrDefault(legacyJson)
        assertEquals(3, normalized.schemaVersion)
        assertTrue("com.tencent.mm" in normalized.icons)
        assertFalse("com.tencent.mm_0" in normalized.icons)
        assertEquals(listOf("1x1"), normalized.icons.getValue("com.tencent.mm").availableSpans)
    }
}
