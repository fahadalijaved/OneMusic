package com.fahadali.onemusic.engine.download.tag

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * Tags an Ogg Opus file: title, artist, album, the cover and the song's video id (`ONEMUSIC_ID`), in its `OpusTags` packet.
 *
 * An Ogg Opus stream is a run of pages: the first holds `OpusHead`, the next ones the `OpusTags` packet (which ends its last page, by
 * the spec), and then the audio. Only the tags packet is rewritten: it is laid out on fresh pages, and every page after it keeps its
 * bytes exactly. When the tags take more or fewer pages than before, the audio pages are numbered on from the new tag pages and only
 * their sequence number and checksum change; their segments and payload stay byte for byte.
 *
 * Comments other than the ones written here are kept (a ReplayGain value, an encoder note). The vendor string stays as it was.
 *
 * Like the other taggers, anything not recognised (no `OpusHead`, two streams in one file, a tags packet sharing its last page) hands
 * back the input unchanged: a file that cannot be tagged is still a song that plays.
 */
object OggOpusTagger {

    /** The comment the video id is kept in: a name no other reader knows, read back only by OneMusic. */
    const val ID_FIELD = "ONEMUSIC_ID"

    /** The cover's comment: a FLAC picture block in base64, as Opus and Vorbis files keep one. */
    const val PICTURE_FIELD = "METADATA_BLOCK_PICTURE"

    /** The fields written here (any old copies go); the cover and the lyrics only when new ones are given. */
    private val WRITTEN = setOf("TITLE", "ARTIST", "ALBUM", ID_FIELD)

    fun tag(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        cover: ByteArray?,
        coverMime: String,
        videoId: String?,
        /** Lyrics as plain LRC, in `LYRICS`. */
        lyrics: String? = null,
        /** The same with word timings, in `ONEMUSIC_LYRICS`. */
        wordLyrics: String? = null,
    ): ByteArray = runCatching { tagOrNull(bytes, title, artist, album, cover, coverMime, videoId, lyrics, wordLyrics) }.getOrNull() ?: bytes

    private fun tagOrNull(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        cover: ByteArray?,
        coverMime: String,
        videoId: String?,
        lyrics: String?,
        wordLyrics: String?,
    ): ByteArray? {
        val pages = pagesOf(bytes) ?: return null
        if (pages.size < 2) return null
        val serial = pages[0].serial
        if (pages.any { it.serial != serial }) return null
        val head = pages[0]
        if (!bytes.startsWithAscii(head.payloadStart, "OpusHead") || head.continued || head.lacing.lastOrNull() == 255) return null

        // The tags packet: from the second page, to the page its last segment ends, which it must end.
        if (pages[1].continued) return null
        val packet = ByteArrayOutputStream()
        var last = -1
        for (i in 1 until pages.size) {
            val page = pages[i]
            var offset = page.payloadStart
            for ((n, lace) in page.lacing.withIndex()) {
                packet.write(bytes, offset, lace)
                offset += lace
                if (lace < 255) {
                    // The packet ended: nothing else may share its page.
                    if (n != page.lacing.lastIndex) return null
                    last = i
                    break
                }
            }
            if (last >= 0) break
        }
        if (last < 0) return null
        val oldTags = packet.toByteArray()
        if (!oldTags.startsWithAscii(0, "OpusTags")) return null
        val newCover = cover != null && cover.isNotEmpty()
        val written = WRITTEN + listOfNotNull(
            PICTURE_FIELD.takeIf { newCover },
            FlacTagger.PLAIN_LYRICS_FIELD.takeIf { !lyrics.isNullOrBlank() },
            FlacTagger.WORD_LYRICS_FIELD.takeIf { !wordLyrics.isNullOrBlank() },
        )
        val (vendor, kept) = readComments(oldTags, written) ?: return null

        val fields = buildList {
            if (title.isNotBlank()) add("TITLE=$title")
            if (artist.isNotBlank()) add("ARTIST=$artist")
            if (!album.isNullOrBlank()) add("ALBUM=$album")
            // Before the cover, so the first few kilobytes of the file are enough to find it again.
            if (!videoId.isNullOrBlank()) add("$ID_FIELD=$videoId")
            addAll(kept)
            if (!lyrics.isNullOrBlank()) add("${FlacTagger.PLAIN_LYRICS_FIELD}=$lyrics")
            if (!wordLyrics.isNullOrBlank()) add("${FlacTagger.WORD_LYRICS_FIELD}=$wordLyrics")
            if (newCover) {
                add("$PICTURE_FIELD=" + Base64.getEncoder().encodeToString(FlacTagger.picture(cover, coverMime)))
            }
        }
        val newTags = commentPacket(vendor, fields)
        val tagPages = pagesFor(newTags, serial, firstSequence = 1)
        val shift = tagPages.size - last

        val out = ByteArrayOutputStream(bytes.size + newTags.size - oldTags.size + 64)
        out.write(bytes, head.start, head.length)
        tagPages.forEach(out::write)
        for (i in last + 1 until pages.size) {
            val page = pages[i]
            if (shift == 0) {
                out.write(bytes, page.start, page.length)
            } else {
                val copy = bytes.copyOfRange(page.start, page.start + page.length)
                writeLe32(copy, SEQUENCE_AT, page.sequence + shift)
                sealPage(copy)
                out.write(copy)
            }
        }
        return out.toByteArray()
    }

