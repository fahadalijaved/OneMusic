package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.lyrics.FakeSource
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.RepositoryRig
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A download's lyrics: the player's lookup (sources, order, cache), gated on Save lyrics with downloads, bounded, never failing it. */
class LyricsTagTest {

    @get:Rule val folder = TemporaryFolder()

    private val song = Song(videoId = "dQw4w9WgXcQ", title = "Paper Boats", artist = "The Made Up Band", thumbnailUrl = null, durationText = "3:21")

    @Test
    fun `a download gets the lyrics the player would show, in both forms`() = runTest {
        val rig = RepositoryRig(this, folder.root)
        rig.enable(LyricsSource.YOUTUBE_MUSIC)
        rig.of(LyricsSource.YOUTUBE_MUSIC).answer = { FakeSource.wordSynced("Paper boats", "Sail the rain") }
        val found = LyricsTag({ rig.repository }, rig.settings).find(song)
        assertNotNull(found)
        assertEquals("[00:01.00]Paper boats\n[00:03.00]Sail the rain", found!!.plain)
        assertNotNull(found.enhanced)
    }

    @Test
    fun `turned off, nothing is asked`() = runTest {
        val rig = RepositoryRig(this, folder.root)
        rig.enable(LyricsSource.YOUTUBE_MUSIC)
        rig.of(LyricsSource.YOUTUBE_MUSIC).answer = { FakeSource.lineSynced("Paper boats") }
        rig.settings[Keys.LYRICS_IN_DOWNLOADS] = false
        assertNull(LyricsTag({ rig.repository }, rig.settings).find(song))
        assertEquals(0, rig.of(LyricsSource.YOUTUBE_MUSIC).asked)
    }

    @Test
    fun `a source that never answers costs the lyrics after the wait, not the download`() = runTest {
        val rig = RepositoryRig(this, folder.root)
        rig.enable(LyricsSource.YOUTUBE_MUSIC)
        rig.of(LyricsSource.YOUTUBE_MUSIC).apply {
            delayMs = 600_000
            answer = { FakeSource.lineSynced("Too late") }
        }
        assertNull(LyricsTag({ rig.repository }, rig.settings, timeoutMs = 5_000).find(song))
    }

    @Test
    fun `no lyrics anywhere is null`() = runTest {
        val rig = RepositoryRig(this, folder.root)
        rig.enable(LyricsSource.YOUTUBE_MUSIC, LyricsSource.LRCLIB)
        assertNull(LyricsTag({ rig.repository }, rig.settings).find(song))
    }
}
