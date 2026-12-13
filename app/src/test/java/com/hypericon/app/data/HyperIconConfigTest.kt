package com.hypericon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIconConfigTest {

    @Test
    fun `default v2 config enables global switch and disables verbose diagnostic logging`() {
        val config = HyperIconConfig()
        assertEquals(2, config.schemaVersion)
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
            activeSpan = "1x1",
            updatedAt = 1_760_000_000_000L,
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
    fun `corrupted JSON falls back safely and legacy v1 config normalizes to packageName keys`() {
        assertEquals(HyperIconConfig(), HyperIconJson.decodeConfigOrDefault("{broken json"))

        val legacyJson = """
            {
              "schemaVersion": 1,
              "globalEnabled": true,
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
        assertEquals(2, normalized.schemaVersion)
        assertTrue("com.tencent.mm" in normalized.icons)
        assertFalse("com.tencent.mm_0" in normalized.icons)
    }
}
