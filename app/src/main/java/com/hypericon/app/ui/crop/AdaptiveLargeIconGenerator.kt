package com.hypericon.app.ui.crop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Composes visually balanced `2x1`, `1x2`, and `2x2` HyperOS 4 `large_icons` cards
 * from either an installed app's icon layers or a user's custom `1x1` icon without
 * stretching the logo or creating jarring square inner borders.
 */
object AdaptiveLargeIconGenerator {

    private const val SOLID_BORDER_UNIFORMITY_THRESHOLD = 0.62f
    private const val ADAPTIVE_BG_SOLID_THRESHOLD = 0.92f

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

                    val pixels = IntArray(bgSample.width * bgSample.height)
                    bgSample.getPixels(pixels, 0, bgSample.width, 0, 0, bgSample.width, bgSample.height)
                    val analysis = EdgeColorExtractor.analyzeBorderColor(pixels, bgSample.width, bgSample.height)

                    if (analysis.uniformity >= ADAPTIVE_BG_SOLID_THRESHOLD) {
                        canvas.drawColor(analysis.dominantArgb)
                    } else {
                        val coverMatrix = computeCenterCropMatrix(
                            srcWidth = bgSample.width.toFloat(),
                            srcHeight = bgSample.height.toFloat(),
                            dstWidth = outW.toFloat(),
                            dstHeight = outH.toFloat(),
                        )
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                        canvas.drawBitmap(bgSample, coverMatrix, paint)
                    }
                } finally {
                    bgSample.recycle()
                }
            }

            if (foreground != null) {
                val fgSize = when (span) {
                    HyperIconProtocol.IconSpan.SPAN_2X1 -> outH * 1.18f
                    HyperIconProtocol.IconSpan.SPAN_1X2 -> outW * 1.18f
                    HyperIconProtocol.IconSpan.SPAN_2X2 -> outW * 0.88f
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

        val outW = span.exportWidth
        val outH = span.exportHeight
        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

        try {
            val canvas = Canvas(output)
            val analysis = analyzeBitmapBorder(source)

            if (analysis.uniformity >= SOLID_BORDER_UNIFORMITY_THRESHOLD) {
                canvas.drawColor(analysis.dominantArgb)
                val drawSide = when (span) {
                    HyperIconProtocol.IconSpan.SPAN_2X1 -> outH * 0.90f
                    HyperIconProtocol.IconSpan.SPAN_1X2 -> outW * 0.90f
                    HyperIconProtocol.IconSpan.SPAN_2X2 -> outW * 0.72f
                    HyperIconProtocol.IconSpan.SPAN_1X1 -> outW.toFloat()
                }.roundToInt().coerceAtLeast(16)

                val featheredTile = createFeatheredSquareTile(source, drawSide, curvature)
                try {
                    val left = (outW - drawSide) / 2f
                    val top = (outH - drawSide) / 2f
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                    canvas.drawBitmap(featheredTile, left, top, paint)
                } finally {
                    featheredTile.recycle()
                }
            } else {
                drawAmbientBackdrop(canvas, source, outW, outH, analysis.dominantArgb)

                val drawSide = when (span) {
                    HyperIconProtocol.IconSpan.SPAN_2X1 -> outH * 0.82f
                    HyperIconProtocol.IconSpan.SPAN_1X2 -> outW * 0.82f
                    HyperIconProtocol.IconSpan.SPAN_2X2 -> outW * 0.68f
                    HyperIconProtocol.IconSpan.SPAN_1X1 -> outW.toFloat()
                }.roundToInt().coerceAtLeast(16)

                val left = (outW - drawSide) / 2f
                val top = (outH - drawSide) / 2f
                val tileFloat = drawSide.toFloat()

                val shadowPath = SquirclePath.buildAndroidSquirclePath(tileFloat, curvature)
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x22000000
                    style = Paint.Style.FILL
                }
                canvas.save()
                canvas.translate(left, top + outH * 0.02f)
                canvas.drawPath(shadowPath, shadowPaint)
                canvas.restore()

                val clippedTile = createSquircleClippedTile(source, drawSide, curvature)
                try {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                    canvas.drawBitmap(clippedTile, left, top, paint)
                } finally {
                    clippedTile.recycle()
                }
            }

            if (applySquircleMask) {
                applySpanSquircleMask(output, span, curvature)
            }

            return encodePng(output)
        } finally {
            output.recycle()
        }
    }

    internal fun analyzeBitmapBorder(bitmap: Bitmap): BorderColorAnalysis {
        val maxDim = max(bitmap.width, bitmap.height)
        val sample = if (maxDim > 256) {
            val scale = 256f / maxDim
            Bitmap.createScaledBitmap(
                bitmap,
                max(1, (bitmap.width * scale).toInt()),
                max(1, (bitmap.height * scale).toInt()),
                true,
            )
        } else {
            bitmap
        }
        return try {
            val w = sample.width
            val h = sample.height
            val pixels = IntArray(w * h)
            sample.getPixels(pixels, 0, w, 0, 0, w, h)
            EdgeColorExtractor.analyzeBorderColor(pixels, w, h)
        } finally {
            if (sample !== bitmap) {
                sample.recycle()
            }
        }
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

    private fun createFeatheredSquareTile(
        source: Bitmap,
        side: Int,
        curvature: Float,
    ): Bitmap {
        val tile = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val mask = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        try {
            val tileCanvas = Canvas(tile)
            val drawMatrix = computeCenterCropMatrix(
                srcWidth = source.width.toFloat(),
                srcHeight = source.height.toFloat(),
                dstWidth = side.toFloat(),
                dstHeight = side.toFloat(),
            )
            tileCanvas.drawBitmap(
                source,
                drawMatrix,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG),
            )

            val blurRadius = max(3f, side * 0.045f)
            val inset = min(side * 0.14f, blurRadius * 1.8f)
            val innerSize = max(4f, side - inset * 2f)
            val innerPath = SquirclePath.buildAndroidSquirclePath(innerSize, curvature)
            val maskCanvas = Canvas(mask)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.FILL
                maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            }
            maskCanvas.save()
            maskCanvas.translate(inset, inset)
            maskCanvas.drawPath(innerPath, maskPaint)
            maskCanvas.restore()

            val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            tileCanvas.drawBitmap(mask, 0f, 0f, xferPaint)
            return tile
        } finally {
            mask.recycle()
        }
    }

    private fun createSquircleClippedTile(
        source: Bitmap,
        side: Int,
        curvature: Float,
    ): Bitmap {
        val tile = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val mask = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        try {
            val tileCanvas = Canvas(tile)
            val drawMatrix = computeCenterCropMatrix(
                srcWidth = source.width.toFloat(),
                srcHeight = source.height.toFloat(),
                dstWidth = side.toFloat(),
                dstHeight = side.toFloat(),
            )
            tileCanvas.drawBitmap(
                source,
                drawMatrix,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG),
            )

            val maskCanvas = Canvas(mask)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.FILL
            }
            maskCanvas.drawPath(SquirclePath.buildAndroidSquirclePath(side.toFloat(), curvature), maskPaint)

            val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            tileCanvas.drawBitmap(mask, 0f, 0f, xferPaint)
            return tile
        } finally {
            mask.recycle()
        }
    }

    private fun drawAmbientBackdrop(
        canvas: Canvas,
        source: Bitmap,
        outW: Int,
        outH: Int,
        dominantArgb: Int,
    ) {
        val tiny = Bitmap.createScaledBitmap(source, 24, 24, true)
        val soft = Bitmap.createScaledBitmap(tiny, 64, 64, true)
        try {
            canvas.drawColor(dominantArgb)
            val coverMatrix = computeCenterCropMatrix(
                srcWidth = soft.width.toFloat(),
                srcHeight = soft.height.toFloat(),
                dstWidth = outW.toFloat(),
                dstHeight = outH.toFloat(),
            )
            canvas.drawBitmap(
                soft,
                coverMatrix,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG),
            )
            val scrimColor = if (relativeLuminance(dominantArgb) > 0.65f) 0x26FFFFFF else 0x33000000
            canvas.drawColor(scrimColor)
        } finally {
            soft.recycle()
            tiny.recycle()
        }
    }

    private fun relativeLuminance(argb: Int): Float {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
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
