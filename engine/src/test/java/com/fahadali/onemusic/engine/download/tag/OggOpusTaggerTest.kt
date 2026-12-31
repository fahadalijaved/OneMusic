package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.download.DownloadRelink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * The Ogg Opus tagger on synthetic files (head page, a tags page, audio pages): the tags are written and read back, every page's
 * checksum holds, and the audio is untouched: byte for byte when the tags fit as many pages as before, and payload for payload (only
 * the sequence number and checksum moved) when a cover takes more.
 */
class OggOpusTaggerTest {

    private val serial = 0x1234_5678L

    /** One page of stream [serial]: [packets] laid out (each ending on this page), [flags], [granule], [sequence]. */
    private fun page(sequence: Long, granule: Long, flags: Int, vararg packets: ByteArray): ByteArray {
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
        for (i in 0 until 4) out[14 + i] = ((serial ushr (8 * i)) and 0xFF).toByte()
        for (i in 0 until 4) out[18 + i] = ((sequence ushr (8 * i)) and 0xFF).toByte()
        out[26] = lacing.size.toByte()
        lacing.forEachIndexed { i, l -> out[27 + i] = l.toByte() }
        payload.copyInto(out, 27 + lacing.size)
        OggOpusTagger.sealPage(out)
        return out
    }

    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    private fun tags(vendor: String, vararg comments: String): ByteArray {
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

    private val opusHead = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)

    /** Audio packets of made-up bytes, spread over [pages] pages. */
    private fun audioPages(pages: Int, firstSequence: Long): List<ByteArray> = (0 until pages).map { n ->
        val packets = Array(3) { k -> ByteArray(120 + n * 7 + k) { ((it * 31 + n + k) % 256).toByte() } }
        page(firstSequence + n, granule = 960L * 3 * (n + 1), flags = if (n == pages - 1) 0x04 else 0, *packets)
    }

    private fun file(tagsPacket: ByteArray): Pair<ByteArray, List<ByteArray>> {
        val audio = audioPages(4, firstSequence = 2)
        val bytes = page(0, 0, 0x02, opusHead) + page(1, 0, 0, tagsPacket) + audio.fold(ByteArray(0)) { a, b -> a + b }
        return bytes to audio
    }

    private fun comments(bytes: ByteArray): List<String> {
        val pages = OggOpusTagger.pagesOf(bytes)!!
        // Reassemble the second packet (the tags) from the pages after the head.
        val packet = ByteArrayOutputStream()
        loop@ for (p in pages.drop(1)) {
            var at = p.payloadStart
            for (lace in p.lacing) {
                packet.write(bytes, at, lace)
                at += lace
                if (lace < 255) break@loop
            }
        }
        val b = packet.toByteArray()
        fun le(at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)
        var at = 8
        at += 4 + le(at)
        val count = le(at)
        at += 4
        return (0 until count).map {
            val length = le(at)
            at += 4
            String(b, at, length, Charsets.UTF_8).also { at += length }
        }
    }

    private fun assertChecksumsHold(bytes: ByteArray) {
        val pages = OggOpusTagger.pagesOf(bytes)
        assertNotNull("still a run of Ogg pages", pages)
        pages!!.forEachIndexed { i, p ->
            assertTrue("page $i checksum", OggOpusTagger.checksumHolds(bytes.copyOfRange(p.start, p.start + p.length)))
            assertEquals("page $i sequence", i.toLong(), p.sequence)
        }
    }

    @Test
    fun `the tags are written, the checksums hold and the audio pages keep every byte`() {
        val (original, audio) = file(tags("Lavf", "ENCODER=test"))
        val tagged = OggOpusTagger.tag(original, "Title", "Artist", "Album", null, "image/jpeg", "dQw4w9WgXcQ")
        assertChecksumsHold(tagged)
        assertEquals(
            listOf("TITLE=Title", "ARTIST=Artist", "ALBUM=Album", "ONEMUSIC_ID=dQw4w9WgXcQ", "ENCODER=test"),
            comments(tagged),
        )
        val tail = audio.fold(ByteArray(0)) { a, b -> a + b }
        assertArrayEquals("audio pages untouched", tail, tagged.copyOfRange(tagged.size - tail.size, tagged.size))
        // The head page is untouched too.
        val head = OggOpusTagger.pagesOf(original)!!.first()
        assertArrayEquals(original.copyOfRange(0, head.length), tagged.copyOfRange(0, head.length))
    }

