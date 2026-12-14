package com.hypericon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIconConfigTest {

    @Test
    fun `default v4 config enables global switch and disables verbose diagnostic logging`() {
        val config = HyperIconConfig()
        assertEquals(4, config.schemaVersion)
        assertTrue(config.globalEnabled)
        assertFalse(config.verboseDiagnosticLog)
        assertEquals(0.24f, config.defaultCurvature, 0.0001f)
        assertTrue(config.icons.isEmpty())
    }

    @Test
    fun `config round-trips through JSON cleanly including size-only entries`() {
        val customEntry = CustomIconEntry(
            packageName = "com.tencent.mm",
            backgroundColorHex = "#F5F5F7",
            cornerCurvature = 0.26f,
            activeSpan = "2x1",
            updatedAt = 1_760_000_000_000L,
            availableSpans = listOf("1x1", "2x1"),
            customImageSpans = listOf("1x1", "2x1"),
        )
        val resizeOnlyEntry = CustomIconEntry(
            packageName = "com.example.resizeonly",
            activeSpan = "1x2",
            updatedAt = 1_760_000_000_100L,
            availableSpans = listOf("1x2"),
            customImageSpans = emptyList(),
        )
        val original = HyperIconConfig(
            globalEnabled = false,
            verboseDiagnosticLog = true,
            defaultCurvature = 0.26f,
            icons = mapOf(
                "com.tencent.mm" to customEntry,
                "com.example.resizeonly" to resizeOnlyEntry,
            ),
        )

        val raw = HyperIconJson.encodeConfig(original)
        val decoded = HyperIconJson.decodeConfigOrDefault(raw)
        assertEquals(original, decoded)
    }

    @Test
    fun `corrupted JSON falls back safely and legacy v1 or v3 JSON normalizes to v4`() {
        assertEquals(HyperIconConfig(), HyperIconJson.decodeConfigOrDefault("{broken json"))

        val legacyV1Json = """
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
        val normalizedV1 = HyperIconJson.decodeConfigOrDefault(legacyV1Json)
        assertEquals(4, normalizedV1.schemaVersion)
        assertTrue("com.tencent.mm" in normalizedV1.icons)
        assertFalse("com.tencent.mm_0" in normalizedV1.icons)
        assertEquals(listOf("1x1"), normalizedV1.icons.getValue("com.tencent.mm").availableSpans)
        assertEquals(listOf("1x1"), normalizedV1.icons.getValue("com.tencent.mm").customImageSpans)

        val legacyV3Json = """
            {
              "schemaVersion": 3,
              "globalEnabled": true,
              "icons": {
                "com.tencent.mm": {
                  "packageName": "com.tencent.mm",
                  "activeSpan": "2x1",
                  "availableSpans": ["1x1", "2x1"],
                  "updatedAt": 200
                }
              }
            }
        """.trimIndent()
        val normalizedV3 = HyperIconJson.decodeConfigOrDefault(legacyV3Json)
        assertEquals(4, normalizedV3.schemaVersion)
        assertEquals(listOf("1x1", "2x1"), normalizedV3.icons.getValue("com.tencent.mm").customImageSpans)
    }
}
