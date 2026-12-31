package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.download.DownloadEngineTest
import com.fahadali.onemusic.engine.download.DownloadRelink
import com.fahadali.onemusic.engine.download.OggFixtures
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.parse.WORD_LYRICS_FIELD
import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Lyrics written by the taggers read back through the player's own reader ([EmbeddedLyrics]), in every container a download is
 * saved as, in memory and by the head only; and lyrics added to a song saved earlier keep its cover and id. Made-up lines only.
 */
class LyricsTaggingTest {

    @get:Rule val folder = TemporaryFolder()

    private val song = Song(videoId = "dQw4w9WgXcQ", title = "Paper Boats", artist = "The Made Up Band", thumbnailUrl = null, albumName = "Harbour")

    private val lines = listOf(
        LyricLine(1_000L, "Paper boats along the kerb", words = listOf(LyricWord(1_000L, 1_400L, "Paper"), LyricWord(1_400L, 2_600L, "boats along the kerb"))),
        LyricLine(3_000L, "Sail the rain to somewhere new"),
    )

    private val embeddable = LyricsTag.embeddable(lines)!!

    private fun tagger(inMemoryMax: Long = MediaTagger.IN_MEMORY_MAX_BYTES) =
        MediaTagger(folder.newFolder(), folder.newFolder(), mayFetch = { false }, inMemoryMax = inMemoryMax)

    private fun readBack(file: File): List<LyricLine>? = EmbeddedLyrics.fromBytes(file.readBytes())?.let(EmbeddedLyrics::linesOf)

    private fun assertWordTimed(file: File) {
        val read = readBack(file)
        assertNotNull("lyrics read back from ${file.name}", read)
        assertEquals(lines.map { it.text }, read!!.map { it.text })
        assertTrue("the word timings came back", read.first().isWordSynced)
    }

    private val flac: ByteArray
        get() = "fLaC".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x80.toByte(), 0, 0, 34) + ByteArray(34) + ByteArray(64) { 7 }

    @Test
    fun `the word-timed field name is the one the reader looks for`() {
        assertEquals(WORD_LYRICS_FIELD, Mp4Tagger.LYRICS_FIELD)
        assertEquals(WORD_LYRICS_FIELD, FlacTagger.WORD_LYRICS_FIELD)
    }

    @Test
    fun `line-synced lyrics carry no word-timed form, and nothing worth writing is null`() {
        val plain = LyricsTag.embeddable(listOf(LyricLine(1_000L, "Only a line")))!!
        assertEquals("[00:01.00]Only a line", plain.plain)
        assertNull(plain.enhanced)
        assertNull(LyricsTag.embeddable(listOf(LyricLine(1_000L, " "), LyricLine(2_000L, ""))))
        assertNull(LyricsTag.embeddable(listOf(LyricLine(1_000L, "x".repeat(LyricsTag.MAX_LRC_CHARS + 1)))))
    }

    @Test
    fun `an m4a's lyrics read back, in memory and by its head`() = runBlocking {
        for (max in listOf(MediaTagger.IN_MEMORY_MAX_BYTES, 64L)) {
            val file = File(folder.root, "song-$max.m4a").apply { writeBytes(DownloadEngineTest.fakeMp4(4_000)) }
            tagger(max).embed(file, song, "m4a", null, embeddable)
            assertWordTimed(file)
            assertEquals(song.videoId, DownloadRelink.idIn(file.readBytes()))
        }
    }

    @Test
    fun `an ogg opus file's lyrics read back, in memory and by its head`() = runBlocking {
        for (max in listOf(MediaTagger.IN_MEMORY_MAX_BYTES, 64L)) {
            val file = File(folder.root, "song-$max.ogg").apply { writeBytes(OggFixtures.opusFile()) }
            tagger(max).embed(file, song, "ogg", null, embeddable)
            assertWordTimed(file)
            assertEquals(song.videoId, DownloadRelink.idIn(file.readBytes()))
        }
    }

    @Test
    fun `a flac's lyrics read back`() = runBlocking {
        val file = File(folder.root, "song.flac").apply { writeBytes(flac) }
        tagger().embed(file, song, "flac", null, embeddable)
        assertWordTimed(file)
    }

    @Test
    fun `a webm's lyrics read back`() = runBlocking {
        val header = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x84.toByte()) + ByteArray(4)
        val segment = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x01) + ByteArray(7) { 0xFF.toByte() }
        val file = File(folder.root, "song.webm").apply { writeBytes(header + segment + ByteArray(32) { 5 }) }
        tagger().embed(file, song, "webm", null, embeddable)
        assertWordTimed(file)
    }

    @Test
    fun `only the plain field is enough for the reader`() = runBlocking {
        val lineSynced = LyricsTag.embeddable(listOf(LyricLine(1_000L, "Paper boats"), LyricLine(3_000L, "Sail the rain")))!!
        val file = File(folder.root, "plain.m4a").apply { writeBytes(DownloadEngineTest.fakeMp4(1_000)) }
        tagger().embed(file, song, "m4a", null, lineSynced)
        assertEquals(listOf("Paper boats", "Sail the rain"), readBack(file)!!.map { it.text })
    }

    @Test
    fun `lyrics added to a saved song keep its cover and its id`() = runBlocking {
        val cover = ByteArray(3_000) { (it % 200).toByte() }
        for (ext in listOf("m4a", "ogg", "flac")) {
            val original = when (ext) {
                "m4a" -> DownloadEngineTest.fakeMp4(2_000)
                "ogg" -> OggFixtures.opusFile()
                else -> flac
            }
            val file = File(folder.root, "saved.$ext").apply { writeBytes(original) }
            val t = tagger()
            t.embed(file, song, ext, MediaTagger.Artwork(cover, "image/jpeg"))
            assertNull(readBack(file))
            assertTrue(t.addLyrics(file, song, ext, embeddable))
            assertWordTimed(file)
            assertEquals("$ext keeps its id", song.videoId, DownloadRelink.idIn(file.readBytes()))
            val bytes = file.readBytes()
            val coverShown = if (ext == "ogg") {
                String(bytes, Charsets.ISO_8859_1).contains("METADATA_BLOCK_PICTURE")
            } else {
                bytes.indexOf(cover) >= 0
            }
            assertTrue("$ext keeps its cover", coverShown)
        }
    }

    private fun ByteArray.indexOf(needle: ByteArray): Int {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
