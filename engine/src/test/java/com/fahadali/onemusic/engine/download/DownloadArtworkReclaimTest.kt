package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.MediaTagger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadArtworkReclaimTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_700_000_000_000L
    private val day = MediaTagger.ORPHAN_MIN_AGE_MS

    private fun sidecar(name: String, ageMs: Long): File {
        val file = File(temp.root, name)
        file.writeBytes(ByteArray(32))
        assertTrue(file.setLastModified(now - ageMs))
        return file
    }

    @Test
    fun `old unreferenced artwork is reclaimed`() {
        val orphan = sidecar("aaaaaaaa.jpg", 2 * day)
        assertEquals(listOf(orphan), MediaTagger.orphanedArtwork(temp.root, emptySet(), now))
    }

    @Test
    fun `artwork a download record still names survives`() {
        sidecar("bbbbbbbb.jpg", 30 * day)
        assertTrue(MediaTagger.orphanedArtwork(temp.root, setOf("bbbbbbbb.jpg"), now).isEmpty())
    }

    @Test
    fun `fresh artwork is treated as an in-flight download`() {
        sidecar("cccccccc.jpg", 1_000L)
        assertTrue(MediaTagger.orphanedArtwork(temp.root, emptySet(), now).isEmpty())
    }

    @Test
    fun `records name their sidecars by file name`() {
        assertEquals("aaaa.jpg", MediaTagger.sidecarName("file:///data/user/0/x/files/downloads/art/aaaa.jpg"))
        assertNull(MediaTagger.sidecarName("https://i.ytimg.com/remote.jpg"))
        assertNull(MediaTagger.sidecarName(null))
    }

    @Test
    fun `non-sidecar files and partial writes are left alone`() {
        val note = File(temp.root, "note.txt").apply {
            writeText("keep")
            setLastModified(now - 30 * day)
        }
        val part = File(temp.root, ".dddddddd.jpg.part").apply {
            writeBytes(ByteArray(8))
            setLastModified(now - 30 * day)
        }
        assertTrue(MediaTagger.orphanedArtwork(temp.root, emptySet(), now).isEmpty())
        assertTrue(note.exists() && part.exists())
    }
}
