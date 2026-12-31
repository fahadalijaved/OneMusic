package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.Mp4Tagger
import com.fahadali.onemusic.engine.download.tag.OggOpusTagger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Finding downloads again after a reinstall: the files of Music/OneMusic (a fake media store listing here) whose heads carry a video
 * id become records; a file another install made is marked not owned; files with no id, or an id that is not one, are left alone.
 */
class DownloadRelinkTest {

    private val mp4 = Mp4Tagger.tag(DownloadEngineTest.fakeMp4(2_000), "Glasshouse", "Ada Mire", "Album", null, false, videoId = "dQw4w9WgXcQ")
    private val ogg = OggOpusTagger.tag(OggFixtures.opusFile(), "Low Tide", "Marlow Fen", null, ByteArray(80_000) { 3 }, "image/jpeg", "aBcDeFgHiJk")

    private fun file(uri: String, owner: String?, added: Long, mime: String = "audio/mp4", title: String = "T") = DownloadRelink.FoundFile(
        uri = uri, path = "/storage/emulated/0/Music/OneMusic/$title.m4a", mime = mime, sizeBytes = 1234, title = title, artist = "Ada Mire",
        album = "Album", durationMs = 200_000, addedAtMs = added, ownerPackage = owner,
    )

    private class Folder(val files: List<DownloadRelink.FoundFile>, val heads: Map<String, ByteArray>) : DownloadRelink.MusicFolder {
        val asked = ArrayList<Int>()
        override fun files() = files
        override fun head(uri: String, maxBytes: Int): ByteArray? = heads[uri]?.let { asked += maxBytes; it.copyOf(minOf(it.size, maxBytes)) }
    }

    @Test
    fun `tagged files become downloads again, owned only when this install made them`() {
        val folder = Folder(
            listOf(
                file("content://media/external/audio/media/1", "com.fahadali.onemusic", 1_000, title = "Glasshouse"),
                file("content://media/external/audio/media/2", null, 2_000, mime = "audio/ogg", title = "Low Tide"),
                file("content://media/external/audio/media/3", "com.other.app", 3_000, title = "Untagged"),
            ),
            mapOf(
                "content://media/external/audio/media/1" to mp4,
                "content://media/external/audio/media/2" to ogg,
                "content://media/external/audio/media/3" to DownloadEngineTest.fakeMp4(500),
            ),
        )
        val records = DownloadRelink(folder, "com.fahadali.onemusic").records(now = 9_000).associateBy { it.videoId }
        assertEquals(setOf("dQw4w9WgXcQ", "aBcDeFgHiJk"), records.keys)
        val first = records.getValue("dQw4w9WgXcQ")
        assertTrue(first.owned)
        assertEquals("Glasshouse", first.song.title)
        assertEquals("Ada Mire", first.song.artist)
        assertEquals("3:20", first.song.durationText)
        assertEquals("content://media/external/audio/media/1", first.uri)
        assertEquals(DownloadOrigin.USER, first.origin)
        assertTrue(first.single)
        val second = records.getValue("aBcDeFgHiJk")
        assertFalse("Android did not say who made it", second.owned)
        assertEquals("audio/ogg", second.mime)
        assertEquals(2_000, second.addedAt)
        assertTrue(folder.asked.all { it == DownloadRelink.HEAD_BYTES })
    }

    @Test
    fun `two files with one id give one record, the newest`() {
        val folder = Folder(
            listOf(file("content://a/1", "com.fahadali.onemusic", 1_000), file("content://a/2", "com.fahadali.onemusic", 5_000)),
            mapOf("content://a/1" to mp4, "content://a/2" to mp4),
        )
        val records = DownloadRelink(folder, "com.fahadali.onemusic").records(0)
        assertEquals(listOf("content://a/2"), records.map { it.uri })
    }

    @Test
    fun `the id is read from a head, and nothing else passes for one`() {
        assertEquals("dQw4w9WgXcQ", DownloadRelink.idIn(mp4))
        assertEquals("aBcDeFgHiJk", DownloadRelink.idIn(ogg.copyOf(8_192)))
        assertNull(DownloadRelink.idIn(DownloadEngineTest.fakeMp4(100)))
        assertNull(DownloadRelink.idIn("xxxxONEMUSIC_ID=not an id".toByteArray()))
        assertNull(DownloadRelink.idIn(ByteArray(0)))
    }

    @Test
    fun `an unreadable listing finds nothing`() {
        val folder = object : DownloadRelink.MusicFolder {
            override fun files(): List<DownloadRelink.FoundFile> = throw SecurityException("no access")
            override fun head(uri: String, maxBytes: Int): ByteArray? = null
        }
        assertTrue(DownloadRelink(folder, "com.fahadali.onemusic").records(0).isEmpty())
    }
}
