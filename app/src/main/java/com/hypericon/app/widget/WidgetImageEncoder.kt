package com.hypericon.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.ui.crop.SquirclePath
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Prepares icon byte payloads for `RemoteViews.setImageViewIcon(Icon.createWithData(...))`
 * while staying strictly beneath Android's ~1 MB Binder transaction limit.
 */
object WidgetImageEncoder {

    const val MAX_BINDER_ICON_BYTES = 350 * 1024

    fun encodeVaultPngForBinder(file: File): ByteArray? {
        if (!file.isFile) return null
        val rawLength = file.length()
        if (rawLength in 1L..MAX_BINDER_ICON_BYTES.toLong()) {
            return runCatching { file.readBytes() }.getOrNull()
        }

        for (sampleSize in intArrayOf(2, 4)) {
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
                ?: continue
            try {
                val pngOut = ByteArrayOutputStream()
                if (bmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut)) {
                    val bytes = pngOut.toByteArray()
                    if (bytes.size <= MAX_BINDER_ICON_BYTES) {
                        return bytes
                    }
                }
                for (quality in intArrayOf(90, 75)) {
                    val webpOut = ByteArrayOutputStream()
                    if (bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, webpOut)) {
                        val bytes = webpOut.toByteArray()
                        if (bytes.size <= MAX_BINDER_ICON_BYTES) {
                            return bytes
                        }
                    }
                }
            } finally {
                bmp.recycle()
            }
        }
        return null
    }

    fun renderFallbackOriginalIconBytes(
        context: Context,
        packageName: String,
        span: HyperIconProtocol.IconSpan,
        curvature: Float = SquirclePath.DEFAULT_CURVATURE,
    ): ByteArray? {
        val drawable = runCatching {
            context.packageManager.getApplicationIcon(packageName)
        }.getOrNull() ?: return null

        val outWidth = span.spanX * 256
        val outHeight = span.spanY * 256
        val output = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val mask = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        return try {
            val outW = outWidth.toFloat()
            val outH = outHeight.toFloat()
            val unitSide = SquirclePath.cornerUnitSideForSpan(outW, outH, span)
            val squirclePath = SquirclePath.buildAndroidSquirclePath(outW, outH, curvature, unitSide)

            val maskCanvas = Canvas(mask)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.FILL
            }
            maskCanvas.drawPath(squirclePath, maskPaint)

            val outputCanvas = Canvas(output)
            outputCanvas.drawColor(0xFFFFFFFF.toInt())

            val iconSize = (min(outWidth, outHeight) * 0.62f).roundToInt().coerceAtLeast(32)
            val left = (outWidth - iconSize) / 2
            val top = (outHeight - iconSize) / 2
            drawable.setBounds(left, top, left + iconSize, top + iconSize)
            drawable.draw(outputCanvas)

            val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            outputCanvas.drawBitmap(mask, 0f, 0f, xferPaint)

            val stream = ByteArrayOutputStream()
            output.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            mask.recycle()
            output.recycle()
        }
    }
}
