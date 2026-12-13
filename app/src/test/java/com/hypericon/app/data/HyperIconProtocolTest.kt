package com.hypericon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIconProtocolTest {

    @Test
    fun `iconKey and iconFileName follow forward-compatible naming convention`() {
        assertEquals("com.tencent.mm_0", HyperIconProtocol.iconKey("com.tencent.mm", 0))
        assertEquals("com.tencent.mm_0_1x1.png", HyperIconProtocol.iconFileName("com.tencent.mm", 0))
        assertEquals(
            "com.tencent.mm_999_2x1.png",
            HyperIconProtocol.iconFileName("com.tencent.mm", 999, HyperIconProtocol.IconSpan.SPAN_2X1),
        )
    }

    @Test
    fun `parseIconFileName handles underscores inside package name`() {
        val parsed = HyperIconProtocol.parseIconFileName("com.example.my_app_999_2x2.png")
        assertEquals(
            HyperIconProtocol.ParsedIconFileName(
                packageName = "com.example.my_app",
                userId = 999,
                span = HyperIconProtocol.IconSpan.SPAN_2X2,
            ),
            parsed,
        )
    }

    @Test
    fun `parseIconFileName rejects invalid filenames and path traversal`() {
        assertNull(HyperIconProtocol.parseIconFileName("../com.tencent.mm_0_1x1.png"))
        assertNull(HyperIconProtocol.parseIconFileName("com.tencent.mm_0_3x3.png"))
        assertNull(HyperIconProtocol.parseIconFileName("com.tencent.mm_abc_1x1.png"))
        assertNull(HyperIconProtocol.parseIconFileName("com.tencent.mm_0_1x1.jpg"))
        assertNull(HyperIconProtocol.parseIconFileName("config.json"))
    }

    @Test
    fun `isValidPackageName rejects shell metacharacters and traversal`() {
        assertTrue(HyperIconProtocol.isValidPackageName("com.miui.home"))
        assertTrue(HyperIconProtocol.isValidPackageName("com.example.my_app2"))
        assertFalse(HyperIconProtocol.isValidPackageName(""))
        assertFalse(HyperIconProtocol.isValidPackageName("com..evil"))
        assertFalse(HyperIconProtocol.isValidPackageName("com.app;rm -rf /"))
        assertFalse(HyperIconProtocol.isValidPackageName("com.app'"))
        assertFalse(HyperIconProtocol.isValidPackageName(".leading.dot"))
        assertFalse(HyperIconProtocol.isValidPackageName("trailing.dot."))
    }

    @Test
    fun `IconSpan fromCodeOrDefault falls back to 1x1`() {
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_1X2,
            HyperIconProtocol.IconSpan.fromCodeOrDefault("1x2"),
        )
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_1X1,
            HyperIconProtocol.IconSpan.fromCodeOrDefault("unknown"),
        )
    }
}
