package com.fahadali.onemusic.engine.stats

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeTrackEnricherTest {

    private val track = Song(videoId = "dQw4w9WgXcQ", title = "Track", artist = "Band", thumbnailUrl = null)
    private val linked = track.copy(albumName = "The Album", albumId = "MPREb_album", artistId = "UCartist")

    @Test
    fun theFirstSightNeverWaitsAndLaterOnesAreFilledIn() = runTest {
        val answer = CompletableDeferred<Result<Song>>()
        val asked = mutableListOf<String>()
        val enricher = YouTubeTrackEnricher(backgroundScope) { asked += it; answer.await() }
        assertSame("as it is until the answer comes", track, enricher.enrich(track))
        assertSame(track, enricher.enrich(track))
        runCurrent()
        answer.complete(Result.success(linked))
        runCurrent()
        val filled = enricher.enrich(track)
        assertEquals("The Album", filled.albumName)
        assertEquals("MPREb_album", filled.albumId)
        assertEquals("UCartist", filled.artistId)
        assertEquals("asked once", listOf(track.videoId), asked)
    }

    @Test
    fun aFailedLookupIsNotRepeated() = runTest {
        var calls = 0
        val enricher = YouTubeTrackEnricher(backgroundScope) { calls++; Result.failure(IllegalStateException("offline")) }
        repeat(3) { enricher.enrich(track); runCurrent() }
        assertEquals(1, calls)
        assertNull(enricher.enrich(track).albumName)
    }

    @Test
    fun aFileIsNeverAskedAbout() = runTest {
        var asked = false
        val enricher = YouTubeTrackEnricher(backgroundScope) { asked = true; Result.success(linked) }
        val file = Song(videoId = "content://media/external/audio/media/1", title = "F", artist = "M", thumbnailUrl = null, localUri = "content://media/external/audio/media/1")
        assertSame(file, enricher.enrich(file))
        runCurrent()
        assertTrue(!asked)
    }
}
