package com.hypericon.app.ui.crop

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
}
