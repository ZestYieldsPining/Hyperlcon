package com.hypericon.app.ui.crop

import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * Superellipse (squircle) geometry matching HyperOS 4 launcher icon silhouettes.
 * The same Android [Path] feeds both the Compose preview mask and the 512x512 PNG baker.
 */
object SquirclePath {

    const val MIN_CURVATURE = 0.15f
    const val DEFAULT_CURVATURE = 0.24f
    const val MAX_CURVATURE = 0.40f

    /**
     * Maps user-tunable curvature in [0.15f, 0.40f] monotonically to superellipse exponent `n`:
     * 0.15f -> ~7.2 (sharper corners), 0.24f -> ~4.6 (HyperOS 4 default), 0.40f -> ~2.5 (rounder).
     */
    fun curvatureToExponent(curvature: Float): Double {
        val clamped = curvature.coerceIn(MIN_CURVATURE, MAX_CURVATURE)
        val t = ((clamped - MIN_CURVATURE) / (MAX_CURVATURE - MIN_CURVATURE)).toDouble()
        return 7.2 * (2.5 / 7.2).pow(t.pow(0.85))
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
}