    /**
     * [tag] for a file too big to hold in memory: only the head is read (the `OpusHead` page and the tags packet's pages, at most
     * [headMax] bytes), tagged as above, and written to [target]; the audio pages are then copied through one at a time, renumbered and
     * sealed again only when the tags took a different number of pages. Returns false (and leaves [target] to the caller) when the
     * head is not one [tag] would rewrite; [target] then holds nothing worth keeping.
     */
    fun tagFile(
        source: java.io.File,
        target: java.io.File,
        title: String,
        artist: String,
        album: String?,
        cover: ByteArray?,
        coverMime: String,
        videoId: String?,
        headMax: Int,
        lyrics: String? = null,
        wordLyrics: String? = null,
    ): Boolean = runCatching {
        val prefix = source.inputStream().use { input -> input.readAtMost(minOf(headMax.toLong(), source.length()).toInt()) }
        val headEnd = tagsEnd(prefix) ?: return false
        val head = prefix.copyOf(headEnd)
        val tagged = tag(head, title, artist, album, cover, coverMime, videoId, lyrics, wordLyrics)
        if (tagged === head) return false
        val shift = (pagesOf(tagged)?.size ?: return false) - (pagesOf(head)?.size ?: return false)
        java.io.BufferedInputStream(source.inputStream(), COPY_BUFFER).use { input ->
            java.io.BufferedOutputStream(target.outputStream(), COPY_BUFFER).use { out ->
                out.write(tagged)
                input.skipExactly(headEnd.toLong())
                val header = ByteArray(HEADER_BYTES)
                while (true) {
                    val read = input.readAtMost(header, 0, HEADER_BYTES)
                    if (read == 0) break
                    if (read < HEADER_BYTES || !header.startsWithAscii(0, "OggS")) error("not an Ogg page")
                    val segments = header[SEGMENTS_AT].toInt() and 0xFF
                    val lacing = input.readAtMost(segments)
                    if (lacing.size < segments) error("a page cut short")
                    val payload = lacing.sumOf { it.toInt() and 0xFF }
                    val page = ByteArray(HEADER_BYTES + segments + payload)
                    header.copyInto(page)
                    lacing.copyInto(page, HEADER_BYTES)
                    if (input.readAtMost(page, HEADER_BYTES + segments, payload) < payload) error("a page cut short")
                    if (shift != 0) {
                        writeLe32(page, SEQUENCE_AT, readLe32(page, SEQUENCE_AT) + shift)
                        sealPage(page)
                    }
                    out.write(page)
                }
            }
        }
        true
    }.getOrDefault(false)

