package com.meshchat.android.protocol

import android.util.Log
import com.meshchat.android.AppConstants
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Compression utilities using raw deflate (no zlib headers).
 */
object CompressionUtil {
    private const val COMPRESSION_THRESHOLD = AppConstants.Protocol.COMPRESSION_THRESHOLD_BYTES

    fun shouldCompress(data: ByteArray): Boolean {
        if (data.size < COMPRESSION_THRESHOLD) return false

        val byteFrequency = mutableMapOf<Byte, Int>()
        for (byte in data) {
            byteFrequency[byte] = (byteFrequency[byte] ?: 0) + 1
        }

        val uniqueByteRatio = byteFrequency.size.toDouble() / minOf(data.size, 256).toDouble()
        return uniqueByteRatio < 0.9
    }

    fun compress(data: ByteArray): ByteArray? {
        if (data.size < COMPRESSION_THRESHOLD) return null

        try {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            deflater.setInput(data)
            deflater.finish()

            val outputStream = ByteArrayOutputStream(data.size)
            val buffer = ByteArray(1024)

            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                outputStream.write(buffer, 0, count)
            }
            deflater.end()

            val compressedData = outputStream.toByteArray()

            return if (compressedData.isNotEmpty() && compressedData.size < data.size) {
                compressedData
            } else {
                null
            }
        } catch (e: Exception) {
            return null
        }
    }

    fun decompress(compressedData: ByteArray, originalSize: Int): ByteArray? {
        try {
            val inflater = Inflater(true)
            inflater.setInput(compressedData)

            val decompressedBuffer = ByteArray(originalSize)
            val actualSize = inflater.inflate(decompressedBuffer)
            inflater.end()

            return if (actualSize == originalSize) {
                decompressedBuffer
            } else if (actualSize > 0) {
                decompressedBuffer.copyOfRange(0, actualSize)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.d("CompressionUtil", "Raw deflate failed: ${e.message}, trying zlib headers...")

            try {
                val inflater = Inflater(false)
                inflater.setInput(compressedData)

                val decompressedBuffer = ByteArray(originalSize)
                val actualSize = inflater.inflate(decompressedBuffer)
                inflater.end()

                return if (actualSize == originalSize) {
                    decompressedBuffer
                } else if (actualSize > 0) {
                    decompressedBuffer.copyOfRange(0, actualSize)
                } else {
                    null
                }
            } catch (fallbackException: Exception) {
                Log.e("CompressionUtil", "Both decompression methods failed: ${fallbackException.message}")
                return null
            }
        }
    }
}
