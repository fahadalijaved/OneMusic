package com.fahadali.onemusic.engine.lyrics.embedded

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.parse.Lrc
import com.fahadali.onemusic.engine.lyrics.parse.WORD_LYRICS_FIELD
import com.fahadali.onemusic.engine.lyrics.withBackgroundVocals
import com.fahadali.onemusic.engine.net.DebugLog as Log
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * The lyrics already inside a song's file: a song on the phone, or a download that had its lyrics written into it.
 *
 * Asking the network for words that are already on disk costs a round trip and shows nothing at all with the connection off, so the
 * file is read first, every time. Two fields are read, in this order:
 *
 *  - `ONEMUSIC_LYRICS`, OneMusic's own, holding the "enhanced" A2 form with the word timings intact (see `toEnhancedLrc`);
 *  - the container's standard lyrics field, holding plain `[mm:ss.xx]` LRC or untimed words.
 *
 * The second is what every other player reads and what most tagged files have, so it is the fallback rather than the exception.
 * Preferring the first keeps a downloaded song lighting up word by word instead of a line at a time.
 *
 * Containers: MP4/M4A (`moov/udta/meta/ilst`), FLAC (`VORBIS_COMMENT`), Ogg Opus and Ogg Vorbis (the comment packet), Matroska/WebM
 * (`SimpleTag`), MP3 (ID3v2 `USLT`). The recording's ISRC is read on the way past, where a tag names it, so lrc.red can be asked for
 * the exact recording.
 *
 * Never throws. A file that is none of these containers, or is one with no lyrics in it, is a null and the caller asks the network.
 * Reads the file, so [read] runs on an IO thread only. The file is reached through [open] (a content resolver or the file system), so
 * nothing here needs an Android context.
 */
class EmbeddedLyrics(private val open: (uri: String) -> InputStream?) {

    /** What a file's tags hold: its lyrics as lines (null when none) and its ISRC (null when none). */
    data class Found(val lines: List<LyricLine>?, val isrc: String?)

    /** The lyrics and ISRC in [uri]'s file, or null when it cannot be read. IO thread only. */
    fun read(uri: String): Found? {
        val head = runCatching { open(uri)?.use { it.readAtMost(MAX_TAG_BYTES) } }
            .onFailure { Log.d(TAG, "could not read a file for its lyrics: ${it.javaClass.simpleName}") }
            .getOrNull()
            ?: return null
        val tags = tagsOf(head)
        // The same last pass the network sources get, so a file's lyrics and a fetched copy draw their backing vocals the same way.
        return Found(tags.lyrics?.let(::linesOf)?.withBackgroundVocals(), tags.isrc)
    }

    /** What a container's tags were found to hold, as text. */
    internal class Tags(val lyrics: String?, val isrc: String?) {
        companion object {
            val NONE = Tags(null, null)
        }
    }

