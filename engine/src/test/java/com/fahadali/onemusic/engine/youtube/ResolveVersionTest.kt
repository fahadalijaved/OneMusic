package com.fahadali.onemusic.engine.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A track's other version ([VersionResolver]): signed in only, YouTube's own pairing first, then a careful search. */
class ResolveVersionTest {

    private val video = Song("omvideo0001", "Low Tide (Official Video)", "Marlow Fen", null, durationText = "3:52", isVideo = true)
    private val song = Song("atvaudio001", "Low Tide", "Marlow Fen", null, durationText = "3:40")

    private fun panel(videoId: String, title: String, type: String, byline: String) = """
        { "playlistPanelVideoRenderer": {
            "videoId": "$videoId",
            "title": { "runs": [ { "text": "$title" } ] },
            "longBylineText": { "runs": [ { "text": "$byline" } ] },
            "navigationEndpoint": { "watchEndpoint": { "videoId": "$videoId",
              "watchEndpointMusicSupportedConfigs": { "watchEndpointMusicConfig": { "musicVideoType": "$type" } } } } } }"""

    /** The watch queue of the video, paired by YouTube with its song: the video opens on 12s before the song starts. */
    private val paired: JsonElement = Json.parseToJsonElement(
        """
        { "contents": [ { "playlistPanelVideoWrapperRenderer": {
            "primaryRenderer": ${panel(video.videoId, video.title, "MUSIC_VIDEO_TYPE_OMV", "Marlow Fen • 1M views")},
            "counterpart": [ { "counterpartRenderer": ${panel(song.videoId, song.title, "MUSIC_VIDEO_TYPE_ATV", "Marlow Fen • Harbour • 2024")},
              "segmentMap": { "segment": [ { "primaryVideoStartTimeMilliseconds": "12000",
                "counterpartVideoStartTimeMilliseconds": "0", "durationMilliseconds": "200000" } ] } } ]
        } } ] }""",
    )

    private var signedIn = true
    private var nextAnswer: JsonElement = JsonObject(emptyMap())
    private val searches = mutableListOf<Pair<String, OnlineSearchFilter>>()
    private var searchAnswer: Result<List<Song>> = Result.success(emptyList())

    private fun resolver() = VersionResolver(
        signedIn = { signedIn },
        next = { nextAnswer },
        search = { query, filter -> searches += query to filter; searchAnswer },
    )

    @Test
    fun signedOutNothingIsAskedAndTheTrackStays() = runTest {
        signedIn = false
        val versions = resolver()
        assertSame(video, versions.resolveAudio(video))
        assertNull(versions.resolveVideo(song))
        assertNull(versions.officialVersion(video, wantAudio = true))
        assertTrue(searches.isEmpty())
    }

    @Test
    fun youTubesOwnPairingComesFirstWithItsTimeMapBothWays() = runTest {
        nextAnswer = paired
        val versions = resolver()
        val audio = versions.resolveAudio(video)
        assertEquals(song.videoId, audio.videoId)
        assertTrue(searches.isEmpty())
        assertEquals(30_000L, versions.timeMap(video.videoId, song.videoId)!!.map(42_000L))
        assertEquals(42_000L, versions.timeMap(song.videoId, video.videoId)!!.map(30_000L))
        assertEquals(audio, versions.cachedAudioVersion(video.videoId))
    }

    @Test
    fun withoutAPairTheSearchFindsTheRecordingAndRefusesOtherTakes() = runTest {
        searchAnswer = Result.success(
            listOf(
                Song("remix000001", "Low Tide (Remix)", "Marlow Fen", null, durationText = "3:41"),
                song,
            ),
        )
        val versions = resolver()
        assertEquals(song.videoId, versions.resolveAudio(video).videoId)
        assertEquals(OnlineSearchFilter.SONGS, searches.first().second)
        assertNull(versions.timeMap(video.videoId, song.videoId), "a pair found by search has no map")
    }

    @Test
    fun aFailedSearchIsAskedAgainButNothingFoundIsKept() = runTest {
        searchAnswer = Result.failure(IOException("no network"))
        val versions = resolver()
        assertSame(video, versions.resolveAudio(video))
        val asked = searches.size
        versions.resolveAudio(video)
        assertTrue(searches.size > asked, "a failure is not kept")
        searchAnswer = Result.success(emptyList())
        versions.resolveAudio(video)
        val settled = searches.size
        assertSame(video, versions.resolveAudio(video))
        assertEquals(settled, searches.size, "nothing found is an answer, kept")
    }

    @Test
    fun aSongsVideoIsLookedForAmongVideosAndNoneIsKept() = runTest {
        val versions = resolver()
        assertNull(versions.resolveVideo(song))
        assertTrue(searches.all { it.second == OnlineSearchFilter.VIDEOS })
        val asked = searches.size
        assertNull(versions.resolveVideo(song))
        assertEquals(asked, searches.size)
        // A video is never asked for its own video.
        assertNull(versions.resolveVideo(video))
    }
}
