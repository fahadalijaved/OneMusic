package com.fahadali.onemusic.engine.cast

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One message on the line to a TV or speaker: who says it, to whom, on which subject, and what (JSON). */
data class CastMessage(val from: String, val to: String, val subject: String, val text: String)

/**
 * How messages look on the line: four bytes of length, then a protocol buffer of seven fields. That is all of protocol buffers a sender
 * needs, so it is written and read here, by hand.
 */
object CastWire {

    /** The longest message there is, the length not counted. */
    const val MAX_BYTES = 65_536

    private const val VERSION = 1
    private const val FROM = 2
    private const val TO = 3
    private const val SUBJECT = 4
    private const val KIND = 5
    private const val TEXT = 6

    private const val VARINT = 0
    private const val FIXED_64 = 1
    private const val BYTES = 2
    private const val FIXED_32 = 5

    fun encode(message: CastMessage): ByteArray {
        val out = ByteArrayOutputStream(message.text.length + 128)
        fun number(value: Int) {
            var left = value
            while (left >= 0x80) {
                out.write(left and 0x7F or 0x80)
                left = left ushr 7
            }
            out.write(left)
        }
        fun text(field: Int, value: String) {
            val bytes = value.toByteArray()
            number(field shl 3 or BYTES)
            number(bytes.size)
            out.write(bytes)
        }
        number(VERSION shl 3 or VARINT)
        number(0)
        text(FROM, message.from)
        text(TO, message.to)
        text(SUBJECT, message.subject)
        // Text, not bytes.
        number(KIND shl 3 or VARINT)
        number(0)
        text(TEXT, message.text)
        return out.toByteArray()
    }

    /** The message in [bytes]; null for one without text (nothing a player of songs is sent is in bytes). Fields it does not know are passed over. */
    fun decode(bytes: ByteArray): CastMessage? {
        var at = 0
        fun number(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                if (at >= bytes.size || shift > 63) throw IOException("a message that ends in the middle")
                val b = bytes[at++].toInt()
                value = value or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
            }
        }
        val texts = arrayOfNulls<String>(TEXT + 1)
        while (at < bytes.size) {
            val key = number()
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                VARINT -> number()
                FIXED_64 -> at += 8
                FIXED_32 -> at += 4
                BYTES -> {
                    val length = number()
                    if (length < 0 || length > bytes.size - at) throw IOException("a message shorter than it says")
                    if (field in FROM..SUBJECT || field == TEXT) texts[field] = String(bytes, at, length.toInt())
                    at += length.toInt()
                }
                else -> throw IOException("a message in another language")
            }
        }
        return CastMessage(texts[FROM].orEmpty(), texts[TO].orEmpty(), texts[SUBJECT].orEmpty(), texts[TEXT] ?: return null)
    }

    fun write(out: OutputStream, message: CastMessage) {
        val body = encode(message)
        val framed = ByteArray(body.size + 4)
        for (i in 0..3) framed[i] = (body.size ushr (24 - 8 * i)).toByte()
        body.copyInto(framed, 4)
        out.write(framed)
        out.flush()
    }

    /** The next message with text; null when the line has ended. */
    fun read(input: InputStream): CastMessage? {
        val data = input as? DataInputStream ?: DataInputStream(input)
        while (true) {
            val length = try {
                data.readInt()
            } catch (_: EOFException) {
                return null
            }
            if (length !in 0..MAX_BYTES) throw IOException("a message of $length bytes")
            val body = ByteArray(length)
            data.readFully(body)
            decode(body)?.let { return it }
        }
    }
}
