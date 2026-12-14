package com.hypericon.app.ui.crop

import com.hypericon.app.data.HyperIconProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropMathAndEdgeColorTest {

    @Test
    fun `curvatureToExponent decreases monotonically with curvature and sample points stay in bounds`() {
        val expLow = SquirclePath.curvatureToExponent(SquirclePath.MIN_CURVATURE)
        val expDefault = SquirclePath.curvatureToExponent(SquirclePath.DEFAULT_CURVATURE)
        val expHigh = SquirclePath.curvatureToExponent(SquirclePath.MAX_CURVATURE)

        assertTrue(expLow > expDefault)
        assertTrue(expDefault > expHigh)

        val size = 512f
        val points = SquirclePath.sampleSquirclePoints(size, SquirclePath.DEFAULT_CURVATURE)
        assertEquals(180, points.size)
        for ((x, y) in points) {
            assertTrue(x in -0.01f..(size + 0.01f))
            assertTrue(y in -0.01f..(size + 0.01f))
        }
    }

    @Test
    fun `extractEdgeDominantColorArgb picks opaque border color and ignores center and transparent corners`() {
        val w = 100
        val h = 100
        val pixels = IntArray(w * h)
        val borderBlue = 0xFF1A73E8.toInt()
        val centerRed = 0xFFFF0000.toInt()

        for (y in 0 until h) {
            for (x in 0 until w) {
                val isBorder = x < 4 || x >= w - 4 || y < 4 || y >= h - 4
                pixels[y * w + x] = when {
                    isBorder && (x + y < 8) -> 0x00000000 // transparent corner pixel
                    isBorder -> borderBlue
                    else -> centerRed
                }
            }
        }

        val extracted = EdgeColorExtractor.extractEdgeDominantColorArgb(pixels, w, h)
        assertEquals("#1A73E8", EdgeColorExtractor.argbToHex(extracted))
    }

    @Test
    fun `extractEdgeDominantColorArgb falls back to white when edges are fully transparent`() {
        val w = 40
        val h = 40
        val pixels = IntArray(w * h) // all 0x00000000
        val extracted = EdgeColorExtractor.extractEdgeDominantColorArgb(pixels, w, h)
        assertEquals(0xFFFFFFFF.toInt(), extracted)
    }

    @Test
    fun `computePresetTransform computes SAFE_85 and FILL scales accurately`() {
        val safe = IconCropRenderer.computePresetTransform(1000, 500, CropPreset.SAFE_85)
        assertEquals(0.85f, safe.scale, 0.0001f)
        assertEquals(0f, safe.offsetXFraction, 0.0001f)
        assertEquals(0f, safe.offsetYFraction, 0.0001f)

        val fill = IconCropRenderer.computePresetTransform(1000, 500, CropPreset.FILL)
        assertEquals(2.0f, fill.scale, 0.0001f)
    }

    @Test
    fun `sampleRectSquirclePoints stays bounded and preserves isometric corners across 2x1, 1x2, and 2x2`() {
        val spans = listOf(
            HyperIconProtocol.IconSpan.SPAN_2X1,
            HyperIconProtocol.IconSpan.SPAN_1X2,
            HyperIconProtocol.IconSpan.SPAN_2X2,
        )
        for (span in spans) {
            val w = span.exportWidth.toFloat()
            val h = span.exportHeight.toFloat()
            val unit = SquirclePath.cornerUnitSideForSpan(w, h, span)
            val points = SquirclePath.sampleRectSquirclePoints(w, h, SquirclePath.DEFAULT_CURVATURE, unit)
            assertTrue(points.size >= 180)
            for ((x, y) in points) {
                assertTrue("x=$x out of bounds for ${span.code}", x in -0.01f..(w + 0.01f))
                assertTrue("y=$y out of bounds for ${span.code}", y in -0.01f..(h + 0.01f))
            }
        }

        // Verify 2x2 uses compact 0.58 corner unit while 2x1/1x2 use short side (320 / 372)
        assertEquals(320f, SquirclePath.cornerUnitSideForSpan(880f, 320f, HyperIconProtocol.IconSpan.SPAN_2X1), 0.01f)
        assertEquals(372f, SquirclePath.cornerUnitSideForSpan(372f, 880f, HyperIconProtocol.IconSpan.SPAN_1X2), 0.01f)
        assertEquals(880f * 0.58f, SquirclePath.cornerUnitSideForSpan(880f, 880f, HyperIconProtocol.IconSpan.SPAN_2X2), 0.01f)
    }

    @Test
    fun `computePresetTransform computes rectangular FILL and SAFE_85 scales accurately for 2x1 canvas`() {
        // 1000x1000 square image into 880x320 (2x1) canvas:
        // baseScale = 320/1000 = 0.32, coverScale = 880/1000 = 0.88 -> FILL scale = 2.75
        val fillSquareToWide = IconCropRenderer.computePresetTransform(
            sourceWidth = 1000,
            sourceHeight = 1000,
            canvasWidth = 880f,
            canvasHeight = 320f,
            preset = CropPreset.FILL,
        )
        assertEquals(2.75f, fillSquareToWide.scale, 0.0001f)

        // 880x320 image into 880x320 canvas -> FILL scale = 1.0
        val fillExact = IconCropRenderer.computePresetTransform(
            sourceWidth = 880,
            sourceHeight = 320,
            canvasWidth = 880f,
            canvasHeight = 320f,
            preset = CropPreset.FILL,
        )
        assertEquals(1.0f, fillExact.scale, 0.0001f)

        val safe = IconCropRenderer.computePresetTransform(
            sourceWidth = 1000,
            sourceHeight = 1000,
            canvasWidth = 880f,
            canvasHeight = 320f,
            preset = CropPreset.SAFE_85,
        )
        assertEquals(0.85f, safe.scale, 0.0001f)
    }

    @Test
    fun `analyzeBorderColor distinguishes uniform solid border from complex multi-color border`() {
        val w = 100
        val h = 100
        val solidColor = 0xFF007AFF.toInt()
        val solidPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 25..75 && y in 25..75) 0xFFFFFFFF.toInt() else solidColor
        }
        val solidAnalysis = EdgeColorExtractor.analyzeBorderColor(solidPixels, w, h)
        assertEquals("#007AFF", EdgeColorExtractor.argbToHex(solidAnalysis.dominantArgb))
        assertTrue("Expected high uniformity, got ${solidAnalysis.uniformity}", solidAnalysis.uniformity >= 0.99f)

        val noisyPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            when {
                (x + y) % 3 == 0 -> 0xFFFF3B30.toInt()
                (x + y) % 3 == 1 -> 0xFF34C759.toInt()
                else -> 0xFF5856D6.toInt()
            }
        }
        val noisyAnalysis = EdgeColorExtractor.analyzeBorderColor(noisyPixels, w, h)
        assertTrue("Expected low uniformity, got ${noisyAnalysis.uniformity}", noisyAnalysis.uniformity < 0.5f)
    }
}
