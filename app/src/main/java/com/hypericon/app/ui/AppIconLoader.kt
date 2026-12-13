package com.hypericon.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lightweight UI-process-only thumbnail cache for original app icons and
 * locally synced custom preview PNGs. Never shared with com.miui.home.
 */
class AppIconLoader(private val context: Context) {

    private val cache = LruCache<String, ImageBitmap>(120)

    suspend fun loadOriginalIcon(packageName: String): ImageBitmap? {
        val key = "orig:$packageName"
        cache.get(key)?.let { return it }

        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                val size = THUMBNAIL_PX
                if (drawable is BitmapDrawable && drawable.bitmap != null &&
                    drawable.bitmap.width <= size * 2 && drawable.bitmap.height <= size * 2
                ) {
                    drawable.bitmap.asImageBitmap()
                } else {
                    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, size, size)
                    drawable.draw(canvas)
                    bmp.asImageBitmap()
                }
            }.getOrNull()
        }
        if (loaded != null) {
            cache.put(key, loaded)
        }
        return loaded
    }

    suspend fun loadCustomPreview(file: File?, cacheBuster: Long): ImageBitmap? {
        if (file == null || !file.exists()) return null
        val key = "custom:${file.name}:$cacheBuster"
        cache.get(key)?.let { return it }

        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
                var sampleSize = 1
                while (boundsOpts.outWidth / sampleSize > THUMBNAIL_PX * 2 ||
                    boundsOpts.outHeight / sampleSize > THUMBNAIL_PX * 2
                ) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
            }.getOrNull()
        }
        if (loaded != null) {
            cache.put(key, loaded)
        }
        return loaded
    }

    private companion object {
        private const val THUMBNAIL_PX = 128
    }
}
