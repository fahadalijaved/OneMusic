package com.fahadali.onemusic.engine.cast

import androidx.media3.common.MimeTypes

/** Which songs a TV plays as they are, and what it is told they are. */
object CastFormats {

    /** How many of a file's first bytes tell what it is. */
    const val HEAD_BYTES = 12

    /** Beyond this many samples a second no TV or speaker follows. */
    private const val MAX_RATE_HZ = 96_000

    /** What an MP4 file's sound may be coded in: AAC of any kind, MP3 and FLAC. Not Apple Lossless, Dolby or DTS. */
    private val IN_MP4 = setOf(MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_FLAC)

    /**
     * The type of a file that starts with [head]; null when TVs do not play it. [codec] is what the phone found inside (a media type), and
     * [rateHz] its samples a second, as far as known: without them the container decides.
     */
    fun typeOf(head: ByteArray, codec: String? = null, rateHz: Int = 0): String? {
        if (head.size < HEAD_BYTES || rateHz > MAX_RATE_HZ) return null
        fun at(i: Int) = head[i].toInt() and 0xFF
        fun text(from: Int, to: Int) = String(head, from, to - from, Charsets.US_ASCII)
        return when {
            at(0) == 0x1A && at(1) == 0x45 && at(2) == 0xDF && at(3) == 0xA3 -> "audio/webm"
            text(4, 8) == "ftyp" -> "audio/mp4".takeIf { codec == null || codec in IN_MP4 }
            text(0, 4) == "fLaC" -> "audio/flac"
            text(0, 4) == "OggS" -> "audio/ogg"
            text(0, 4) == "RIFF" && text(8, 12) == "WAVE" -> "audio/wav".takeIf { codec == null || codec == MimeTypes.AUDIO_RAW }
            // A tag in front may stand before any of them; what the phone found says which.
            text(0, 3) == "ID3" -> when (codec) {
                null, MimeTypes.AUDIO_MPEG -> "audio/mpeg"
                MimeTypes.AUDIO_FLAC -> "audio/flac"
                MimeTypes.AUDIO_AAC -> "audio/aac"
                else -> null
            }
            // AAC and MP3 without a container both start with eleven or twelve ones; the two bits after the version tell them apart.
            at(0) == 0xFF && at(1) and 0xF6 == 0xF0 -> "audio/aac"
            at(0) == 0xFF && at(1) and 0xE0 == 0xE0 -> "audio/mpeg".takeIf { codec == null || codec == MimeTypes.AUDIO_MPEG }
            else -> null
        }
    }
}
