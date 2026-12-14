package com.hypericon.app.ui.crop

import com.hypericon.app.data.HyperIconProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `shouldUseHorizontalEdgeExtension accepts vertical gradient squircle icon and rejects striped photo`() {
        val side = 120
        val squirclePixels = IntArray(side * side) { idx ->
            val x = idx % side
            val y = idx / side
            val inCornerCut = (x + y < 14) || ((side - 1 - x) + y < 14) ||
                (x + (side - 1 - y) < 14) || ((side - 1 - x) + (side - 1 - y) < 14)
            when {
                inCornerCut -> 0x00000000
                x in 40..80 && y in 40..80 -> 0xFFFFFFFF.toInt() // white center glyph
                else -> {
                    val t = y.toFloat() / (side - 1)
                    val g = (220 - 80 * t).toInt()
                    (0xFF shl 24) or (30 shl 16) or (g shl 8) or 40
                }
            }
        }
        assertTrue(AdaptiveLargeIconGenerator.shouldUseHorizontalEdgeExtension(squirclePixels, side, side))

        val stripedPhoto = IntArray(side * side) { idx ->
            val x = idx % side
            val y = idx / side
            if (x < side / 2) {
                (0xFF shl 24) or (((y * 7) and 0xFF) shl 16) or 40
            } else {
                (0xFF shl 24) or (20 shl 16) or (((x * 9) and 0xFF) shl 8) or 220
            }
        }
        assertFalse(AdaptiveLargeIconGenerator.shouldUseHorizontalEdgeExtension(stripedPhoto, side, side))
    }

    @Test
    fun `composeSeamlessHorizontalPixels extends vertical gradient full-bleed with opaque corners and intact center glyph`() {
        val srcSide = 320
        val outW = 880
        val outH = 320
        val topGreen = 0xFF5CE040.toInt()
        val botGreen = 0xFF1AAD19.toInt()
        val src = IntArray(srcSide * srcSide) { idx ->
            val x = idx % srcSide
            val y = idx / srcSide
            val inCornerCut = (x + y < 32) || ((srcSide - 1 - x) + y < 32) ||
                (x + (srcSide - 1 - y) < 32) || ((srcSide - 1 - x) + (srcSide - 1 - y) < 32)
            when {
                inCornerCut -> 0x00000000
                x in 130..190 && y in 130..190 -> 0xFFFFFFFF.toInt()
                else -> if (y < srcSide / 2) topGreen else botGreen
            }
        }

        val out = AdaptiveLargeIconGenerator.composeSeamlessHorizontalPixels(src, srcSide, srcSide, outW, outH)
        assertEquals(outW * outH, out.size)

        // All pixels including corners must be 100% opaque
        assertTrue(out.all { ((it ushr 24) and 0xFF) == 255 })
        // Top row left & right wings continue topGreen
        assertEquals(topGreen, out[10 * outW + 0])
        assertEquals(topGreen, out[10 * outW + (outW - 1)])
        // Bottom row left & right wings continue botGreen
        assertEquals(botGreen, out[(outH - 10) * outW + 0])
        assertEquals(botGreen, out[(outH - 10) * outW + (outW - 1)])
        // Center glyph preserved un-stretched
        assertEquals(0xFFFFFFFF.toInt(), out[160 * outW + 440])
    }

    @Test
    fun `composeSeamlessVerticalPixels extends top and bottom columns cleanly for 1x2`() {
        val srcSide = 372
        val outW = 372
        val outH = 880
        val topBlue = 0xFF1677FF.toInt()
        val botBlue = 0xFF0A47A9.toInt()
        val src = IntArray(srcSide * srcSide) { idx ->
            val x = idx % srcSide
            val y = idx / srcSide
            val inCornerCut = (x + y < 32) || ((srcSide - 1 - x) + y < 32) ||
                (x + (srcSide - 1 - y) < 32) || ((srcSide - 1 - x) + (srcSide - 1 - y) < 32)
            when {
                inCornerCut -> 0x00000000
                x in 140..230 && y in 140..230 -> 0xFFFFFFFF.toInt()
                else -> if (y < srcSide / 2) topBlue else botBlue
            }
        }

        val out = AdaptiveLargeIconGenerator.composeSeamlessVerticalPixels(src, srcSide, srcSide, outW, outH)
        assertEquals(outW * outH, out.size)
        assertTrue(out.all { ((it ushr 24) and 0xFF) == 255 })
        assertEquals(topBlue, out[0 * outW + 186])
        assertEquals(botBlue, out[(outH - 1) * outW + 186])
        assertEquals(0xFFFFFFFF.toInt(), out[(outH / 2) * outW + 186])
    }

    @Test
    fun `fillTransparentCornersPixels fills corner notches seamlessly while preserving center`() {
        val side = 120
        val bgBlue = 0xFF1296DB.toInt()
        val centerWhite = 0xFFFFFFFF.toInt()
        val pixels = IntArray(side * side) { idx ->
            val x = idx % side
            val y = idx / side
            val inCorner = (x + y < 20) || ((side - 1 - x) + y < 20) ||
                (x + (side - 1 - y) < 20) || ((side - 1 - x) + (side - 1 - y) < 20)
            when {
                inCorner -> 0x00000000
                x in 40..80 && y in 40..80 -> centerWhite
                else -> bgBlue
            }
        }

        val filled = AdaptiveLargeIconGenerator.fillTransparentCornersPixels(pixels, side, side)
        assertTrue(filled.all { ((it ushr 24) and 0xFF) == 255 })
        assertEquals(bgBlue, filled[0])
        assertEquals(bgBlue, filled[side - 1])
        assertEquals(bgBlue, filled[(side - 1) * side])
        assertEquals(centerWhite, filled[(side / 2) * side + (side / 2)])
    }
}
