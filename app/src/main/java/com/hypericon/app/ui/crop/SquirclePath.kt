package com.hypericon.app.ui.crop

import android.graphics.Path
import com.hypericon.app.data.HyperIconProtocol
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * Superellipse (squircle) geometry matching HyperOS 4 launcher icon silhouettes.
 * Supports both `1x1` square icons and rectangular multi-span (`2x1`, `1x2`, `2x2`)
 * Huaron Grid cards with isometric non-stretched corners.
 */
object SquirclePath {

    const val MIN_CURVATURE = 0.15f
    const val DEFAULT_CURVATURE = 0.24f
    const val MAX_CURVATURE = 0.40f
    private const val SPAN_2X2_CORNER_RATIO = 0.58f

    /**
     * Maps user-tunable curvature in [0.15f, 0.40f] monotonically to superellipse exponent `n`:
     * 0.15f -> ~7.2 (sharper corners), 0.24f -> ~4.6 (HyperOS 4 default), 0.40f -> ~2.5 (rounder).
     */
    fun curvatureToExponent(curvature: Float): Double {
        val clamped = curvature.coerceIn(MIN_CURVATURE, MAX_CURVATURE)
        val t = ((clamped - MIN_CURVATURE) / (MAX_CURVATURE - MIN_CURVATURE)).toDouble()
        return 7.2 * (2.5 / 7.2).pow(t.pow(0.85))
    }

    /**
     * Computes the corner unit cell side length for balanced visual curvature across all spans:
     * - `1x1`, `2x1`, `1x2`: `min(width, height)` (`1x1` cell side) so corners match `1x1` icons.
     * - `2x2`: `0.58 * min(width, height)` so `2x2` widgets keep HyperOS 4 card corners instead of becoming bloated circles.
     */
    fun cornerUnitSideForSpan(
        width: Float,
        height: Float,
        span: HyperIconProtocol.IconSpan,
    ): Float {
        val shortSide = min(width, height).coerceAtLeast(1f)
        return when (span) {
            HyperIconProtocol.IconSpan.SPAN_2X2 -> shortSide * SPAN_2X2_CORNER_RATIO
            else -> shortSide
        }
    }

    fun sampleSquirclePoints(
        size: Float,
        curvature: Float,
        steps: Int = 180,
    ): List<Pair<Float, Float>> {
        if (size <= 0f || steps < 4) return emptyList()
        val half = size / 2f
        val exp = 2.0 / curvatureToExponent(curvature)
        val points = ArrayList<Pair<Float, Float>>(steps)
        for (i in 0 until steps) {
            val theta = (2.0 * PI * i) / steps
            val c = cos(theta)
            val s = sin(theta)
            val x = half + (half * sign(c) * abs(c).pow(exp)).toFloat()
            val y = half + (half * sign(s) * abs(s).pow(exp)).toFloat()
            points.add(x to y)
        }
        return points
    }

    fun sampleRectSquirclePoints(
        width: Float,
        height: Float,
        curvature: Float,
        cornerUnitSide: Float = min(width, height),
        stepsPerQuadrant: Int = 45,
    ): List<Pair<Float, Float>> {
        if (width <= 0f || height <= 0f || stepsPerQuadrant < 2) return emptyList()
        val shortSide = min(width, height)
        val unit = cornerUnitSide.coerceIn(1f, shortSide)
        if (abs(width - height) < 0.01f && abs(unit - width) < 0.01f) {
            return sampleSquirclePoints(width, curvature, stepsPerQuadrant * 4)
        }

        val half = unit / 2f
        val dx = (width - unit).coerceAtLeast(0f)
        val dy = (height - unit).coerceAtLeast(0f)
        val exp = 2.0 / curvatureToExponent(curvature)
        val points = ArrayList<Pair<Float, Float>>(stepsPerQuadrant * 4 + 4)

        // Traverse 4 quadrants smoothly around (0..width, 0..height), translating each corner outward:
        // Q0 [0, pi/2]: bottom-right; Q1 [pi/2, pi]: bottom-left;
        // Q2 [pi, 3pi/2]: top-left; Q3 [3pi/2, 2pi]: top-right.
        val quadrantOffsets = arrayOf(
            dx to dy, // Q0: bottom-right
            0f to dy, // Q1: bottom-left
            0f to 0f, // Q2: top-left
            dx to 0f, // Q3: top-right
        )

        for (q in 0 until 4) {
            val (ox, oy) = quadrantOffsets[q]
            val startAngle = q * (PI / 2.0)
            for (s in 0..stepsPerQuadrant) {
                val theta = startAngle + (PI / 2.0) * (s.toDouble() / stepsPerQuadrant)
                val c = cos(theta)
                val sn = sin(theta)
                val x = ox + half + (half * sign(c) * abs(c).pow(exp)).toFloat()
                val y = oy + half + (half * sign(sn) * abs(sn).pow(exp)).toFloat()
                points.add(x to y)
            }
        }
        return points
    }

    fun buildAndroidSquirclePath(size: Float, curvature: Float): Path {
        val path = Path()
        val points = sampleSquirclePoints(size, curvature)
        if (points.isEmpty()) return path
        path.moveTo(points[0].first, points[0].second)
        for (i in 1 until points.size) {
            path.lineTo(points[i].first, points[i].second)
        }
        path.close()
        return path
    }

    fun buildAndroidSquirclePath(
        width: Float,
        height: Float,
        curvature: Float,
        cornerUnitSide: Float = min(width, height),
    ): Path {
        val path = Path()
        val points = sampleRectSquirclePoints(width, height, curvature, cornerUnitSide)
        if (points.isEmpty()) return path
        path.moveTo(points[0].first, points[0].second)
        for (i in 1 until points.size) {
            path.lineTo(points[i].first, points[i].second)
        }
        path.close()
        return path
    }
}
