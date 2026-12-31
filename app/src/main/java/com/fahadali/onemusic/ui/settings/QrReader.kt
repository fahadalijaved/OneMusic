package com.fahadali.onemusic.ui.settings

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * What the QR code in a camera's pictures says, one after the other. The app's own codes are made of dots, as One UI's are, and the gaps
 * between them mislead the reader once the code is tilted: smoothed a little they close. How much is right depends on how large the code
 * is in the picture, so each picture is smoothed differently from the one before.
 */
internal class QrReader {
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    private var turn = 0
    private var sums = IntArray(0)

    /** [light]: a byte of brightness for each pixel, [stride] of them to a line. */
    fun read(light: ByteArray, stride: Int, width: Int, height: Int): String? {
        val by = SMOOTHING[turn++ % SMOOTHING.size]
        val picture = if (by == 0) PlanarYUVLuminanceSource(light, stride, height, 0, 0, width, height, false)
        else PlanarYUVLuminanceSource(smooth(light, stride, width, height, by), width, height, 0, 0, width, height, false)
        return try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture)), hints).text
        } catch (_: ReaderException) {
            null
        }
    }

    /** Each pixel as the mean of those up to [by] away. Through sums over everything above and before, so the size costs nothing. */
    private fun smooth(light: ByteArray, stride: Int, width: Int, height: Int, by: Int): ByteArray {
        val line = width + 1
        if (sums.size != line * (height + 1)) sums = IntArray(line * (height + 1))
        for (y in 0 until height) {
            var row = 0
            for (x in 0 until width) {
                row += light[y * stride + x].toInt() and 0xFF
                sums[(y + 1) * line + x + 1] = sums[y * line + x + 1] + row
            }
        }
        val out = ByteArray(width * height)
        for (y in 0 until height) {
            val top = maxOf(0, y - by) * line
            val bottom = minOf(height, y + by + 1) * line
            val lines = (bottom - top) / line
            for (x in 0 until width) {
                val left = maxOf(0, x - by)
                val right = minOf(width, x + by + 1)
                out[y * width + x] = ((sums[bottom + right] - sums[top + right] - sums[bottom + left] + sums[top + left]) / (lines * (right - left))).toByte()
            }
        }
        return out
    }

    private companion object {
        /** In pixels to each side; the one that reads most often first. */
        val SMOOTHING = intArrayOf(1, 2, 0, 4)
    }
}