    @Test
    fun `old copies of the fields written are replaced, and the vendor kept`() {
        val (original, _) = file(tags("vendor-x", "TITLE=Old", "ONEMUSIC_ID=aaaaaaaaaaa", "REPLAYGAIN_TRACK_GAIN=-3 dB"))
        val tagged = OggOpusTagger.tag(original, "New", "", null, null, "image/jpeg", "dQw4w9WgXcQ")
        assertEquals(listOf("TITLE=New", "ONEMUSIC_ID=dQw4w9WgXcQ", "REPLAYGAIN_TRACK_GAIN=-3 dB"), comments(tagged))
        assertTrue(String(tagged, Charsets.ISO_8859_1).contains("vendor-x"))
    }

    @Test
    fun `a cover that takes several pages renumbers the audio pages and leaves their payload alone`() {
        val (original, audio) = file(tags("Lavf"))
        val cover = ByteArray(150_000) { (it % 253).toByte() }
        val tagged = OggOpusTagger.tag(original, "T", "A", null, cover, "image/jpeg", "dQw4w9WgXcQ")
        assertChecksumsHold(tagged)
        val pages = OggOpusTagger.pagesOf(tagged)!!
        assertTrue("the tags take more than one page now", pages.size > 2 + audio.size)
        // The tags pages: continued after the first, granule -1 until the last, which ends the packet with granule 0.
        val tagPages = pages.subList(1, pages.size - audio.size)
        tagPages.forEachIndexed { i, p ->
            assertEquals(if (i == 0) 0 else 1, p.flags and 1)
            assertEquals(if (i == tagPages.lastIndex) 0L else -1L, p.granule)
        }
        val picture = comments(tagged).single { it.startsWith("METADATA_BLOCK_PICTURE=") }
        val block = Base64.getDecoder().decode(picture.substringAfter('='))
        assertArrayEquals(cover, block.copyOfRange(block.size - cover.size, block.size))
        // Each audio page's lacing and payload are the original's; granules and flags too.
        val newAudio = pages.takeLast(audio.size)
        audio.forEachIndexed { i, old ->
            val oldPage = OggOpusTagger.pagesOf(old)!!.single()
            val newPage = newAudio[i]
            assertArrayEquals(oldPage.lacing, newPage.lacing)
            assertEquals(oldPage.granule, newPage.granule)
            assertEquals(oldPage.flags, newPage.flags)
            assertArrayEquals(
                old.copyOfRange(oldPage.payloadStart, old.size),
                tagged.copyOfRange(newPage.payloadStart, newPage.payloadStart + newPage.payloadLength),
            )
        }
        // The id is found again from the file's head, before the cover.
        assertEquals("dQw4w9WgXcQ", DownloadRelink.idIn(tagged.copyOf(4096)))
    }

    @Test
    fun `anything that is not Ogg Opus comes back unchanged`() {
        val notOgg = ByteArray(64) { 1 }
        assertSame(notOgg, OggOpusTagger.tag(notOgg, "T", "A", null, null, "image/jpeg", "dQw4w9WgXcQ"))
        val vorbis = page(0, 0, 2, "\u0001vorbis".toByteArray()) + page(1, 0, 0, tags("x"))
        assertSame(vorbis, OggOpusTagger.tag(vorbis, "T", "A", null, null, "image/jpeg", "dQw4w9WgXcQ"))
        val (original, _) = file(tags("x"))
        val cut = original.copyOf(original.size - 10)
        assertSame(cut, OggOpusTagger.tag(cut, "T", "A", null, null, "image/jpeg", "dQw4w9WgXcQ"))
    }

    @Test
    fun `the checksum is the Ogg one`() {
        // "OggS" alone, by the polynomial 0x04C11DB7 with no reflection: a known value.
        val bytes = "OggS".toByteArray()
        assertEquals(0x5FB0A94FL, OggOpusTagger.crcOf(bytes, 0, bytes.size))
    }
}
