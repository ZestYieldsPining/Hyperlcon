package com.hypericon.app.ui.crop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import com.hypericon.app.data.HyperIconProtocol
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

enum class CropPreset {
    FILL,
    SAFE_85,
}

data class CropTransformState(
    val scale: Float = 1f,
    val offsetXFraction: Float = 0f,
    val offsetYFraction: Float = 0f,
)

/**
 * Shared transform and pixel-baking engine for both live Compose preview and
 * multi-span PNG export (`1x1`, `2x1`, `1x2`, `2x2`).
 */
object IconCropRenderer {

    fun computePresetTransform(
        sourceWidth: Int,
        sourceHeight: Int,
        preset: CropPreset,
    ): CropTransformState = computePresetTransform(
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        canvasWidth = 1f,
        canvasHeight = 1f,
        preset = preset,
    )

    fun computePresetTransform(
        sourceWidth: Int,
        sourceHeight: Int,
        canvasWidth: Float,
        canvasHeight: Float,
        preset: CropPreset,
    ): CropTransformState {
        if (sourceWidth <= 0 || sourceHeight <= 0 || canvasWidth <= 0f || canvasHeight <= 0f) {
            return CropTransformState(scale = 1f)
        }
        return when (preset) {
            CropPreset.SAFE_85 -> CropTransformState(scale = 0.85f)
            CropPreset.FILL -> {
                val baseScale = min(canvasWidth / sourceWidth.toFloat(), canvasHeight / sourceHeight.toFloat())
                val coverScale = max(canvasWidth / sourceWidth.toFloat(), canvasHeight / sourceHeight.toFloat())
                CropTransformState(scale = (coverScale / baseScale).coerceAtLeast(1f))
            }
        }
    }

    fun computeDrawMatrix(
        sourceWidth: Int,
        sourceHeight: Int,
        canvasSize: Float,
        transform: CropTransformState,
    ): Matrix = computeDrawMatrix(
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        canvasWidth = canvasSize,
        canvasHeight = canvasSize,
        transform = transform,
    )

    fun computeDrawMatrix(
        sourceWidth: Int,
        sourceHeight: Int,
        canvasWidth: Float,
        canvasHeight: Float,
        transform: CropTransformState,
    ): Matrix {
        val matrix = Matrix()
        if (sourceWidth <= 0 || sourceHeight <= 0 || canvasWidth <= 0f || canvasHeight <= 0f) {
            return matrix
        }
        val baseScale = min(canvasWidth / sourceWidth.toFloat(), canvasHeight / sourceHeight.toFloat())
        val effectiveScale = baseScale * transform.scale

        matrix.postTranslate(-sourceWidth / 2f, -sourceHeight / 2f)
        matrix.postScale(effectiveScale, effectiveScale)
        matrix.postTranslate(
            canvasWidth / 2f + transform.offsetXFraction * canvasWidth,
            canvasHeight / 2f + transform.offsetYFraction * canvasHeight,
        )
        return matrix
    }

    fun decodePickedImageSoftware(
        context: Context,
        uri: Uri,
        maxSidePx: Int = 2048,
    ): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val w = info.size.width
            val h = info.size.height
            val longest = max(w, h)
            if (longest > maxSidePx && w > 0 && h > 0) {
                val ratio = maxSidePx.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    max(1, (w * ratio).toInt()),
                    max(1, (h * ratio).toInt()),
                )
            }
        }
    }

    fun bakeToPngBytes(
        source: Bitmap,
        transform: CropTransformState,
        backgroundColorArgb: Int,
        curvature: Float,
        span: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
        applySquircleMask: Boolean = (span == HyperIconProtocol.IconSpan.SPAN_1X1),
    ): ByteArray {
        val outWidth = span.exportWidth
        val outHeight = span.exportHeight
        val outW = outWidth.toFloat()
        val outH = outHeight.toFloat()
        val shouldMask = applySquircleMask || span == HyperIconProtocol.IconSpan.SPAN_1X1
        val output = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val mask = if (shouldMask) Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888) else null

        try {
            val outputCanvas = Canvas(output)
            outputCanvas.drawColor(backgroundColorArgb)

            val drawMatrix = computeDrawMatrix(
                sourceWidth = source.width,
                sourceHeight = source.height,
                canvasWidth = outW,
                canvasHeight = outH,
                transform = transform,
            )
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            outputCanvas.drawBitmap(source, drawMatrix, bitmapPaint)

            if (mask != null) {
                val maskCanvas = Canvas(mask)
                val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFFFFFFF.toInt()
                    style = Paint.Style.FILL
                }
                val cornerUnitSide = SquirclePath.cornerUnitSideForSpan(outW, outH, span)
                val squirclePath = SquirclePath.buildAndroidSquirclePath(
                    width = outW,
                    height = outH,
                    curvature = curvature,
                    cornerUnitSide = cornerUnitSide,
                )
                maskCanvas.drawPath(squirclePath, maskPaint)

                val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                }
                outputCanvas.drawBitmap(mask, 0f, 0f, xferPaint)
            }

            val stream = ByteArrayOutputStream()
            output.compress(Bitmap.CompressFormat.PNG, 100, stream)
            return stream.toByteArray()
        } finally {
            mask?.recycle()
            output.recycle()
        }
    }
}
