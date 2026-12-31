package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplayFallbackTest {

    @Test
    fun enabledAutoplayRefreshesWhenTheCurrentTrackHasNothingAfterIt() {
        assertTrue(autoplayQueueNeedsRefresh(enabled = true, repeatAll = false, currentIndex = 2, itemCount = 3, loadInProgress = false))
    }

    @Test
    fun anExistingQueueOrALoadUnderWayDoesNotStartAnother() {
        assertFalse(autoplayQueueNeedsRefresh(true, false, 1, 3, false))
        assertFalse(autoplayQueueNeedsRefresh(true, false, 2, 3, true))
    }

    @Test
    fun disabledAutoplayRepeatAllAndNoCurrentTrackDoNotRefresh() {
        assertFalse(autoplayQueueNeedsRefresh(false, false, 0, 1, false))
        assertFalse(autoplayQueueNeedsRefresh(true, true, 0, 1, false))
        assertFalse(autoplayQueueNeedsRefresh(true, false, -1, 0, false))
    }

    private fun song(id: String, title: String, artist: String) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = null)

    @Test
    fun aYouTubeSeedGetsItsRadioAsAutoplayEntries() = runTest {
        val seed = song("seedSeed001", "Seed", "Band").copy(playbackSource = "Search", playbackSourceType = PlaybackSourceType.SEARCH)
        val asked = mutableListOf<String>()
        val batch = loadAutoplayTracks(
            existing = listOf(seed),
            seedSong = seed,
            limit = 2,
            radio = { asked += it; Result.success(listOf(seed, song("aaaaaaaaaaa", "One", "A"), song("bbbbbbbbbbb", "Two", "B"), song("ccccccccccc", "Three", "C"))) },
            likeOf = { null },
        ).getOrThrow()
        assertEquals(listOf("seedSeed001"), asked)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), batch.map { it.videoId })
        assertTrue(batch.all { it.queueTier == QueueTier.AUTOPLAY && it.queueEntryId != null })
        assertTrue("they carry where the queue came from", batch.all { it.playbackSourceType == PlaybackSourceType.SEARCH })
    }

    @Test
    fun aFileSeedAsksForNothing() = runTest {
        val file = song("content://media/external/audio/media/4", "Mine", "Me").copy(localUri = "content://media/external/audio/media/4")
        var asked = false
        val batch = loadAutoplayTracks(emptyList(), file, radio = { asked = true; Result.success(emptyList()) }, likeOf = { null })
        assertTrue(batch.getOrThrow().isEmpty())
        assertFalse(asked)
    }

    @Test
    fun aFailedRadioIsAFailure() = runTest {
        val seed = song("seedSeed001", "Seed", "Band")
        val batch = loadAutoplayTracks(emptyList(), seed, radio = { Result.failure(IllegalStateException("offline")) }, likeOf = { null })
        assertTrue(batch.isFailure)
    }

    @Test
    fun dislikedRadioTracksAreDropped() = runTest {
        val seed = song("seedSeed001", "Seed", "Band")
        val batch = loadAutoplayTracks(
            emptyList(), seed,
            radio = { Result.success(listOf(song("aaaaaaaaaaa", "One", "A"), song("bbbbbbbbbbb", "Two", "B"))) },
            likeOf = { if (it == "aaaaaaaaaaa") LikeStatus.DISLIKE else LikeStatus.LIKE },
        ).getOrThrow()
        assertEquals(listOf("bbbbbbbbbbb"), batch.map { it.videoId })
    }
}
