package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.OggOpusTagger
import java.io.ByteArrayOutputStream

/** Small Ogg Opus files made up for the tests: a head page, a tags page and a few audio pages, every checksum right. */
object OggFixtures {

    private const val SERIAL = 0x0D1D_0D1DL

    fun page(sequence: Long, granule: Long, flags: Int, vararg packets: ByteArray): ByteArray {
        val lacing = ArrayList<Int>()
        for (p in packets) {
            var left = p.size
            while (left >= 255) {
                lacing += 255
                left -= 255
            }
            lacing += left
        }
        val payload = packets.fold(ByteArray(0)) { acc, p -> acc + p }
        val out = ByteArray(27 + lacing.size + payload.size)
        "OggS".forEachIndexed { i, c -> out[i] = c.code.toByte() }
        out[5] = flags.toByte()
        for (i in 0 until 8) out[6 + i] = ((granule ushr (8 * i)) and 0xFF).toByte()
        for (i in 0 until 4) out[14 + i] = ((SERIAL ushr (8 * i)) and 0xFF).toByte()
        for (i in 0 until 4) out[18 + i] = ((sequence ushr (8 * i)) and 0xFF).toByte()
        out[26] = lacing.size.toByte()
        lacing.forEachIndexed { i, l -> out[27 + i] = l.toByte() }
        payload.copyInto(out, 27 + lacing.size)
        OggOpusTagger.sealPage(out)
        return out
    }

    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    /** An `OpusTags` packet with [vendor] and [comments]. */
    fun tags(vendor: String, vararg comments: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("OpusTags".toByteArray())
        out.write(le32(vendor.length))
        out.write(vendor.toByteArray())
        out.write(le32(comments.size))
        comments.forEach {
            val b = it.toByteArray()
            out.write(le32(b.size))
            out.write(b)
        }
        return out.toByteArray()
    }

    /** A whole file: head, tags (vendor only), three audio pages. */
    fun opusFile(): ByteArray {
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)
        var bytes = page(0, 0, 0x02, head) + page(1, 0, 0, tags("Android"))
        for (n in 0 until 3) {
            val packet = ByteArray(200 + n) { ((it + n) % 256).toByte() }
            bytes += page(2L + n, 960L * (n + 1), if (n == 2) 0x04 else 0, packet)
        }
        return bytes
    }
}
