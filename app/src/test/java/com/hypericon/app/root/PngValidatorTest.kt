package com.hypericon.app.root

import com.hypericon.app.data.HyperIconProtocol
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32

class PngValidatorTest {

    @Test
    fun `valid 512x512 PNG passes validation`() {
        val png = buildMinimalPng(width = 512, height = 512)
        val result = PngValidator.validateBytes(png, expectedSpan = HyperIconProtocol.IconSpan.SPAN_1X1)
        assertTrue(result is PngValidationResult.Valid)
    }

    @Test
    fun `mismatched dimensions fail validation`() {
        val png = buildMinimalPng(width = 256, height = 256)
        val result = PngValidator.validateBytes(png, expectedSpan = HyperIconProtocol.IconSpan.SPAN_1X1)
        assertTrue(result is PngValidationResult.Invalid)
    }

    @Test
    fun `truncated PNG missing IEND fails validation`() {
        val png = buildMinimalPng(width = 512, height = 512)
        val truncated = png.copyOf(png.size - 6)
        val result = PngValidator.validateBytes(truncated, expectedSpan = HyperIconProtocol.IconSpan.SPAN_1X1)
        assertTrue(result is PngValidationResult.Invalid)
    }

    @Test
    fun `corrupted magic header fails validation`() {
        val png = buildMinimalPng(width = 512, height = 512)
        png[0] = 0x00
        val result = PngValidator.validateBytes(png)
        assertTrue(result is PngValidationResult.Invalid)
    }

    @Test
    fun `oversized buffer fails validation`() {
        val oversized = ByteArray(PngValidator.MAX_PNG_BYTES + 1)
        val result = PngValidator.validateBytes(oversized)
        assertTrue(result is PngValidationResult.Invalid)
    }

    companion object {
        fun buildMinimalPng(width: Int, height: Int): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(
                byteArrayOf(
                    0x89.toByte(),
                    0x50,
                    0x4E,
                    0x47,
                    0x0D,
                    0x0A,
                    0x1A,
                    0x0A,
                ),
            )
            val ihdrData = ByteBuffer.allocate(13)
                .putInt(width)
                .putInt(height)
                .put(8) // bit depth
                .put(6) // RGBA
                .put(0) // compression
                .put(0) // filter
                .put(0) // interlace
                .array()
            writeChunk(out, "IHDR", ihdrData)
            writeChunk(out, "IEND", ByteArray(0))
            return out.toByteArray()
        }

        private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
            val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(typeBytes)
            out.write(data)
            val crc = CRC32()
            crc.update(typeBytes)
            crc.update(data)
            out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
        }
    }
}
