package com.hypericon.app.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.util.SizeF
import com.hypericon.app.data.HyperIconProtocol
import kotlin.math.max

/**
 * Pure heuristic mapper from launcher widget dp bounds to HyperIcon's 4 grid spans
 * (`1x1`, `2x1`, `1x2`, `2x2`).
 */
object WidgetSpanResolver {

    private const val ASPECT_THRESHOLD = 1.45f
    private const val LARGE_SQUARE_MIN_DP = 130f

    fun resolveSpan(
        widthDp: Float,
        heightDp: Float,
        fallback: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    ): HyperIconProtocol.IconSpan {
        if (widthDp <= 0f || heightDp <= 0f) {
            return fallback
        }
        val ratio = widthDp / heightDp
        return when {
            ratio >= ASPECT_THRESHOLD -> HyperIconProtocol.IconSpan.SPAN_2X1
            ratio <= 1f / ASPECT_THRESHOLD -> HyperIconProtocol.IconSpan.SPAN_1X2
            max(widthDp, heightDp) >= LARGE_SQUARE_MIN_DP -> HyperIconProtocol.IconSpan.SPAN_2X2
            else -> HyperIconProtocol.IconSpan.SPAN_1X1
        }
    }

    fun resolveFromOptions(
        options: Bundle?,
        fallback: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    ): HyperIconProtocol.IconSpan {
        if (options == null) return fallback

        val sizes = options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
        val firstValidSize = sizes?.firstOrNull { it.width > 0f && it.height > 0f }
        if (firstValidSize != null) {
            return resolveSpan(firstValidSize.width, firstValidSize.height, fallback)
        }

        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).toFloat()
        val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).toFloat()
        if (minWidth > 0f && maxHeight > 0f) {
            return resolveSpan(minWidth, maxHeight, fallback)
        }

        val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0).toFloat()
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0).toFloat()
        if (maxWidth > 0f && minHeight > 0f) {
            return resolveSpan(maxWidth, minHeight, fallback)
        }

        return fallback
    }
}
