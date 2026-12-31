package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.Fixtures
import com.fahadali.onemusic.engine.youtube.model.MusicVideoType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Song / Video switch read off saved `next` and `player` responses: which half a track is, what the other half is, and how the
 * two line up, whichever way round YouTube Music puts the pair.
 */
class SongVideoPairTest {

    @Test
    fun playingTheVideo_offersItsSong() {
        val root = Fixtures.json("synthetic_next_video_first.json")
        val pair = assertNotNull(InnertubeParser.parseSongVideoPair(root, "omvFixture1"))

        assertEquals(MusicVideoType.OMV, pair.ownType)
        assertTrue(pair.ownIsVideo)
        assertEquals("atvFixture1", pair.other.videoId)
        assertEquals(MusicVideoType.ATV, pair.otherType)
        assertFalse(pair.other.isVideo)
        assertEquals("Paper Lanterns", pair.other.title)
        // 12.5 s of the video before the song starts: a minute into the video is 47.5 s into the song.
        assertEquals(47_500L, pair.timeMap!!.map(60_000L))
    }

    @Test
    fun playingTheSong_offersItsVideo() {
        val root = Fixtures.json("synthetic_next_song_first.json")
        val pair = assertNotNull(InnertubeParser.parseSongVideoPair(root, "atvFixture1"))

        assertEquals(MusicVideoType.ATV, pair.ownType)
        assertFalse(pair.ownIsVideo)
        assertEquals("omvFixture1", pair.other.videoId)
        assertEquals(MusicVideoType.OMV, pair.otherType)
        assertTrue(pair.other.isVideo)
        assertEquals(72_500L, pair.timeMap!!.map(60_000L))
    }

    @Test
    fun theVideoAsTheCounterpart_isReadBackwards() {
        val root = Fixtures.json("synthetic_next_video_as_counterpart.json")
        val pair = assertNotNull(InnertubeParser.parseSongVideoPair(root, "omvFixture1"))

        assertTrue(pair.ownIsVideo)
        assertEquals("atvFixture1", pair.other.videoId)
        assertEquals(47_500L, pair.timeMap!!.map(60_000L))
        // Seen from the song's side again, the map goes back the other way.
        val song = pair.reversed(Song(videoId = "omvFixture1", title = "Paper Lanterns (Official Video)", artist = "Harbour Lights", thumbnailUrl = null))
        assertEquals("omvFixture1", song.other.videoId)
        assertTrue(song.other.isVideo)
        assertEquals(60_000L, song.timeMap!!.map(47_500L))
    }

    @Test
    fun anUnpairedUpload_hasNoOtherHalfButIsStillAVideo() {
        val root = Fixtures.json("synthetic_next_unpaired_upload.json")

        assertNull(InnertubeParser.parseSongVideoPair(root, "ugcFixture1"))
        assertEquals(MusicVideoType.UGC, InnertubeParser.parseMusicVideoType(root, "ugcFixture1"))
        assertTrue(MusicVideoType.UGC.hasPicture)
        // Other rows are typed on their own endpoints.
        assertEquals(MusicVideoType.ATV, InnertubeParser.parseMusicVideoType(root, "nxtFixture1"))
        assertNull(InnertubeParser.parseMusicVideoType(root, "notInQueue0"))
    }

    @Test
    fun aRowThatIsNotPaired_isNotMistakenForThePair() {
        val root = Fixtures.json("synthetic_next_video_first.json")
        assertNull(InnertubeParser.parseSongVideoPair(root, "nxtFixture1"))
    }

    @Test
    fun thePlayerResponseSaysWhatTheTrackIs() {
        assertEquals(MusicVideoType.OMV, InnertubeParser.parsePlayerVideoType(Fixtures.json("synthetic_player_music_video.json")))
        assertNull(InnertubeParser.parsePlayerVideoType(Fixtures.json("synthetic_next_song_first.json")))
        assertNull(MusicVideoType.of("MUSIC_VIDEO_TYPE_SOMETHING_NEW"))
        assertFalse(MusicVideoType.ATV.hasPicture)
    }
}
