package com.hypericon.app.ui.crop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import com.hypericon.app.data.HyperIconProtocol
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class OpaqueBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

/**
 * Composes full-bleed `2x1`, `1x2`, and `2x2` HyperOS 4 `large_icons` cards
 * with zero "1x1 icon inside a box" framing:
 * - `2x2`: full-bleed edge-to-edge with corner inpainting so native `enableIconMask` cuts clean corners.
 * - `2x1` / `1x2`: adaptive layer expansion, seamless row/column gradient wing extension for uniform/gradient icons,
 *   or full-bleed center-crop for photographic/complex artwork.
 */
object AdaptiveLargeIconGenerator {

    private const val OPAQUE_ALPHA_SCAN = 200
    private const val SOLID_ALPHA = 245

    fun generateFromAppOrCustom1x1(
        context: Context,
        packageName: String,
        custom1x1File: File?,
        span: HyperIconProtocol.IconSpan,
        applySquircleMask: Boolean = false,
        curvature: Float = SquirclePath.DEFAULT_CURVATURE,
    ): ByteArray {
        require(span != HyperIconProtocol.IconSpan.SPAN_1X1) { "1x1 icons do not use AdaptiveLargeIconGenerator" }

        if (custom1x1File != null && custom1x1File.isFile) {
            val customBitmap = BitmapFactory.decodeFile(custom1x1File.absolutePath)
            if (customBitmap != null) {
                return try {
                    composeFromSquareBitmap(
                        source = customBitmap,
                        span = span,
                        applySquircleMask = applySquircleMask,
                        curvature = curvature,
                    )
                } finally {
                    customBitmap.recycle()
                }
            }
        }

        val drawable = context.packageManager.getApplicationIcon(packageName)
        if (drawable is AdaptiveIconDrawable) {
            return composeFromAdaptiveLayers(
                background = drawable.background,
                foreground = drawable.foreground,
                span = span,
                applySquircleMask = applySquircleMask,
                curvature = curvature,
            )
        }

        val rendered = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(rendered)
            drawable.setBounds(0, 0, rendered.width, rendered.height)
            drawable.draw(canvas)
            composeFromSquareBitmap(
                source = rendered,
                span = span,
                applySquircleMask = applySquircleMask,
                curvature = curvature,
            )
        } finally {
            rendered.recycle()
        }
    }

    fun composeFromAdaptiveLayers(
        background: Drawable?,
        foreground: Drawable?,
        span: HyperIconProtocol.IconSpan,
        applySquircleMask: Boolean = false,
        curvature: Float = SquirclePath.DEFAULT_CURVATURE,
    ): ByteArray {
        require(span != HyperIconProtocol.IconSpan.SPAN_1X1) { "1x1 icons do not use AdaptiveLargeIconGenerator" }

        val outW = span.exportWidth
        val outH = span.exportHeight
        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

        try {
            val canvas = Canvas(output)
            canvas.drawColor(0xFFFFFFFF.toInt())

            if (background != null) {
                val bgSample = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                try {
                    val bgCanvas = Canvas(bgSample)
                    background.setBounds(0, 0, bgSample.width, bgSample.height)
                    background.draw(bgCanvas)

                    val coverMatrix = computeCenterCropMatrix(
                        srcWidth = bgSample.width.toFloat(),
                        srcHeight = bgSample.height.toFloat(),
                        dstWidth = outW.toFloat(),
                        dstHeight = outH.toFloat(),
                    )
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                    canvas.drawBitmap(bgSample, coverMatrix, paint)
                } finally {
                    bgSample.recycle()
                }
            }

            if (foreground != null) {
                val fgSize = when (span) {
                    HyperIconProtocol.IconSpan.SPAN_2X2 -> outW * 1.50f
                    HyperIconProtocol.IconSpan.SPAN_2X1 -> outH * 1.46f
                    HyperIconProtocol.IconSpan.SPAN_1X2 -> outW * 1.46f
                    HyperIconProtocol.IconSpan.SPAN_1X1 -> outW.toFloat()
                }.roundToInt().coerceAtLeast(1)

                val left = (outW - fgSize) / 2
                val top = (outH - fgSize) / 2
                foreground.setBounds(left, top, left + fgSize, top + fgSize)
                foreground.draw(canvas)
            }

            if (applySquircleMask) {
                applySpanSquircleMask(output, span, curvature)
            }

            return encodePng(output)
        } finally {
            output.recycle()
        }
    }

    fun composeFromSquareBitmap(
        source: Bitmap,
        span: HyperIconProtocol.IconSpan,
        applySquircleMask: Boolean = false,
        curvature: Float = SquirclePath.DEFAULT_CURVATURE,
    ): ByteArray {
        require(span != HyperIconProtocol.IconSpan.SPAN_1X1) { "1x1 icons do not use AdaptiveLargeIconGenerator" }

        val srcPixels = IntArray(source.width * source.height)
        source.getPixels(srcPixels, 0, source.width, 0, 0, source.width, source.height)
        val bounds = findOpaqueBounds(srcPixels, source.width, source.height)
        val cropped = Bitmap.createBitmap(source, bounds.left, bounds.top, bounds.width, bounds.height)

        try {
            val outW = span.exportWidth
            val outH = span.exportHeight
            val output = when (span) {
                HyperIconProtocol.IconSpan.SPAN_2X2 -> composeFullBleed2x2(cropped, outW, outH)
                HyperIconProtocol.IconSpan.SPAN_2X1 -> composeHorizontal2x1(cropped, outW, outH)
                HyperIconProtocol.IconSpan.SPAN_1X2 -> composeVertical1x2(cropped, outW, outH)
                HyperIconProtocol.IconSpan.SPAN_1X1 -> composeFullBleed2x2(cropped, outW, outH)
            }
            return try {
                if (applySquircleMask) {
                    applySpanSquircleMask(output, span, curvature)
                }
                encodePng(output)
            } finally {
                output.recycle()
            }
        } finally {
            if (cropped !== source) {
                cropped.recycle()
            }
        }
    }

    private fun composeFullBleed2x2(cropped: Bitmap, outW: Int, outH: Int): Bitmap {
        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val matrix = computeCenterCropMatrix(
            srcWidth = cropped.width.toFloat(),
            srcHeight = cropped.height.toFloat(),
            dstWidth = outW.toFloat(),
            dstHeight = outH.toFloat(),
        )
        canvas.drawBitmap(cropped, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        val pixels = IntArray(outW * outH)
        output.getPixels(pixels, 0, outW, 0, 0, outW, outH)
        val filled = fillTransparentCornersPixels(pixels, outW, outH)
        output.setPixels(filled, 0, outW, 0, 0, outW, outH)
        return output
    }

    private fun composeHorizontal2x1(cropped: Bitmap, outW: Int, outH: Int): Bitmap {
        val tileSide = outH
        val tile = renderFitSquare(cropped, tileSide)
        try {
            val tilePixels = IntArray(tileSide * tileSide)
            tile.getPixels(tilePixels, 0, tileSide, 0, 0, tileSide, tileSide)
            if (shouldUseHorizontalEdgeExtension(tilePixels, tileSide, tileSide)) {
                val outPixels = composeSeamlessHorizontalPixels(tilePixels, tileSide, tileSide, outW, outH)
                return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
                    setPixels(outPixels, 0, outW, 0, 0, outW, outH)
                }
            }
        } finally {
            tile.recycle()
        }
        return composeFullBleedCover(cropped, outW, outH)
    }

    private fun composeVertical1x2(cropped: Bitmap, outW: Int, outH: Int): Bitmap {
        val tileSide = outW
        val tile = renderFitSquare(cropped, tileSide)
        try {
            val tilePixels = IntArray(tileSide * tileSide)
            tile.getPixels(tilePixels, 0, tileSide, 0, 0, tileSide, tileSide)
            if (shouldUseVerticalEdgeExtension(tilePixels, tileSide, tileSide)) {
                val outPixels = composeSeamlessVerticalPixels(tilePixels, tileSide, tileSide, outW, outH)
                return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
                    setPixels(outPixels, 0, outW, 0, 0, outW, outH)
                }
            }
        } finally {
            tile.recycle()
        }
        return composeFullBleedCover(cropped, outW, outH)
    }

    private fun composeFullBleedCover(cropped: Bitmap, outW: Int, outH: Int): Bitmap {
        val insetX = if (hasCornerTransparency(cropped)) (cropped.width * 0.06f).toInt() else 0
        val insetY = if (hasCornerTransparency(cropped)) (cropped.height * 0.06f).toInt() else 0
        val usableW = (cropped.width - insetX * 2).coerceAtLeast(1)
        val usableH = (cropped.height - insetY * 2).coerceAtLeast(1)
        val trimmed = if (insetX > 0 || insetY > 0) {
            Bitmap.createBitmap(cropped, insetX, insetY, usableW, usableH)
        } else {
            cropped
        }
        return try {
            val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val matrix = computeCenterCropMatrix(
                srcWidth = trimmed.width.toFloat(),
                srcHeight = trimmed.height.toFloat(),
                dstWidth = outW.toFloat(),
                dstHeight = outH.toFloat(),
            )
            canvas.drawBitmap(trimmed, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
            val pixels = IntArray(outW * outH)
            output.getPixels(pixels, 0, outW, 0, 0, outW, outH)
            val filled = fillTransparentCornersPixels(pixels, outW, outH)
            output.setPixels(filled, 0, outW, 0, 0, outW, outH)
            output
        } finally {
            if (trimmed !== cropped) {
                trimmed.recycle()
            }
        }
    }

    private fun renderFitSquare(src: Bitmap, side: Int): Bitmap {
        val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        val scale = min(side.toFloat() / src.width.toFloat(), side.toFloat() / src.height.toFloat())
        val matrix = Matrix().apply {
            postTranslate(-src.width / 2f, -src.height / 2f)
            postScale(scale, scale)
            postTranslate(side / 2f, side / 2f)
        }
        canvas.drawBitmap(src, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        return square
    }

    private fun hasCornerTransparency(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val pts = arrayOf(
            0 to 0,
            (w - 1) to 0,
            0 to (h - 1),
            (w - 1) to (h - 1),
        )
        return pts.any { (x, y) -> ((bitmap.getPixel(x, y) ushr 24) and 0xFF) < 220 }
    }

    internal fun computeCenterCropMatrix(
        srcWidth: Float,
        srcHeight: Float,
        dstWidth: Float,
        dstHeight: Float,
    ): Matrix {
        val matrix = Matrix()
        if (srcWidth <= 0f || srcHeight <= 0f || dstWidth <= 0f || dstHeight <= 0f) {
            return matrix
        }
        val scale = max(dstWidth / srcWidth, dstHeight / srcHeight)
        matrix.postTranslate(-srcWidth / 2f, -srcHeight / 2f)
        matrix.postScale(scale, scale)
        matrix.postTranslate(dstWidth / 2f, dstHeight / 2f)
        return matrix
    }

    internal fun findOpaqueBounds(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = OPAQUE_ALPHA_SCAN,
    ): OpaqueBounds {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return OpaqueBounds(0, 0, max(1, width), max(1, height))
        }
        scanOpaqueBounds(pixels, width, height, alphaThreshold)?.let { return it }
        scanOpaqueBounds(pixels, width, height, 32)?.let { return it }
        return OpaqueBounds(0, 0, width, height)
    }

    private fun scanOpaqueBounds(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int,
    ): OpaqueBounds? {
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val a = (pixels[rowOffset + x] ushr 24) and 0xFF
                if (a >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return OpaqueBounds(minX, minY, maxX + 1, maxY + 1)
    }

    internal fun shouldUseHorizontalEdgeExtension(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        if (width < 8 || height < 8 || pixels.size < width * height) return false
        val yStart = (height * 0.15f).toInt().coerceIn(0, height - 1)
        val yEnd = (height * 0.85f).toInt().coerceIn(yStart + 1, height)
        val safeInset = max(2, width / 36)

        var goodRows = 0
        var prevLeft = -1
        var prevRight = -1

        for (y in yStart until yEnd) {
            val rowOffset = y * width
            var firstX = -1
            for (x in 0 until (width / 2)) {
                if (((pixels[rowOffset + x] ushr 24) and 0xFF) >= 220) {
                    firstX = x
                    break
                }
            }
            var lastX = -1
            for (x in (width - 1) downTo (width / 2)) {
                if (((pixels[rowOffset + x] ushr 24) and 0xFF) >= 220) {
                    lastX = x
                    break
                }
            }
            if (firstX < 0 || lastX < 0) continue

            val sxL = (firstX + safeInset).coerceAtMost(width / 3)
            val sxR = (lastX - safeInset).coerceAtLeast((width * 2) / 3)
            val leftCol = sampleHorizontalStrip(pixels, rowOffset, sxL, min(width - 1, sxL + 2))
            val rightCol = sampleHorizontalStrip(pixels, rowOffset, max(0, sxR - 2), sxR)

            val lrDist = manhattanRgbDist(leftCol, rightCol)
            val smooth = prevLeft == -1 ||
                (manhattanRgbDist(leftCol, prevLeft) <= 24 && manhattanRgbDist(rightCol, prevRight) <= 24)
            if (lrDist <= 54 && smooth) {
                goodRows++
            }
            prevLeft = leftCol
            prevRight = rightCol
        }

        val totalRows = (yEnd - yStart).coerceAtLeast(1)
        return goodRows.toFloat() / totalRows.toFloat() >= 0.72f
    }

    internal fun shouldUseVerticalEdgeExtension(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        if (width < 8 || height < 8 || pixels.size < width * height) return false
        val xStart = (width * 0.15f).toInt().coerceIn(0, width - 1)
        val xEnd = (width * 0.85f).toInt().coerceIn(xStart + 1, width)
        val safeInset = max(2, height / 36)

        val topSamples = ArrayList<Int>(xEnd - xStart)
        val botSamples = ArrayList<Int>(xEnd - xStart)
        var smoothCols = 0
        var prevTop = -1
        var prevBot = -1

        for (x in xStart until xEnd) {
            var firstY = -1
            for (y in 0 until (height / 2)) {
                if (((pixels[y * width + x] ushr 24) and 0xFF) >= 220) {
                    firstY = y
                    break
                }
            }
            var lastY = -1
            for (y in (height - 1) downTo (height / 2)) {
                if (((pixels[y * width + x] ushr 24) and 0xFF) >= 220) {
                    lastY = y
                    break
                }
            }
            if (firstY < 0 || lastY < 0) continue

            val syT = (firstY + safeInset).coerceAtMost(height / 3)
            val syB = (lastY - safeInset).coerceAtLeast((height * 2) / 3)
            val topCol = sampleVerticalStrip(pixels, width, x, syT, min(height - 1, syT + 2))
            val botCol = sampleVerticalStrip(pixels, width, x, max(0, syB - 2), syB)
            topSamples.add(topCol)
            botSamples.add(botCol)

            if (prevTop == -1 ||
                (manhattanRgbDist(topCol, prevTop) <= 24 && manhattanRgbDist(botCol, prevBot) <= 24)
            ) {
                smoothCols++
            }
            prevTop = topCol
            prevBot = botCol
        }

        val totalCols = (xEnd - xStart).coerceAtLeast(1)
        if (topSamples.size < (totalCols * 0.72f)) return false
        if (smoothCols.toFloat() / totalCols.toFloat() < 0.72f) return false

        val avgTop = averageRgb(topSamples)
        val avgBot = averageRgb(botSamples)
        var consistent = 0
        for (i in topSamples.indices) {
            if (manhattanRgbDist(topSamples[i], avgTop) <= 48 &&
                manhattanRgbDist(botSamples[i], avgBot) <= 48
            ) {
                consistent++
            }
        }
        return consistent.toFloat() / totalCols.toFloat() >= 0.72f
    }

    internal fun composeSeamlessHorizontalPixels(
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        outW: Int,
        outH: Int,
    ): IntArray {
        val out = IntArray(outW * outH)
        if (srcW <= 0 || srcH <= 0 || outW <= 0 || outH <= 0) return out

        val offsetX = (outW - srcW) / 2
        val safeInset = max(4, srcW / 36)
        val blendWidth = max(6, srcW / 24)
        val minSpanWidth = max(12, srcW / 4)

        val rowSafeLeft = IntArray(srcH) { -1 }
        val rowSafeRight = IntArray(srcH) { -1 }
        val rowLeftCol = IntArray(srcH)
        val rowRightCol = IntArray(srcH)
        val rowValid = BooleanArray(srcH)

        for (y in 0 until srcH) {
            val rowOffset = y * srcW
            var firstOpaque = -1
            for (x in 0 until srcW) {
                if (((srcPixels[rowOffset + x] ushr 24) and 0xFF) >= SOLID_ALPHA) {
                    firstOpaque = x
                    break
                }
            }
            var lastOpaque = -1
            for (x in (srcW - 1) downTo 0) {
                if (((srcPixels[rowOffset + x] ushr 24) and 0xFF) >= SOLID_ALPHA) {
                    lastOpaque = x
                    break
                }
            }
            if (firstOpaque >= 0 && lastOpaque - firstOpaque >= minSpanWidth) {
                val sl = (firstOpaque + safeInset).coerceAtMost(srcW / 2 - 2)
                val sr = (lastOpaque - safeInset).coerceAtLeast(srcW / 2 + 2)
                rowSafeLeft[y] = sl
                rowSafeRight[y] = sr
                rowLeftCol[y] = sampleHorizontalStrip(srcPixels, rowOffset, sl, min(sr, sl + 3))
                rowRightCol[y] = sampleHorizontalStrip(srcPixels, rowOffset, max(sl, sr - 3), sr)
                rowValid[y] = true
            }
        }

        fillInvalidRowsFromNearest(srcH, rowValid, rowSafeLeft, rowSafeRight, rowLeftCol, rowRightCol, srcW)

        val rowsToCopy = min(srcH, outH)
        for (y in 0 until outH) {
            val srcY = y.coerceAtMost(rowsToCopy - 1)
            val safeLeft = rowSafeLeft[srcY]
            val safeRight = rowSafeRight[srcY]
            val leftCol = rowLeftCol[srcY]
            val rightCol = rowRightCol[srcY]
            val midCol = lerpArgb(leftCol, rightCol, 0.5f)
            val outRowOffset = y * outW
            val srcRowOffset = srcY * srcW

            for (x in 0 until outW) {
                val sx = x - offsetX
                out[outRowOffset + x] = when {
                    sx < 0 || sx < safeLeft -> leftCol
                    sx >= srcW || sx > safeRight -> rightCol
                    else -> {
                        val rawSrc = srcPixels[srcRowOffset + sx]
                        val srcOverLeft = compositeOver(rawSrc, leftCol)
                        val srcOverRight = compositeOver(rawSrc, rightCol)
                        when {
                            sx < safeLeft + blendWidth -> {
                                val t = (sx - safeLeft).toFloat() / blendWidth.toFloat()
                                lerpArgb(leftCol, srcOverLeft, t)
                            }
                            sx > safeRight - blendWidth -> {
                                val t = (safeRight - sx).toFloat() / blendWidth.toFloat()
                                lerpArgb(rightCol, srcOverRight, t)
                            }
                            else -> compositeOver(rawSrc, midCol)
                        }
                    }
                }
            }
        }
        return out
    }

    internal fun composeSeamlessVerticalPixels(
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        outW: Int,
        outH: Int,
    ): IntArray {
        val out = IntArray(outW * outH)
        if (srcW <= 0 || srcH <= 0 || outW <= 0 || outH <= 0) return out

        val offsetY = (outH - srcH) / 2
        val safeInset = max(4, srcH / 36)
        val blendHeight = max(6, srcH / 24)
        val minSpanHeight = max(12, srcH / 4)

        val colSafeTop = IntArray(srcW) { -1 }
        val colSafeBot = IntArray(srcW) { -1 }
        val colTopCol = IntArray(srcW)
        val colBotCol = IntArray(srcW)
        val colValid = BooleanArray(srcW)

        for (x in 0 until srcW) {
            var firstOpaque = -1
            for (y in 0 until srcH) {
                if (((srcPixels[y * srcW + x] ushr 24) and 0xFF) >= SOLID_ALPHA) {
                    firstOpaque = y
                    break
                }
            }
            var lastOpaque = -1
            for (y in (srcH - 1) downTo 0) {
                if (((srcPixels[y * srcW + x] ushr 24) and 0xFF) >= SOLID_ALPHA) {
                    lastOpaque = y
                    break
                }
            }
            if (firstOpaque >= 0 && lastOpaque - firstOpaque >= minSpanHeight) {
                val st = (firstOpaque + safeInset).coerceAtMost(srcH / 2 - 2)
                val sb = (lastOpaque - safeInset).coerceAtLeast(srcH / 2 + 2)
                colSafeTop[x] = st
                colSafeBot[x] = sb
                colTopCol[x] = sampleVerticalStrip(srcPixels, srcW, x, st, min(sb, st + 3))
                colBotCol[x] = sampleVerticalStrip(srcPixels, srcW, x, max(st, sb - 3), sb)
                colValid[x] = true
            }
        }

        fillInvalidRowsFromNearest(srcW, colValid, colSafeTop, colSafeBot, colTopCol, colBotCol, srcH)

        val colsToCopy = min(srcW, outW)
        for (x in 0 until outW) {
            val srcX = x.coerceAtMost(colsToCopy - 1)
            val safeTop = colSafeTop[srcX]
            val safeBot = colSafeBot[srcX]
            val topCol = colTopCol[srcX]
            val botCol = colBotCol[srcX]
            val midCol = lerpArgb(topCol, botCol, 0.5f)

            for (y in 0 until outH) {
                val sy = y - offsetY
                out[y * outW + x] = when {
                    sy < 0 || sy < safeTop -> topCol
                    sy >= srcH || sy > safeBot -> botCol
                    else -> {
                        val rawSrc = srcPixels[sy * srcW + srcX]
                        val srcOverTop = compositeOver(rawSrc, topCol)
                        val srcOverBot = compositeOver(rawSrc, botCol)
                        when {
                            sy < safeTop + blendHeight -> {
                                val t = (sy - safeTop).toFloat() / blendHeight.toFloat()
                                lerpArgb(topCol, srcOverTop, t)
                            }
                            sy > safeBot - blendHeight -> {
                                val t = (safeBot - sy).toFloat() / blendHeight.toFloat()
                                lerpArgb(botCol, srcOverBot, t)
                            }
                            else -> compositeOver(rawSrc, midCol)
                        }
                    }
                }
            }
        }
        return out
    }

    internal fun fillTransparentCornersPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): IntArray {
        val out = pixels.copyOf()
        if (width <= 0 || height <= 0 || pixels.size < width * height) return out

        val safeInset = max(2, width / 64)
        val rowValid = BooleanArray(height)
        val rowLeftPos = IntArray(height)
        val rowRightPos = IntArray(height)
        val rowLeftCol = IntArray(height)
        val rowRightCol = IntArray(height)

        for (y in 0 until height) {
            val rowOffset = y * width
            var first = -1
            for (x in 0 until width) {
                if (((out[rowOffset + x] ushr 24) and 0xFF) >= SOLID_ALPHA) {
                    first = x
                    break
                }
            }
            var last = -1
            for (x in (width - 1) downTo 0) {
                if (((out[rowOffset + x] ushr 24) and 0xFF) >= SOLID_ALPHA) {
                    last = x
                    break
                }
            }
            if (first >= 0 && last >= first) {
                val sl = min(last, first + safeInset)
                val sr = max(first, last - safeInset)
                rowLeftPos[y] = sl
                rowRightPos[y] = sr
                rowLeftCol[y] = sampleHorizontalStrip(out, rowOffset, sl, min(sr, sl + 2))
                rowRightCol[y] = sampleHorizontalStrip(out, rowOffset, max(sl, sr - 2), sr)
                rowValid[y] = true
            }
        }

        fillInvalidRowsFromNearest(height, rowValid, rowLeftPos, rowRightPos, rowLeftCol, rowRightCol, width)

        for (y in 0 until height) {
            val rowOffset = y * width
            val sl = rowLeftPos[y]
            val sr = rowRightPos[y]
            val leftCol = rowLeftCol[y]
            val rightCol = rowRightCol[y]
            val midCol = lerpArgb(leftCol, rightCol, 0.5f)
            for (x in 0 until width) {
                val p = out[rowOffset + x]
                val a = (p ushr 24) and 0xFF
                if (a < 255) {
                    val fillCol = when {
                        x <= sl -> leftCol
                        x >= sr -> rightCol
                        else -> midCol
                    }
                    out[rowOffset + x] = compositeOver(p, fillCol)
                }
            }
        }
        return out
    }

    private fun fillInvalidRowsFromNearest(
        count: Int,
        valid: BooleanArray,
        startArr: IntArray,
        endArr: IntArray,
        firstColArr: IntArray,
        secondColArr: IntArray,
        fallbackDim: Int,
    ) {
        if (valid.all { it }) return
        var anyValid = false
        for (i in 0 until count) {
            if (valid[i]) {
                anyValid = true
                break
            }
        }
        if (!anyValid) {
            for (i in 0 until count) {
                startArr[i] = 0
                endArr[i] = max(0, fallbackDim - 1)
                firstColArr[i] = 0xFFFFFFFF.toInt()
                secondColArr[i] = 0xFFFFFFFF.toInt()
            }
            return
        }

        for (i in 0 until count) {
            if (valid[i]) continue
            var dist = 1
            while (i - dist >= 0 || i + dist < count) {
                val up = i - dist
                val down = i + dist
                val srcIdx = when {
                    up >= 0 && valid[up] -> up
                    down < count && valid[down] -> down
                    else -> -1
                }
                if (srcIdx >= 0) {
                    startArr[i] = startArr[srcIdx]
                    endArr[i] = endArr[srcIdx]
                    firstColArr[i] = firstColArr[srcIdx]
                    secondColArr[i] = secondColArr[srcIdx]
                    break
                }
                dist++
            }
        }
    }

    private fun sampleHorizontalStrip(
        pixels: IntArray,
        rowOffset: Int,
        xStart: Int,
        xEnd: Int,
    ): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0
        for (x in xStart..xEnd) {
            val p = pixels[rowOffset + x]
            if (((p ushr 24) and 0xFF) < 128) continue
            r += (p ushr 16) and 0xFF
            g += (p ushr 8) and 0xFF
            b += p and 0xFF
            count++
        }
        if (count == 0) {
            return (0xFF shl 24) or (pixels[rowOffset + xStart] and 0x00FFFFFF)
        }
        return (0xFF shl 24) or
            (((r / count).toInt() and 0xFF) shl 16) or
            (((g / count).toInt() and 0xFF) shl 8) or
            ((b / count).toInt() and 0xFF)
    }

    private fun sampleVerticalStrip(
        pixels: IntArray,
        width: Int,
        x: Int,
        yStart: Int,
        yEnd: Int,
    ): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0
        for (y in yStart..yEnd) {
            val p = pixels[y * width + x]
            if (((p ushr 24) and 0xFF) < 128) continue
            r += (p ushr 16) and 0xFF
            g += (p ushr 8) and 0xFF
            b += p and 0xFF
            count++
        }
        if (count == 0) {
            return (0xFF shl 24) or (pixels[yStart * width + x] and 0x00FFFFFF)
        }
        return (0xFF shl 24) or
            (((r / count).toInt() and 0xFF) shl 16) or
            (((g / count).toInt() and 0xFF) shl 8) or
            ((b / count).toInt() and 0xFF)
    }

    private fun averageRgb(colors: List<Int>): Int {
        if (colors.isEmpty()) return 0xFFFFFFFF.toInt()
        var r = 0L
        var g = 0L
        var b = 0L
        for (c in colors) {
            r += (c ushr 16) and 0xFF
            g += (c ushr 8) and 0xFF
            b += c and 0xFF
        }
        val n = colors.size
        return (0xFF shl 24) or
            (((r / n).toInt() and 0xFF) shl 16) or
            (((g / n).toInt() and 0xFF) shl 8) or
            ((b / n).toInt() and 0xFF)
    }

    private fun manhattanRgbDist(c1: Int, c2: Int): Int {
        val dr = abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF))
        val dg = abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF))
        val db = abs((c1 and 0xFF) - (c2 and 0xFF))
        return dr + dg + db
    }

    private fun compositeOver(fg: Int, bg: Int): Int {
        val a = ((fg ushr 24) and 0xFF) / 255f
        if (a >= 1f) return fg or (0xFF shl 24)
        if (a <= 0f) return bg or (0xFF shl 24)
        val inv = 1f - a
        val r = (((fg ushr 16) and 0xFF) * a + ((bg ushr 16) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        val g = (((fg ushr 8) and 0xFF) * a + ((bg ushr 8) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        val b = ((fg and 0xFF) * a + (bg and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lerpArgb(c1: Int, c2: Int, tRaw: Float): Int {
        val t = tRaw.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val g = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun applySpanSquircleMask(
        target: Bitmap,
        span: HyperIconProtocol.IconSpan,
        curvature: Float,
    ) {
        val outW = target.width.toFloat()
        val outH = target.height.toFloat()
        val mask = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
        try {
            val maskCanvas = Canvas(mask)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.FILL
            }
            val unit = SquirclePath.cornerUnitSideForSpan(outW, outH, span)
            val path = SquirclePath.buildAndroidSquirclePath(outW, outH, curvature, unit)
            maskCanvas.drawPath(path, maskPaint)

            val canvas = Canvas(target)
            val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawBitmap(mask, 0f, 0f, xferPaint)
        } finally {
            mask.recycle()
        }
    }

    private fun encodePng(bitmap: Bitmap): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        return stream.toByteArray()
    }
}
