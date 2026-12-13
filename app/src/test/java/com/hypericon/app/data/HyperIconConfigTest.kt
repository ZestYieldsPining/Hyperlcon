package com.hypericon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIconConfigTest {

    @Test
    fun `default config enables global switch and disables debug logging`() {
        val config = HyperIconConfig()
        assertTrue(config.globalEnabled)
        assertFalse(config.debugLogEnabled)
        assertTrue(config.icons.isEmpty())
    }

    @Test
    fun `config round-trips through JSON cleanly`() {
        val entry = CustomIconEntry(
            packageName = "com.tencent.mm",
            userId = 999,
            hideDualBadge = true,
            backgroundColorHex = "#F5F5F7",
            activeSpan = "1x1",
            updatedAt = 1_760_000_000_000L,
        )
        val original = HyperIconConfig(
            globalEnabled = false,
            debugLogEnabled = true,
            icons = mapOf("com.tencent.mm_999" to entry),
        )

        val raw = HyperIconJson.encodeConfig(original)
        val decoded = HyperIconJson.decodeConfigOrDefault(raw)
        assertEquals(original, decoded)
    }

    @Test
    fun `corrupted JSON falls back safely to defaults`() {
        val decoded = HyperIconJson.decodeConfigOrDefault("{broken json")
        assertEquals(HyperIconConfig(), decoded)

        val breaker = HyperIconJson.decodeCircuitBreakerOrDefault("not json")
        assertEquals(CircuitBreakerState(), breaker)

        assertNull(HyperIconJson.decodeDexKitSummaryOrNull("not json"))
    }
}
