package com.hypericon.app.root

import android.graphics.BitmapFactory
import com.hypericon.app.data.HyperIconProtocol
import java.nio.charset.StandardCharsets

sealed interface PngValidationResult {
    data class Valid(
        val width: Int,
        val height: Int,
        val byteSize: Int,
    ) : PngValidationResult

    data class Invalid(val reason: String) : PngValidationResult
}

/**
 * Validates exported PNG buffers prior to Root sync into com.miui.home's private directory.
 */
object PngValidator {

    const val MAX_PNG_BYTES = 4 * 1024 * 1024 // 4 MiB safety limit
    const val MIN_PNG_BYTES = 33

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(),
        0x50, // P
        0x4E, // N
        0x47, // G
        0x0D, // CR
        0x0A, // LF
        0x1A, // EOF
        0x0A, // LF
    )

    fun validateBytes(
        bytes: ByteArray,
        expectedSpan: HyperIconProtocol.IconSpan? = null,
    ): PngValidationResult {
        if (bytes.isEmpty()) {
            return PngValidationResult.Invalid("PNG buffer is empty")
        }
        if (bytes.size > MAX_PNG_BYTES) {
            return PngValidationResult.Invalid("PNG exceeds max size (${bytes.size} > $MAX_PNG_BYTES bytes)")
        }
        if (bytes.size < MIN_PNG_BYTES) {
            return PngValidationResult.Invalid("PNG buffer too small (${bytes.size} bytes)")
        }
        for (i in PNG_SIGNATURE.indices) {
            if (bytes[i] != PNG_SIGNATURE[i]) {
                return PngValidationResult.Invalid("Invalid PNG signature")
            }
        }

        // First chunk must be IHDR (length = 13)
        val ihdrLength = readUInt32BigEndian(bytes, 8)
        val ihdrType = String(bytes, 12, 4, StandardCharsets.US_ASCII)
        if (ihdrType != "IHDR" || ihdrLength != 13L) {
            return PngValidationResult.Invalid("Missing or malformed IHDR chunk")
        }

        val width = readInt32BigEndian(bytes, 16)
        val height = readInt32BigEndian(bytes, 20)
        if (width <= 0 || height <= 0) {
            return PngValidationResult.Invalid("Invalid PNG dimensions: ${width}x${height}")
        }
        if (expectedSpan != null &&
            (width != expectedSpan.exportWidth || height != expectedSpan.exportHeight)
        ) {
            return PngValidationResult.Invalid(
                "Dimension mismatch: expected ${expectedSpan.exportWidth}x${expectedSpan.exportHeight}, got ${width}x${height}",
            )
        }

        // Walk PNG chunk structure to verify integrity and IEND terminator.
        var offset = 8L
        var foundIend = false
        while (offset < bytes.size) {
            if (offset + 12L > bytes.size) {
                return PngValidationResult.Invalid("Truncated PNG chunk header at offset $offset")
            }
            val chunkLength = readUInt32BigEndian(bytes, offset.toInt())
            val chunkType = String(bytes, offset.toInt() + 4, 4, StandardCharsets.US_ASCII)
            val nextOffset = offset + 12L + chunkLength
            if (nextOffset > bytes.size || nextOffset <= offset) {
                return PngValidationResult.Invalid("Truncated PNG chunk '$chunkType' at offset $offset")
            }
            if (chunkType == "IEND") {
                if (chunkLength != 0L) {
                    return PngValidationResult.Invalid("Malformed IEND chunk length: $chunkLength")
                }
                foundIend = true
                offset = nextOffset
                break
            }
            offset = nextOffset
        }

        if (!foundIend) {
            return PngValidationResult.Invalid("Missing IEND chunk (truncated PNG)")
        }
        return PngValidationResult.Valid(width = width, height = height, byteSize = bytes.size)
    }

    /**
     * Full validation including Android's [BitmapFactory] decode check.
     */
    fun validateWithAndroidDecoder(
        bytes: ByteArray,
        expectedSpan: HyperIconProtocol.IconSpan? = null,
    ): PngValidationResult {
        val headerResult = validateBytes(bytes, expectedSpan)
        if (headerResult is PngValidationResult.Invalid) {
            return headerResult
        }
        val bitmap = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (t: Throwable) {
            return PngValidationResult.Invalid("BitmapFactory decode threw ${t.javaClass.simpleName}: ${t.message}")
        } ?: return PngValidationResult.Invalid("BitmapFactory.decodeByteArray returned null")

        return try {
            val valid = headerResult as PngValidationResult.Valid
            if (bitmap.width != valid.width || bitmap.height != valid.height) {
                PngValidationResult.Invalid(
                    "Decoded bitmap dimensions ${bitmap.width}x${bitmap.height} do not match IHDR ${valid.width}x${valid.height}",
                )
            } else {
                valid
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun readInt32BigEndian(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun readUInt32BigEndian(bytes: ByteArray, offset: Int): Long {
        return readInt32BigEndian(bytes, offset).toLong() and 0xFFFFFFFFL
    }
}
