package com.hypericon.app.ui.crop

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts the dominant opaque color along the border of an icon image
 * so transparent-edge or white-line logos can be padded seamlessly.
 */
object EdgeColorExtractor {

    private const val DEFAULT_FALLBACK_ARGB = 0xFFFFFFFF.toInt()

    fun extractEdgeDominantColorArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        fallbackArgb: Int = DEFAULT_FALLBACK_ARGB,
    ): Int {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return fallbackArgb
        }

        val borderThicknessX = max(2, (width * 0.04f).toInt())
        val borderThicknessY = max(2, (height * 0.04f).toInt())

        val counts = HashMap<Int, Int>()
        val sumR = HashMap<Int, Long>()
        val sumG = HashMap<Int, Long>()
        val sumB = HashMap<Int, Long>()

        for (y in 0 until height) {
            val inYBorder = y < borderThicknessY || y >= height - borderThicknessY
            for (x in 0 until width) {
                if (!inYBorder && x >= borderThicknessX && x < width - borderThicknessX) {
                    continue
                }
                val argb = pixels[y * width + x]
                val alpha = (argb ushr 24) and 0xFF
                if (alpha < 128) continue

                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val bucket = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)

                counts[bucket] = (counts[bucket] ?: 0) + 1
                sumR[bucket] = (sumR[bucket] ?: 0L) + r
                sumG[bucket] = (sumG[bucket] ?: 0L) + g
                sumB[bucket] = (sumB[bucket] ?: 0L) + b
            }
        }

        if (counts.isEmpty()) return fallbackArgb

        var bestBucket = -1
        var bestCount = 0
        for ((bucket, count) in counts) {
            if (count > bestCount) {
                bestCount = count
                bestBucket = bucket
            }
        }
        if (bestBucket < 0 || bestCount <= 0) return fallbackArgb

        val avgR = ((sumR[bestBucket] ?: 0L) / bestCount).toInt().coerceIn(0, 255)
        val avgG = ((sumG[bestBucket] ?: 0L) / bestCount).toInt().coerceIn(0, 255)
        val avgB = ((sumB[bestBucket] ?: 0L) / bestCount).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
    }

    fun extractEdgeDominantColor(bitmap: Bitmap): Int {
        val maxDim = max(bitmap.width, bitmap.height)
        val sampleBitmap = if (maxDim > 256) {
            val scale = 256f / maxDim
            val targetW = max(1, (bitmap.width * scale).toInt())
            val targetH = max(1, (bitmap.height * scale).toInt())
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }

        return try {
            val w = sampleBitmap.width
            val h = sampleBitmap.height
            val pixels = IntArray(w * h)
            sampleBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            extractEdgeDominantColorArgb(pixels, w, h)
        } finally {
            if (sampleBitmap !== bitmap) {
                sampleBitmap.recycle()
            }
        }
    }

    fun argbToHex(argb: Int): String {
        val rgb = argb and 0x00FFFFFF
        return String.format("#%06X", rgb)
    }

    fun parseHexOrDefault(hex: String, defaultArgb: Int = DEFAULT_FALLBACK_ARGB): Int {
        val cleaned = hex.trim().removePrefix("#")
        if (cleaned.length != 6) return defaultArgb
        val rgb = cleaned.toIntOrNull(16) ?: return defaultArgb
        return (0xFF shl 24) or min(0xFFFFFF, max(0, rgb))
    }
}
