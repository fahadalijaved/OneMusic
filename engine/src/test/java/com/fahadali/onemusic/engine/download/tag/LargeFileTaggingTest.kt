package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.download.DownloadEngineTest
import com.fahadali.onemusic.engine.download.DownloadRelink
import com.fahadali.onemusic.engine.download.OggFixtures
import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A file over the in-memory limit (an hour's mix) is tagged by its head only, the audio copied through: the result is the same file
 * the in-memory taggers make of it, byte for byte, so the video id a reinstall reads back is there too. The limit is lowered here so a
 * small fixture takes that path.
 */
class LargeFileTaggingTest {

    @get:Rule val folder = TemporaryFolder()

    private val song = Song(videoId = "dQw4w9WgXcQ", title = "Long Mix", artist = "Artist", thumbnailUrl = null, albumName = "Album")

    private fun tagger() = MediaTagger(folder.newFolder(), folder.newFolder(), mayFetch = { false }, inMemoryMax = 64)

    @Test
    fun `a large MP4 with moov first is tagged by its head, as the in-memory tagger would`() = runBlocking {
        val original = DownloadEngineTest.fakeMp4(200_000)
        val file = File(folder.root, "long.m4a").apply { writeBytes(original) }
        tagger().embed(file, song, "m4a", MediaTagger.Artwork(ByteArray(5_000) { 3 }, "image/jpeg"))
        val expected = Mp4Tagger.tag(original, song.title, song.artist, song.albumName, ByteArray(5_000) { 3 }, false, song.videoId)
        assertArrayEquals(expected, file.readBytes())
        assertTrue(file.length() > original.size)
        assertEquals(song.videoId, DownloadRelink.idIn(file.readBytes()))
        assertTrue(File(file.path + ".tagging").exists().not())
    }

    @Test
    fun `a large Ogg Opus file is tagged by its head, the audio pages renumbered when the tags grew`() = runBlocking {
        val original = OggFixtures.opusFile()
        val file = File(folder.root, "long.ogg").apply { writeBytes(original) }
        // A cover big enough to need more than one page: every audio page after it is numbered on.
        val cover = ByteArray(90_000) { (it % 251).toByte() }
        tagger().embed(file, song, "ogg", MediaTagger.Artwork(cover, "image/jpeg"))
        val expected = OggOpusTagger.tag(original, song.title, song.artist, song.albumName, cover, "image/jpeg", song.videoId)
        assertArrayEquals(expected, file.readBytes())
        val pages = OggOpusTagger.pagesOf(file.readBytes())!!
        assertTrue(pages.size > OggOpusTagger.pagesOf(original)!!.size)
        assertEquals(pages.indices.map(Int::toLong), pages.map { it.sequence })
        assertEquals(song.videoId, DownloadRelink.idIn(file.readBytes()))
    }

    @Test
    fun `a large file with no head to rewrite is left as it was`() = runBlocking {
        val original = ByteArray(4_096) { 1 }
        val file = File(folder.root, "odd.m4a").apply { writeBytes(original) }
        tagger().embed(file, song, "m4a", null)
        assertArrayEquals(original, file.readBytes())
    }
}
