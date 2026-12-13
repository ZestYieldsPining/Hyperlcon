package com.hypericon.app.widget

import com.hypericon.app.data.HyperIconProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetSpanResolverTest {

    @Test
    fun `resolveSpan maps 1x1, 2x1, 1x2, and 2x2 dp bounds accurately`() {
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_1X1,
            WidgetSpanResolver.resolveSpan(widthDp = 80f, heightDp = 84f),
        )
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_2X1,
            WidgetSpanResolver.resolveSpan(widthDp = 170f, heightDp = 84f),
        )
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_1X2,
            WidgetSpanResolver.resolveSpan(widthDp = 80f, heightDp = 180f),
        )
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_2X2,
            WidgetSpanResolver.resolveSpan(widthDp = 170f, heightDp = 180f),
        )
    }

    @Test
    fun `resolveSpan returns fallback when dp bounds are invalid or zero`() {
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_2X1,
            WidgetSpanResolver.resolveSpan(
                widthDp = 0f,
                heightDp = 84f,
                fallback = HyperIconProtocol.IconSpan.SPAN_2X1,
            ),
        )
        assertEquals(
            HyperIconProtocol.IconSpan.SPAN_1X2,
            WidgetSpanResolver.resolveSpan(
                widthDp = -10f,
                heightDp = 0f,
                fallback = HyperIconProtocol.IconSpan.SPAN_1X2,
            ),
        )
    }

    @Test
    fun `parseAppOpsOutput detects allow and ignore for MIUIOP 10017`() {
        assertEquals(
            true,
            HyperOsPinPermissionHelper.parseAppOpsOutput(
                listOf("Uid mode: COARSE_LOCATION: ignore", "MIUIOP(10017): allow; time=+2s ago"),
            ),
        )
        assertEquals(
            false,
            HyperOsPinPermissionHelper.parseAppOpsOutput(
                listOf("MIUIOP(10017): ignore; rejectTime=+51s125ms ago"),
            ),
        )
        assertEquals(
            null,
            HyperOsPinPermissionHelper.parseAppOpsOutput(listOf("MIUIOP(10008): ignore")),
        )
    }
}
