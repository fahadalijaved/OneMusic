package com.fahadali.onemusic.engine.lyrics.embedded

/** Hand-built tag containers, just enough shape for the reader: the taggers that write lyrics come later. */
internal object TagBytes {

    fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    fun syncsafe(v: Int) = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(), ((v ushr 14) and 0x7F).toByte(), ((v ushr 7) and 0x7F).toByte(), (v and 0x7F).toByte(),
    )

    // ---- MP3 ----

    /** An ID3v2 tag holding one USLT frame (and a TSRC when [isrc] is given), then an MPEG frame header. */
    fun id3(major: Int, encoding: Int, lyrics: String, description: String = "", isrc: String? = null): ByteArray {
        val charset = when (encoding) { 1 -> Charsets.UTF_16; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }
        val terminator = if (encoding == 1) byteArrayOf(0, 0) else byteArrayOf(0)
        fun frame(id: String, body: ByteArray): ByteArray {
            val size = if (major == 4) syncsafe(body.size) else be32(body.size)
            return id.toByteArray() + size + byteArrayOf(0, 0) + body
        }
        var frames = frame(
            "USLT",
            byteArrayOf(encoding.toByte()) + "eng".toByteArray() + description.toByteArray(charset) + terminator +
                lyrics.toByteArray(charset),
        )
        if (isrc != null) frames += frame("TSRC", byteArrayOf(0) + isrc.toByteArray(Charsets.ISO_8859_1))
        val tag = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), major.toByte(), 0, 0) +
            syncsafe(frames.size + 16) + frames + ByteArray(16)
        return tag + byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
    }

    // ---- MP4 ----

    fun box(type: String, payload: ByteArray): ByteArray =
        be32(8 + payload.size) + type.toByteArray(Charsets.ISO_8859_1) + payload

    /** An iTunes `data` box: type indicator, locale, value. */
    fun data(type: Int, value: ByteArray) = box("data", be32(type) + be32(0) + value)

    /** `ftyp`, then `moov/udta/meta/ilst` holding [items], then some audio. [moovLast] puts the audio first. */
    fun mp4(vararg items: ByteArray, moovLast: Boolean = false): ByteArray {
        val ilst = box("ilst", items.fold(ByteArray(0)) { acc, it -> acc + it })
        val meta = box("meta", ByteArray(4) + box("hdlr", ByteArray(25)) + ilst)
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("udta", meta))
        val mdat = box("mdat", ByteArray(64) { 0x55 })
        val ftyp = box("ftyp", "isom".toByteArray() + be32(0))
        return if (moovLast) ftyp + mdat + moov else ftyp + moov + mdat
    }

    fun lyr(text: String) = box("©lyr", data(1, text.toByteArray()))

    fun cover(bytes: ByteArray) = box("covr", data(13, bytes))

    fun freeform(name: String, text: String) =
        box("----", box("mean", ByteArray(4) + "com.apple.iTunes".toByteArray()) + box("name", ByteArray(4) + name.toByteArray()) +
            data(1, text.toByteArray()))

    // ---- Vorbis comments: FLAC and Ogg ----

    fun vorbisComments(vararg entries: String): ByteArray {
        val vendor = "made up encoder".toByteArray()
        var out = le32(vendor.size) + vendor + le32(entries.size)
        for (entry in entries) {
            val bytes = entry.toByteArray(Charsets.UTF_8)
            out += le32(bytes.size) + bytes
        }
        return out
    }

    /** `fLaC`, STREAMINFO, then a VORBIS_COMMENT block as the last block, then a byte of audio. */
    fun flac(vararg entries: String): ByteArray {
        val streamInfo = ByteArray(34)
        val comments = vorbisComments(*entries)
        return "fLaC".toByteArray() +
            byteArrayOf(0x00, 0, 0, streamInfo.size.toByte()) + streamInfo +
            byteArrayOf(0x84.toByte(), (comments.size ushr 16).toByte(), (comments.size ushr 8).toByte(), comments.size.toByte()) +
            comments + byteArrayOf(0xFF.toByte())
    }

    /**
     * An Ogg stream: an `OpusHead` page, then [packet] laced over as many pages as it takes ([pageBytes] payload per page at
     * most), then an audio page. The checksum is left zero: the reader does not check it.
     */
    fun ogg(head: ByteArray, packet: ByteArray, pageBytes: Int = 255 * 255): ByteArray {
        var sequence = 0
        fun page(payload: ByteArray, laces: List<Int>, continued: Boolean): ByteArray {
            val header = ByteArray(27)
            "OggS".toByteArray().copyInto(header)
            header[5] = if (continued) 1 else 0
            le32(sequence++).copyInto(header, 18)
            header[26] = laces.size.toByte()
            return header + ByteArray(laces.size) { laces[it].toByte() } + payload
        }
        fun laces(size: Int, ends: Boolean): List<Int> {
            val out = MutableList(size / 255) { 255 }
            if (ends) out += size % 255
            return out
        }
        var out = page(head, laces(head.size, ends = true), continued = false)
        var at = 0
        var continued = false
        val perPage = (pageBytes / 255).coerceIn(1, 255) * 255
        while (true) {
            val remaining = packet.size - at
            if (remaining < perPage) {
                out += page(packet.copyOfRange(at, packet.size), laces(remaining, ends = true), continued)
                break
            }
            out += page(packet.copyOfRange(at, at + perPage), laces(perPage, ends = false), continued)
            at += perPage
            continued = true
        }
        return out + page(ByteArray(10) { 0x11 }, listOf(10), continued = false)
    }

    val OPUS_HEAD: ByteArray = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1) + le32(48_000) + byteArrayOf(0, 0, 0)

    fun opus(vararg entries: String, pageBytes: Int = 255 * 255): ByteArray =
        ogg(OPUS_HEAD, "OpusTags".toByteArray() + vorbisComments(*entries), pageBytes)

    // ---- Matroska ----

    fun ebml(id: ByteArray, payload: ByteArray): ByteArray {
        val size = payload.size
        val length = if (size < 0x7F) byteArrayOf((0x80 or size).toByte()) else byteArrayOf((0x40 or (size ushr 8)).toByte(), size.toByte())
        return id + length + payload
    }

    fun simpleTag(name: String, value: String) = ebml(
        byteArrayOf(0x67, 0xC8.toByte()),
        ebml(byteArrayOf(0x45, 0xA3.toByte()), name.toByteArray()) + ebml(byteArrayOf(0x44, 0x87.toByte()), value.toByteArray()),
    )

    /** An EBML header and a Segment with some audio, then a Tags element holding [tags]. */
    fun matroska(vararg tags: ByteArray): ByteArray {
        val header = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x84.toByte()) + ByteArray(4)
        val tag = ebml(byteArrayOf(0x73, 0x73), tags.fold(ByteArray(0)) { acc, it -> acc + it })
        val tagsElement = ebml(byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67), tag)
        val body = ByteArray(32) { 0x22 } + tagsElement
        val length = byteArrayOf(0x01, 0, 0, 0, 0, 0, (body.size ushr 8).toByte(), body.size.toByte())
        val segment = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67) + length + body
        return header + segment
    }
}
