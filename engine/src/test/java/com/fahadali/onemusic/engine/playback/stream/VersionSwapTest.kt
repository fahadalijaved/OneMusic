package com.fahadali.onemusic.engine.playback.stream

import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.VersionTimeMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** "Play songs instead of music videos" ([VersionSwap]): which tracks are swapped, for what, and where the song picks up. */
class VersionSwapTest {

    private val video = Song(
        "omvideo0001", "Low Tide (Official Video)", "Marlow Fen", null, durationText = "3:52", isVideo = true,
        queueTier = QueueTier.AUTOPLAY, queueEntryId = "entry-7", radioName = "Low Tide", playbackSource = "Low Tide",
        playbackSourceType = PlaybackSourceType.SHARED_LINK, playbackSourceId = "omvideo0001",
    )
    private val song = Song("atvaudio001", "Low Tide", "Marlow Fen", null, durationText = "3:40")
    private val file = Song("content://media/external/audio/media/3", "Clip", "Me", null, isVideo = true, localUri = "content://media/external/audio/media/3")

    private var enabled = true
    private var signedIn = true
    private val map = VersionTimeMap(listOf(VersionTimeMap.Segment(fromStartMs = 12_000, toStartMs = 0, durationMs = 200_000)))

    private fun swap(resolve: suspend (Song) -> Song = { song }) = VersionSwap(
        enabled = { enabled },
        signedIn = { signedIn },
        resolveAudio = resolve,
        timeMap = { from, to -> if (from == video.videoId && to == song.videoId) map else null },
    )

    @Test
    fun onlyAYouTubeMusicVideoIsSwappedSignedInWithTheSwitchOn() {
        val swap = swap()
        assertTrue(swap.wants(video))
        assertFalse(swap.wants(song), "a song is a song")
        assertFalse(swap.wants(file), "a file on the phone stays as it is")
        enabled = false
        assertFalse(swap.wants(video))
        enabled = true
        signedIn = false
        assertFalse(swap.wants(video))
    }

    @Test
    fun theSongTakesTheVideosPlaceInTheQueue() = runTest {
        val audio = swap().audioFor(video)
        assertEquals(song.videoId, audio.videoId)
        assertFalse(audio.isVideo)
        assertEquals(video.queueTier, audio.queueTier)
        assertEquals(video.queueEntryId, audio.queueEntryId)
        assertEquals(video.radioName, audio.radioName)
        assertEquals(video.playbackSourceType, audio.playbackSourceType)
    }

    @Test
    fun withNoSongOrNoAnswerInTimeTheVideoPlaysAsItIs() = runTest {
        assertSame(video, swap(resolve = { it }).audioFor(video))
        assertSame(video, swap(resolve = { it.copy(videoId = "othervid001", isVideo = true) }).audioFor(video))
        assertSame(video, swap(resolve = { delay(60_000); song }).audioFor(video, timeoutMs = 4_000))
        signedIn = false
        var asked = false
        assertSame(video, swap(resolve = { asked = true; song }).audioFor(video))
        assertFalse(asked, "signed out nothing is asked")
    }

    @Test
    fun theSongPicksUpWhereTheVideoWasThroughYouTubesMap() {
        val swap = swap()
        assertEquals(30_000L, swap.positionIn(video.videoId, song.videoId, 42_000L))
        // A pair found by search has no map: the same moment.
        assertEquals(42_000L, swap.positionIn("othervid001", song.videoId, 42_000L))
    }
}