    /** Where the tags packet's last page ends in [prefix] (the head [tag] rewrites), or null when it does not end within it. */
    private fun tagsEnd(prefix: ByteArray): Int? {
        var at = 0
        var page = 0
        while (at + HEADER_BYTES <= prefix.size) {
            if (!prefix.startsWithAscii(at, "OggS")) return null
            val segments = prefix[at + SEGMENTS_AT].toInt() and 0xFF
            val lacingStart = at + HEADER_BYTES
            if (lacingStart + segments > prefix.size) return null
            var payload = 0
            var ended = false
            for (i in 0 until segments) {
                val lace = prefix[lacingStart + i].toInt() and 0xFF
                payload += lace
                if (lace < 255) ended = true
            }
            val end = lacingStart + segments + payload
            if (end > prefix.size) return null
            // Page 0 is OpusHead; the tags packet starts on page 1 and ends where a segment is shorter than 255.
            if (page >= 1 && ended) return end
            at = end
            page++
        }
        return null
    }

    private const val COPY_BUFFER = 64 * 1024

    // ---- Comments -----------------------------------------------------------

    /** The vendor string and the comments of an `OpusTags` packet that this tagger does not write itself. */
    private fun readComments(packet: ByteArray, written: Set<String>): Pair<ByteArray, List<String>>? {
        var at = 8
        val vendorLength = readLe32(packet, at).toInt()
        at += 4
        if (vendorLength < 0 || at + vendorLength > packet.size) return null
        val vendor = packet.copyOfRange(at, at + vendorLength)
        at += vendorLength
        val count = readLe32(packet, at)
        at += 4
        if (count < 0 || count > packet.size) return null
        val kept = ArrayList<String>()
        repeat(count.toInt()) {
            val length = readLe32(packet, at).toInt()
            at += 4
            if (length < 0 || at + length > packet.size) return null
            val comment = String(packet, at, length, Charsets.UTF_8)
            at += length
            val name = comment.substringBefore('=').uppercase()
            if (name !in written) kept += comment
        }
        return vendor to kept
    }

    private fun commentPacket(vendor: ByteArray, fields: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("OpusTags".toByteArray(Charsets.US_ASCII))
        out.writeLe32(vendor.size.toLong())
        out.write(vendor)
        out.writeLe32(fields.size.toLong())
        for (field in fields) {
            val encoded = field.toByteArray(Charsets.UTF_8)
            out.writeLe32(encoded.size.toLong())
            out.write(encoded)
        }
        return out.toByteArray()
    }

    // ---- Pages --------------------------------------------------------------

    /** One page of [pagesOf]'s file: where it is, and the header fields read from it. */
    class Page(
        val start: Int,
        val length: Int,
        val flags: Int,
        val granule: Long,
        val serial: Long,
        val sequence: Long,
        val lacing: IntArray,
        val payloadStart: Int,
    ) {
        val continued: Boolean get() = flags and FLAG_CONTINUED != 0
        val payloadLength: Int get() = lacing.sum()
    }

    /** Every page of [bytes], in order; null when anything in it is not an Ogg page (or the file is cut short). */
    fun pagesOf(bytes: ByteArray): List<Page>? {
        val pages = ArrayList<Page>()
        var at = 0
        while (at < bytes.size) {
            if (at + HEADER_BYTES > bytes.size || !bytes.startsWithAscii(at, "OggS") || bytes[at + 4].toInt() != 0) return null
            val segments = bytes[at + SEGMENTS_AT].toInt() and 0xFF
            val lacingStart = at + HEADER_BYTES
            if (lacingStart + segments > bytes.size) return null
            val lacing = IntArray(segments) { bytes[lacingStart + it].toInt() and 0xFF }
            val payloadStart = lacingStart + segments
            val end = payloadStart + lacing.sum()
            if (end > bytes.size) return null
            pages += Page(
                start = at,
                length = end - at,
                flags = bytes[at + 5].toInt() and 0xFF,
                granule = readLe64(bytes, at + 6),
                serial = readLe32(bytes, at + 14),
                sequence = readLe32(bytes, SEQUENCE_AT + at),
                lacing = lacing,
                payloadStart = payloadStart,
            )
            at = end
        }
        return pages
    }