    companion object {
        private const val TAG = "OM/Lyrics"

        /**
         * Most bytes worth pulling to find a tag.
         *
         * A cap rather than a size: this reads whatever region of the file holds the metadata, and that region is small in every
         * container, but its length is stated *by the file*, so a corrupt or hostile one could claim any number at all. OneMusic caps
         * what it writes far below this, so anything past it is not a tag OneMusic wrote.
         */
        const val MAX_TAG_BYTES = 8 * 1024 * 1024

        /**
         * [raw] as lines: LRC where it is stamped, else the words as plain, unsynced lines, which is how most taggers store lyrics and
         * what an MP3's `USLT` usually holds. Null when there is nothing to show.
         */
        fun linesOf(raw: String): List<LyricLine>? {
            val synced = Lrc.parse(raw).takeIf { lines -> lines.any { it.text.isNotBlank() } }
            if (synced != null) return synced
            // An LRC header with no stamped lines under it (`[ar:…]`, `[ti:…]`, `[length:…]`) is metadata, not words to sing.
            return raw.lineSequence().map { it.trim() }
                .filter { it.isNotEmpty() && !LRC_ID_TAG.matches(it) }
                .map { LyricLine(0L, it) }.toList().ifEmpty { null }
        }

        /**
         * Whether [lines] carry timing. Only timed lyrics from the file end the lookup; plain ones are a fallback a network source may
         * still beat with timed lines.
         */
        fun isSynced(lines: List<LyricLine>): Boolean = lines.any { it.timeMs > 0L }

        /** The raw lyrics text in [head], whichever container it is (OneMusic's word-timed field first). */
        fun fromBytes(head: ByteArray): String? = tagsOf(head).lyrics

        /** The ISRC in [head]'s tags, whichever container it is; null when none (or not a well-formed one). */
        fun isrcFromBytes(head: ByteArray): String? = tagsOf(head).isrc

        internal fun tagsOf(head: ByteArray): Tags {
            val found = runCatching {
                when {
                    head.startsWith(FLAC_MAGIC) -> flac(head)
                    head.startsWith(OGG_MAGIC) -> ogg(head)
                    head.startsWith(MATROSKA_MAGIC) -> matroska(head)
                    head.isMp4() -> mp4(head)
                    head.startsWith(ID3_MAGIC) -> id3(head)
                    else -> Tags.NONE
                }
            }.getOrDefault(Tags.NONE)
            return Tags(
                lyrics = found.lyrics?.takeIf { it.isNotBlank() },
                isrc = found.isrc?.trim()?.uppercase()?.replace("-", "")?.takeIf { ISRC.matches(it) },
            )
        }

        // ---- MP4 / M4A ----------------------------------------------------------

        /**
         * The `©lyr` atom's text, or OneMusic's freeform one where it is present.
         *
         * Both live under `moov/udta/meta/ilst`, and the search is scoped to `moov` rather than run over the file: a four-byte pattern
         * turns up in audio data often enough that scanning the whole thing would eventually read a frame as a tag. Inside `moov` the
         * same pattern is a tag or it is nothing.
         */
        private fun mp4(bytes: ByteArray): Tags {
            val moov = topLevelBox(bytes, "moov") ?: return Tags.NONE
            // Exclusive, and deliberately so: the lyrics are often the last item written into `ilst`, so their value ends exactly
            // on `moov`'s own end; an inclusive bound here rejects the one atom this is looking for.
            val end = moov.last + 1
            val lyrics = ilstText(bytes, moov.first, end, WORD_LYRICS_FIELD.toByteArray(Charsets.UTF_8))
                ?: ilstText(bytes, moov.first, end, LYR_ATOM)
            val isrc = ilstText(bytes, moov.first, end, "ISRC".toByteArray(Charsets.US_ASCII))
            return Tags(lyrics, isrc)
        }

        /**
         * The bounds of a top-level box, without walking into it. `moov` is not required to come before the audio (a file written
         * without the faststart pass puts it after `mdat`), so this steps box to box rather than assuming a position.
         */
        private fun topLevelBox(bytes: ByteArray, type: String): IntRange? {
            var pos = 0
            while (pos + 8 <= bytes.size) {
                val declared = readU32(bytes, pos)
                var headerLen = 8
                var size = declared
                if (declared == 1L) {
                    if (pos + 16 > bytes.size) return null
                    size = readU64(bytes, pos + 8)
                    headerLen = 16
                } else if (declared == 0L) {
                    size = (bytes.size - pos).toLong()
                }
                if (size < headerLen || size > Int.MAX_VALUE) return null
                val end = (pos + size).toInt().coerceAtMost(bytes.size)
                if (String(bytes, pos + 4, 4, Charsets.ISO_8859_1) == type) return pos until end
                pos += size.toInt()
            }
            return null
        }

        /**
         * The text of the `ilst` item named by [marker] inside the range: a freeform `----` item, whose name is carried in a `name`
         * box beside the value, or a standard one (`©lyr`), whose four-byte type *is* the name. The value is the first `data` box
         * after the name in both layouts (mean/name/data, or type/data).
         */
        private fun ilstText(bytes: ByteArray, from: Int, endExclusive: Int, marker: ByteArray): String? {
            var at = from
            while (true) {
                val found = bytes.indexOf(marker, at, endExclusive) ?: return null
                val data = bytes.indexOf(DATA_ATOM, found, endExclusive) ?: return null
                dataText(bytes, data, endExclusive)?.let { return it }
                at = found + marker.size
            }
        }

        /**
         * An iTunes `data` box's payload as text. The box is version/flags(4) + locale(4) + the value, and the length in front of it
         * says where the value stops: a lyric sheet has newlines in it and nothing else terminates it.
         */
        private fun dataText(bytes: ByteArray, dataAt: Int, endExclusive: Int): String? {
            val start = dataAt - 4
            if (start < 0 || dataAt + 12 > endExclusive) return null
            val size = readU32(bytes, start).toInt()
            if (size <= 16 || start + size > endExclusive) return null
            // Type indicator 1 is UTF-8 text; a cover's 13/14 is the other thing a `data` box holds, and a JPEG is not a lyric.
            if (readU32(bytes, dataAt + 4).toInt() != 1) return null
            return String(bytes, dataAt + 12, start + size - (dataAt + 12), Charsets.UTF_8)
        }

        // ---- FLAC ---------------------------------------------------------------

        /** The lyrics and ISRC comments of the `VORBIS_COMMENT` block. */
        private fun flac(bytes: ByteArray): Tags {
            var pos = FLAC_MAGIC.size
            while (pos + 4 <= bytes.size) {
                val flags = bytes[pos].toInt() and 0xFF
                val length = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                    ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                    (bytes[pos + 3].toInt() and 0xFF)
                val start = pos + 4
                if (start + length > bytes.size) return Tags.NONE
                if (flags and 0x7F == FLAC_VORBIS_COMMENT) return vorbisComment(bytes, start, start + length)
                if (flags and 0x80 != 0) return Tags.NONE
                pos = start + length
            }
            return Tags.NONE
        }

        /**
         * A Vorbis comment list (FLAC's block, the Ogg comment packet after its signature): vendor, count, then `NAME=value` entries.
         * Every length in it is **little-endian**, the one part of FLAC that isn't big-endian.
         */
        private fun vorbisComment(bytes: ByteArray, start: Int, end: Int): Tags {
            var pos = start
            fun u32(): Int? {
                if (pos + 4 > end) return null
                val v = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[pos + 2].toInt() and 0xFF) shl 16) or ((bytes[pos + 3].toInt() and 0xFF) shl 24)
                pos += 4
                return v
            }
            val vendor = u32() ?: return Tags.NONE
            if (vendor < 0) return Tags.NONE
            pos += vendor
            val count = u32() ?: return Tags.NONE
            var word: String? = null
            var plain: String? = null
            var isrc: String? = null
            for (i in 0 until count.coerceIn(0, 4_096)) {
                val length = u32() ?: break
                if (length < 0 || pos + length > end) break
                val entry = String(bytes, pos, length, Charsets.UTF_8)
                pos += length
                val name = entry.substringBefore('=').uppercase()
                val value = entry.substringAfter('=', "")
                if (value.isBlank()) continue
                when (name) {
                    WORD_LYRICS_FIELD -> if (word == null) word = value
                    "LYRICS", "UNSYNCEDLYRICS" -> if (plain == null) plain = value
                    "ISRC" -> if (isrc == null) isrc = value
                }
            }
            return Tags(word ?: plain, isrc)
        }

        // ---- Ogg (Opus, Vorbis) --------------------------------------------------

        /**
         * The comment packet of an Ogg Opus (`OpusTags`) or Ogg Vorbis (`\u0003vorbis`) stream: the second packet, which by both
         * specs starts on the second page. Its pages are walked only as far as the packet ends (a segment shorter than 255 bytes),
         * so a file cut short after its head still reads.
         */
        private fun ogg(bytes: ByteArray): Tags {
            var at = 0
            var page = 0
            val packet = ByteArrayOutputStream()
            while (at + OGG_HEADER_BYTES <= bytes.size) {
                if (!bytes.startsWith(OGG_MAGIC, at)) return Tags.NONE
                val segments = bytes[at + OGG_SEGMENTS_AT].toInt() and 0xFF
                val lacingStart = at + OGG_HEADER_BYTES
                if (lacingStart + segments > bytes.size) return Tags.NONE
                var offset = lacingStart + segments
                for (i in 0 until segments) {
                    val lace = bytes[lacingStart + i].toInt() and 0xFF
                    if (offset + lace > bytes.size) return Tags.NONE
                    if (page >= 1) {
                        packet.write(bytes, offset, lace)
                        if (lace < 255) return commentPacket(packet.toByteArray())
                    }
                    offset += lace
                }
                if (packet.size() > MAX_TAG_BYTES) return Tags.NONE
                at = offset
                page++
            }
            return Tags.NONE
        }

        private fun commentPacket(packet: ByteArray): Tags = when {
            packet.startsWith(OPUS_TAGS) -> vorbisComment(packet, OPUS_TAGS.size, packet.size)
            packet.startsWith(VORBIS_COMMENT_HEADER) -> vorbisComment(packet, VORBIS_COMMENT_HEADER.size, packet.size)
            else -> Tags.NONE
        }

        // ---- Matroska / WebM ----------------------------------------------------

        /**
         * The `LYRICS` (or OneMusic's word-timed) SimpleTag's string, and `ISRC`'s.
         *
         * Scanned for rather than walked down to: tags are usually appended after everything else, so reaching them properly would
         * mean parsing the whole Segment, every cluster of audio, to arrive at the last few hundred bytes. The name is matched inside
         * a `TagName` element and the value read out of the `TagString` that follows, so this is looking at tag structure rather than
         * guessing at loose bytes.
         */
        private fun matroska(bytes: ByteArray): Tags {
            val lyrics = simpleTag(bytes, WORD_LYRICS_FIELD) ?: simpleTag(bytes, "LYRICS")
            return Tags(lyrics, simpleTag(bytes, "ISRC"))
        }

        private fun simpleTag(bytes: ByteArray, name: String): String? {
            val needle = name.toByteArray(Charsets.US_ASCII)
            var from = 0
            while (true) {
                val at = bytes.indexOf(needle, from, bytes.size) ?: return null
                from = at + needle.size
                // The name element's own header sits immediately in front of it: id(2) + a one-byte length for a name this short.
                if (at < 3 || bytes[at - 3] != ID_TAGNAME[0] || bytes[at - 2] != ID_TAGNAME[1]) continue
                if ((bytes[at - 1].toInt() and 0x7F) != needle.size) continue
                val string = bytes.indexOf(ID_TAGSTRING, from, bytes.size) ?: continue
                val size = readVint(bytes, string + 2) ?: continue
                val valueAt = string + 2 + size.width
                if (size.value <= 0 || valueAt + size.value > bytes.size) continue
                val value = String(bytes, valueAt, size.value.toInt(), Charsets.UTF_8)
                if (value.isNotBlank()) return value
            }
        }

        private class Vint(val value: Long, val width: Int)

        /** An EBML variable-length integer: the highest set bit of the first byte gives the width, the bits after it the value. */
        private fun readVint(bytes: ByteArray, offset: Int): Vint? {
            if (offset >= bytes.size) return null
            val first = bytes[offset].toInt() and 0xFF
            if (first == 0) return null
            var width = 1
            var mask = 0x80
            while (first and mask == 0) {
                mask = mask shr 1
                width++
            }
            if (offset + width > bytes.size) return null
            var value = (first and mask.inv() and 0xFF).toLong()
            for (i in 1 until width) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
            return Vint(value, width)
        }

        // ---- MP3 (ID3v2) ---------------------------------------------------------

        /**
         * The first `USLT` frame's text (`ULT` in ID3v2.2), the lyrics field every MP3 tagger writes, and the `TSRC` (ISRC) frame.
         * v2.4's per-frame unsynchronisation and compression flags are not undone; such a frame reads as nothing.
         */
        private fun id3(head: ByteArray): Tags {
            if (head.size < 10) return Tags.NONE
            val major = head[3].toInt()
            if (major !in 2..4) return Tags.NONE
            val flags = head[5].toInt()
            val tagEnd = minOf(head.size, 10 + syncsafe(head, 6))
            // v2.2 and v2.3 may unsynchronise the whole tag: FF 00 stands for FF.
            val bytes = if (flags and 0x80 != 0 && major < 4) deUnsync(head, 10, tagEnd) else head.copyOfRange(10, tagEnd)
            var at = 0
            if (flags and 0x40 != 0 && major >= 3 && bytes.size >= 4) {
                at += if (major == 4) syncsafe(bytes, 0) else readU32(bytes, 0).toInt() + 4
            }
            val idLength = if (major == 2) 3 else 4
            val headerLength = if (major == 2) 6 else 10
            val lyricsFrame = if (major == 2) "ULT" else "USLT"
            val isrcFrame = if (major == 2) "TRC" else "TSRC"
            var lyrics: String? = null
            var isrc: String? = null
            while (at in 0..bytes.size - headerLength) {
                if (bytes[at] == 0.toByte()) break // padding
                val id = String(bytes, at, idLength, Charsets.ISO_8859_1)
                val size = when (major) {
                    2 -> ((bytes[at + 3].toInt() and 0xFF) shl 16) or ((bytes[at + 4].toInt() and 0xFF) shl 8) or
                        (bytes[at + 5].toInt() and 0xFF)
                    4 -> syncsafe(bytes, at + 4)
                    else -> readU32(bytes, at + 4).toInt()
                }
                val body = at + headerLength
                if (size <= 0 || body + size > bytes.size) break
                if (id == lyricsFrame && lyrics == null) lyrics = usltText(bytes, body, body + size)
                if (id == isrcFrame && isrc == null) isrc = textFrame(bytes, body, body + size)
                at = body + size
            }
            return Tags(lyrics, isrc)
        }

        private fun charsetOf(encoding: Int) = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> null
        }

        /** encoding, three-letter language, a terminated description, then the lyrics. */
        private fun usltText(bytes: ByteArray, from: Int, until: Int): String? {
            if (until - from < 5) return null
            val charset = charsetOf(bytes[from].toInt()) ?: return null
            val wide = charset == Charsets.UTF_16 || charset == Charsets.UTF_16BE
            var at = from + 4
            // Skip the description up to and past its terminator.
            while (at < until) {
                if (!wide && bytes[at] == 0.toByte()) {
                    at += 1
                    break
                }
                if (wide && at + 1 < until && bytes[at] == 0.toByte() && bytes[at + 1] == 0.toByte()) {
                    at += 2
                    break
                }
                at += if (wide) 2 else 1
            }
            if (at >= until) return null
            return String(bytes, at, until - at, charset).trimEnd('\u0000').takeIf { it.isNotBlank() }
        }

        /** A text frame: encoding, then the text. */
        private fun textFrame(bytes: ByteArray, from: Int, until: Int): String? {
            if (until - from < 2) return null
            val charset = charsetOf(bytes[from].toInt()) ?: return null
            return String(bytes, from + 1, until - from - 1, charset).trimEnd('\u0000').takeIf { it.isNotBlank() }
        }

        private fun syncsafe(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0x7F) shl 21) or ((b[off + 1].toInt() and 0x7F) shl 14) or
                ((b[off + 2].toInt() and 0x7F) shl 7) or (b[off + 3].toInt() and 0x7F)

        private fun deUnsync(b: ByteArray, from: Int, until: Int): ByteArray {
            val out = ByteArrayOutputStream(until - from)
            var i = from
            while (i < until) {
                out.write(b[i].toInt())
                i += if (b[i] == 0xFF.toByte() && i + 1 < until && b[i + 1] == 0.toByte()) 2 else 1
            }
            return out.toByteArray()
        }

        // ---- Bytes --------------------------------------------------------------

        /** Reads up to [max] bytes, which is all of a normal file and a prefix of a huge one. */
        private fun InputStream.readAtMost(max: Int): ByteArray {
            val out = ByteArrayOutputStream(minOf(max, 1 shl 16))
            val buffer = ByteArray(1 shl 16)
            var total = 0
            while (total < max) {
                val read = read(buffer, 0, minOf(buffer.size, max - total))
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
            return out.toByteArray()
        }

        private fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean {
            if (at < 0 || size - at < prefix.size) return false
            return prefix.indices.all { this[at + it] == prefix[it] }
        }

        /** `ftyp` at offset 4 is what says "this is an MP4": there is no leading magic. */
        private fun ByteArray.isMp4(): Boolean =
            size > 12 && this[4] == 'f'.code.toByte() && this[5] == 't'.code.toByte() &&
                this[6] == 'y'.code.toByte() && this[7] == 'p'.code.toByte()

        private fun ByteArray.indexOf(needle: ByteArray, from: Int, until: Int): Int? {
            if (needle.isEmpty()) return null
            val last = minOf(until, size) - needle.size
            var i = from.coerceAtLeast(0)
            outer@ while (i <= last) {
                for (j in needle.indices) {
                    if (this[i + j] != needle[j]) {
                        i++
                        continue@outer
                    }
                }
                return i
            }
            return null
        }

        private fun readU32(b: ByteArray, off: Int): Long =
            ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
                ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

        private fun readU64(b: ByteArray, off: Int): Long {
            var v = 0L
            for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
            return v
        }

        private const val FLAC_VORBIS_COMMENT = 4
        private const val OGG_HEADER_BYTES = 27
        private const val OGG_SEGMENTS_AT = 26
        private val FLAC_MAGIC = "fLaC".toByteArray(Charsets.US_ASCII)
        private val OGG_MAGIC = "OggS".toByteArray(Charsets.US_ASCII)
        private val OPUS_TAGS = "OpusTags".toByteArray(Charsets.US_ASCII)
        private val VORBIS_COMMENT_HEADER = byteArrayOf(3) + "vorbis".toByteArray(Charsets.US_ASCII)
        private val ID3_MAGIC = "ID3".toByteArray(Charsets.US_ASCII)
        private val LRC_ID_TAG = Regex("""\[[A-Za-z#]+:[^\]]*]""")
        private val ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")
        private val MATROSKA_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
        private val DATA_ATOM = "data".toByteArray(Charsets.ISO_8859_1)
        private val LYR_ATOM = byteArrayOf(0xA9.toByte()) + "lyr".toByteArray(Charsets.ISO_8859_1)
        private val ID_TAGNAME = byteArrayOf(0x45, 0xA3.toByte())
        private val ID_TAGSTRING = byteArrayOf(0x44, 0x87.toByte())
    }
}
