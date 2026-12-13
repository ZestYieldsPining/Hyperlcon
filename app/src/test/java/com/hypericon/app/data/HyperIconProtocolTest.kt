package com.hypericon.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIconProtocolTest {

    @Test
    fun `vaultIconFileName and activeIconPath follow Route A naming convention`() {
        assertEquals("com.tencent.mm_1x1.png", HyperIconProtocol.vaultIconFileName("com.tencent.mm"))
        assertEquals(
            "com.tencent.mm_2x1.png",
            HyperIconProtocol.vaultIconFileName("com.tencent.mm", HyperIconProtocol.IconSpan.SPAN_2X1),
        )
        assertEquals(
            "/data/system/theme_magic/customized_icons/com.tencent.mm.png",
            HyperIconProtocol.activeIconPath("com.tencent.mm"),
        )
    }

    @Test
    fun `parseVaultIconFileName handles underscores and legacy userId filenames`() {
        assertEquals(
            HyperIconProtocol.ParsedVaultIconFileName(
                packageName = "com.example.my_app",
                span = HyperIconProtocol.IconSpan.SPAN_1X1,
                legacyUserId = null,
            ),
            HyperIconProtocol.parseVaultIconFileName("com.example.my_app_1x1.png"),
        )

        assertEquals(
            HyperIconProtocol.ParsedVaultIconFileName(
                packageName = "com.tencent.mm",
                span = HyperIconProtocol.IconSpan.SPAN_1X1,
                legacyUserId = 999,
            ),
            HyperIconProtocol.parseVaultIconFileName("com.tencent.mm_999_1x1.png"),
        )
    }

    @Test
    fun `parseVaultIconFileName rejects invalid filenames and path traversal`() {
        assertNull(HyperIconProtocol.parseVaultIconFileName("../com.tencent.mm_1x1.png"))
        assertNull(HyperIconProtocol.parseVaultIconFileName("com.tencent.mm_3x3.png"))
        assertNull(HyperIconProtocol.parseVaultIconFileName("com.tencent.mm_1x1.jpg"))
        assertNull(HyperIconProtocol.parseVaultIconFileName("config.json"))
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
}