    /**
     * [packet] laid out on pages of stream [serial], numbered from [firstSequence]: 255-byte segments, at most 255 to a page; every page
     * after the first is marked as a continuation, and only the last, where the packet ends, carries a granule position (0: a header).
     */
    private fun pagesFor(packet: ByteArray, serial: Long, firstSequence: Long): List<ByteArray> {
        val lacing = ArrayList<Int>()
        var left = packet.size
        while (left >= 255) {
            lacing += 255
            left -= 255
        }
        lacing += left
        val pages = ArrayList<ByteArray>()
        var offset = 0
        var segment = 0
        var sequence = firstSequence
        while (segment < lacing.size) {
            val count = minOf(MAX_SEGMENTS, lacing.size - segment)
            val laces = lacing.subList(segment, segment + count)
            val payload = laces.sum()
            val ends = segment + count == lacing.size
            val page = ByteArray(HEADER_BYTES + count + payload)
            "OggS".forEachIndexed { i, c -> page[i] = c.code.toByte() }
            page[4] = 0
            page[5] = (if (segment > 0) FLAG_CONTINUED else 0).toByte()
            writeLe64(page, 6, if (ends) 0L else -1L)
            writeLe32(page, 14, serial)
            writeLe32(page, SEQUENCE_AT, sequence)
            page[SEGMENTS_AT] = count.toByte()
            laces.forEachIndexed { i, lace -> page[HEADER_BYTES + i] = lace.toByte() }
            System.arraycopy(packet, offset, page, HEADER_BYTES + count, payload)
            sealPage(page)
            pages += page
            offset += payload
            segment += count
            sequence++
        }
        return pages
    }

    /** Writes [page]'s checksum (computed over the page with its checksum field zeroed). */
    fun sealPage(page: ByteArray) {
        writeLe32(page, CRC_AT, 0)
        writeLe32(page, CRC_AT, crcOf(page, 0, page.size))
    }

    /** The Ogg page checksum: CRC-32 with the polynomial 0x04C11DB7, not reflected, starting from 0, no final xor. */
    fun crcOf(bytes: ByteArray, from: Int, to: Int): Long {
        var crc = 0
        for (i in from until to) {
            crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor (bytes[i].toInt() and 0xFF)) and 0xFF]
        }
        return crc.toLong() and 0xFFFFFFFFL
    }

    /** Whether the checksum [page] carries is the one its bytes give. */
    fun checksumHolds(page: ByteArray): Boolean {
        val stored = readLe32(page, CRC_AT)
        val copy = page.copyOf()
        writeLe32(copy, CRC_AT, 0)
        return crcOf(copy, 0, copy.size) == stored
    }

    private val CRC_TABLE = IntArray(256) { index ->
        var r = index shl 24
        repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
        r
    }

    private const val HEADER_BYTES = 27
    private const val SEQUENCE_AT = 18
    private const val CRC_AT = 22
    private const val SEGMENTS_AT = 26
    private const val MAX_SEGMENTS = 255
    private const val FLAG_CONTINUED = 0x01

    private fun ByteArray.startsWithAscii(offset: Int, ascii: String): Boolean =
        offset + ascii.length <= size && ascii.indices.all { this[offset + it] == ascii[it].code.toByte() }

    private fun readLe32(b: ByteArray, at: Int): Long {
        if (at + 4 > b.size) return -1
        return (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)
    }

    private fun readLe64(b: ByteArray, at: Int): Long {
        var value = 0L
        for (i in 7 downTo 0) value = (value shl 8) or (b[at + i].toLong() and 0xFF)
        return value
    }

    private fun writeLe32(b: ByteArray, at: Int, value: Long) {
        for (i in 0 until 4) b[at + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun writeLe64(b: ByteArray, at: Int, value: Long) {
        for (i in 0 until 8) b[at + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun ByteArrayOutputStream.writeLe32(value: Long) {
        for (i in 0 until 4) write(((value ushr (8 * i)) and 0xFF).toInt())
    }
}
