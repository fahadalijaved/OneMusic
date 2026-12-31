package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.lineSynced
import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.plain
import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.wordSynced
import com.fahadali.onemusic.engine.lyrics.LyricsSource.KUGOU
import com.fahadali.onemusic.engine.lyrics.LyricsSource.LRCLIB
import com.fahadali.onemusic.engine.lyrics.LyricsSource.LRC_RED
import com.fahadali.onemusic.engine.lyrics.LyricsSource.YOUTUBE_MUSIC
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Which answer the race keeps: timed beats plain, word timing beats line timing, and the setting's order breaks ties. */
class LyricsPickTest {

    @get:Rule val folder = TemporaryFolder()

    private fun TestScope.rig() = RepositoryRig(this, folder.root)

    @Test
    fun `plain lyrics found first do not shadow line-synced ones`() = runTest {
        val rig = rig()
        rig.of(YOUTUBE_MUSIC).answer = { plain("plain words") }
        rig.of(LRCLIB).answer = { lineSynced("timed words") }
        val found = rig.repository.forTrack(RepositoryRig.streamed) as LyricsResult.Found
        assertEquals(LRCLIB, found.source)
        assertEquals(LyricsSync.LINE, found.sync)
    }

    @Test
    fun `plain lyrics are still the answer when nothing is timed`() = runTest {
        val rig = rig()
        rig.of(YOUTUBE_MUSIC).answer = { plain("plain words") }
        val found = rig.repository.forTrack(RepositoryRig.streamed) as LyricsResult.Found
        assertEquals(YOUTUBE_MUSIC, found.source)
        assertEquals(LyricsSync.NONE, found.sync)
    }

    @Test
    fun `of two line-synced answers the one first in the setting's order wins`() = runTest {
        val rig = rig()
        rig.enable(LRCLIB, YOUTUBE_MUSIC)
        rig.of(YOUTUBE_MUSIC).answer = { lineSynced("from the first source") }
        rig.of(LRCLIB).apply { delayMs = 3_000; answer = { lineSynced("from the preferred source") } }
        val found = rig.repository.forTrack(RepositoryRig.streamed) as LyricsResult.Found
        assertEquals(LRCLIB, found.source)
    }

    @Test
    fun `word timing beats line timing wherever it is in the order`() = runTest {
        val rig = rig()
        rig.enable(YOUTUBE_MUSIC, LRCLIB, LRC_RED)
        rig.of(YOUTUBE_MUSIC).answer = { lineSynced("line timed") }
        rig.of(LRC_RED).apply { delayMs = 5_000; answer = { wordSynced("word timed") } }
        val found = rig.repository.forTrack(RepositoryRig.streamed) as LyricsResult.Found
        assertEquals(LRC_RED, found.source)
        assertEquals(LyricsSync.WORD, found.sync)
        assertEquals(ProviderState.FOUND, found.others[YOUTUBE_MUSIC])
        assertEquals(ProviderState.FOUND, found.others[LRC_RED])
    }

    @Test
    fun `once a line-synced answer is in, only a source that could time words is waited on`() = runTest {
        val rig = rig()
        rig.enable(YOUTUBE_MUSIC, LRCLIB, KUGOU)
        rig.of(YOUTUBE_MUSIC).answer = { lineSynced("line timed") }
        rig.of(LRCLIB).apply { delayMs = 10_000; answer = { lineSynced("slow") } }
        rig.of(KUGOU).apply { delayMs = 10_000; answer = { lineSynced("slow too") } }
        val found = rig.repository.forTrack(RepositoryRig.streamed) as LyricsResult.Found
        assertEquals(YOUTUBE_MUSIC, found.source)
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(ProviderState.NOT_FETCHED, found.others[LRCLIB])
    }

    @Test
    fun `a source turned off is not asked`() = runTest {
        val rig = rig()
        rig.enable(LRCLIB)
        rig.of(YOUTUBE_MUSIC).answer = { wordSynced("never asked") }
        rig.of(LRCLIB).answer = { plain("asked") }
        assertEquals(LRCLIB, (rig.repository.forTrack(RepositoryRig.streamed) as LyricsResult.Found).source)
        assertEquals(0, rig.of(YOUTUBE_MUSIC).asked)
    }
}
