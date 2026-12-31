package com.fahadali.onemusic.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PartyGate
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.video.Counterparts
import com.fahadali.onemusic.engine.playback.video.Picture
import com.fahadali.onemusic.engine.playback.video.PictureFinder
import com.fahadali.onemusic.engine.playback.video.PictureUris
import com.fahadali.onemusic.engine.playback.video.VideoGate
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoModeFeature
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.youtube.model.MusicVideoType
import com.fahadali.onemusic.engine.youtube.model.SongVideoPair
import com.fahadali.onemusic.engine.youtube.model.VersionTimeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The Song / Video switch in the service, on a real (unprepared) ExoPlayer: the picture is merged in only while Now Playing gives
 * it a surface, the video track goes off in the background and comes back on return, a song is swapped for its video at the
 * matching moment and back, and a picture that fails leaves the music playing.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class VideoModeFeatureTest {

    private lateinit var deck: ExoPlayer
    private lateinit var scope: CoroutineScope
    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 16)
    private var now = 0L
    private var preferSongs = false
    private val offers = mutableListOf<VideoOffer>()
    private val listeners = mutableListOf<Player.Listener>()
    private val found = mutableListOf<String>()
    private var hasPicture = true
    private var inParty = false
    private val gate = object : PartyGate by PartyGate.None {
        override val inParty get() = this@VideoModeFeatureTest.inParty
    }

    private val omv = Song(videoId = "omvFixture1", title = "Paper Lanterns (Official Video)", artist = "Harbour Lights", thumbnailUrl = null, isVideo = true)
    private val atv = Song(videoId = "atvFixture1", title = "Paper Lanterns", artist = "Harbour Lights", thumbnailUrl = null)
    private val next = Song(videoId = "nxtFixture1", title = "Tidewater", artist = "Ada Ferreira", thumbnailUrl = null)

    /** YouTube Music's pair: the video opens on 12.5 s before the song. */
    private val map = VersionTimeMap(listOf(VersionTimeMap.Segment(fromStartMs = 0, toStartMs = 12_500, durationMs = 210_000)))

    private val counterparts = object : Counterparts {
        override fun typeOf(videoId: String) = when (videoId) {
            omv.videoId -> MusicVideoType.OMV
            atv.videoId -> MusicVideoType.ATV
            else -> null
        }

        override suspend fun pairOf(song: Song): SongVideoPair? = when (song.videoId) {
            atv.videoId -> SongVideoPair(MusicVideoType.ATV, omv, MusicVideoType.OMV, map)
            omv.videoId -> SongVideoPair(MusicVideoType.OMV, atv, MusicVideoType.ATV, map.inverted())
            else -> null
        }

        override fun swappedFrom(audioId: String): Song? = null
        override fun timeMap(fromId: String, toId: String): VersionTimeMap? = when (fromId to toId) {
            atv.videoId to omv.videoId -> map
            omv.videoId to atv.videoId -> map.inverted()
            else -> null
        }
    }

    private val finder = PictureFinder { id, height ->
        found += "$id@$height"
        if (hasPicture) Picture(id, "https://rr1---sn-test.googlevideo.com/videoplayback?id=$id", 1280, 720, "video/webm", emptyMap(), listOf(1080, 720, 480)) else null
    }

    private lateinit var feature: VideoModeFeature

    private inner class Host : ServiceHost {
        override val context: Context get() = ApplicationProvider.getApplicationContext()
        override val settings = SettingsStore(context.getSharedPreferences("video-mode-test", Context.MODE_PRIVATE))
        override val runtime = RuntimeState()
        override val scope: CoroutineScope get() = this@VideoModeFeatureTest.scope
        override val player: ExoPlayer get() = deck
        override val sessionPlayer: Player get() = deck
        override val events: SharedFlow<PlaybackEvent> get() = this@VideoModeFeatureTest.events
        override val party: PartyGate get() = gate
        override fun addDeckListener(listener: Player.Listener) {
            listeners += listener
            super.addDeckListener(listener)
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Before
    fun setUp() {
        deck = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).setLooper(Looper.getMainLooper()).build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        // The service tells features of a new current track the same way.
        deck.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                events.tryEmit(PlaybackEvent.TrackChanged(mediaItem, previousEnded = false))
            }
        })
        feature = VideoModeFeature(
            counterparts = counterparts,
            pictures = finder,
            preferSongs = { preferSongs },
            maxHeight = { 720 },
            clock = { now },
            publish = { offers += it },
            io = Dispatchers.Unconfined,
        )
    }

    @After
    fun tearDown() {
        feature.onDetach()
        scope.cancel()
        deck.release()
    }

    private fun play(vararg songs: Song, at: Long = 30_000) {
        deck.setMediaItems(songs.mapIndexed { i, s -> s.copy(queueEntryId = "e$i").toMediaItem() }, 0, at)
        idle()
        feature.onAttach(Host())
        idle()
    }

    /** The player has drawn a frame: said to its listeners, as its video renderer has it said. */
    private fun firstFrame() {
        listeners.forEach { it.onRenderedFirstFrame() }
        idle()
    }

    private val address get() = deck.currentMediaItem?.localConfiguration?.uri?.toString()
    private val merged get() = PictureUris.pictureHeightOf(address) != null
    private val videoTrackOff get() = C.TRACK_TYPE_VIDEO in deck.trackSelectionParameters.disabledTrackTypes

    @Test
    fun inAPartyThereIsNoSwitchAndTheSongStaysTheOneEveryoneHears() {
        play(atv, next)
        assertTrue(feature.current.available)

        inParty = true
        feature.onParty()
        feature.onSurface(true)
        feature.setMode(video = true)
        idle()
        assertFalse(feature.current.available)
        assertEquals(atv.videoId, deck.currentMediaItem?.mediaId)
        assertTrue(videoTrackOff)
        assertTrue(found.isEmpty())

        inParty = false
        feature.onParty()
        assertTrue(feature.current.available)
    }

    @Test
    fun aVideoOnScreenPlaysWithItsPictureAndFallsBackToAudioInTheBackground() {
        play(omv, next)
        // Played in the background: offered, on Video (the setting is off), but nothing loads.
        assertEquals(VideoOffer(mediaId = omv.videoId, available = true, mode = VideoMode.VIDEO), feature.current)
        assertFalse(merged)
        assertTrue(videoTrackOff)

        // Now Playing opens on it: the picture is found and merged into the same row, at the same moment.
        feature.onSurface(true)
        idle()
        assertEquals(listOf("omvFixture1@720"), found)
        assertTrue(merged)
        assertEquals(omv.videoId, deck.currentMediaItem?.mediaId)
        assertEquals("e0", deck.currentMediaItem?.queueEntryId)
        assertEquals(30_000L, deck.currentPosition)
        assertFalse(videoTrackOff)

        // Locked: a moment's grace, then audio alone from the same stream.
        feature.onSurface(false)
        now += 500
        idle()
        assertFalse("a turn of the phone keeps the picture", videoTrackOff)
        now += VideoGate.GRACE_MS
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(VideoGate.GRACE_MS))
        assertTrue(videoTrackOff)
        assertTrue("the row is not reloaded", merged)

        // Unlocked: the picture is back, nothing looked up again.
        feature.onSurface(true)
        idle()
        assertFalse(videoTrackOff)
        assertEquals(1, found.size)
    }

    @Test
    fun songSideTurnsThePictureOffAndSwapsToTheSong() {
        play(omv, next)
        feature.onSurface(true)
        idle()
        assertTrue(merged)

        feature.setMode(false)
        idle()
        // The video's song plays in its place, at the matching moment of the music (12.5 s less), as audio.
        assertEquals(atv.videoId, deck.currentMediaItem?.mediaId)
        assertEquals("e0", deck.currentMediaItem?.queueEntryId)
        assertEquals(17_500L, deck.currentPosition)
        assertFalse(merged)
        assertTrue(videoTrackOff)
        assertEquals(VideoMode.SONG, feature.current.mode)
        assertTrue("the song still offers its video", feature.current.available)
    }

    @Test
    fun aSongSwitchedToVideoBecomesItsVideoAtTheSameMoment() {
        preferSongs = true
        play(atv, next)
        assertEquals(VideoOffer(mediaId = atv.videoId, available = true, mode = VideoMode.SONG), feature.current)
        feature.onSurface(true)
        idle()
        assertFalse("Song: nothing is swapped", merged)

        feature.setMode(true)
        idle()
        assertEquals(omv.videoId, deck.currentMediaItem?.mediaId)
        assertEquals("e0", deck.currentMediaItem?.queueEntryId)
        assertEquals(42_500L, deck.currentPosition)
        assertTrue(merged)
        assertFalse(videoTrackOff)
        assertEquals(VideoMode.VIDEO, feature.current.mode)
        // The choice holds for the video even though songs are preferred: the setting's swap leaves it alone.
        assertTrue(feature.keepsVideo(omv.videoId))
    }

    @Test
    fun aSongWithoutAVideoOffersNoSwitch() {
        play(next, omv)
        assertEquals(next.videoId, feature.current.mediaId)
        assertFalse(feature.current.available)
        feature.onSurface(true)
        idle()
        assertTrue(found.isEmpty())
    }

    @Test
    fun aMissingPictureLeavesTheSongPlaying() {
        hasPicture = false
        play(omv, next)
        feature.onSurface(true)
        idle()
        assertFalse(merged)
        assertTrue(feature.current.failed)
        assertEquals(VideoMode.SONG, feature.current.mode)

        // The switch is still there, and Video tapped again looks again.
        assertTrue(feature.current.available)
        assertEquals(1, found.size)
        hasPicture = true
        feature.setMode(true)
        idle()
        assertEquals(2, found.size)
        assertTrue(merged)
        assertFalse(feature.current.failed)
    }

    @Test
    fun aPictureThatFailsWhilePlayingGivesWayToTheAudio() {
        play(omv, next)
        feature.onSurface(true)
        idle()
        assertTrue(merged)

        val handled = feature.onPlayerError(PlaybackException("picture refused", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        idle()
        assertTrue(handled)
        assertFalse(merged)
        assertEquals(omv.videoId, deck.currentMediaItem?.mediaId)
        assertEquals(30_000L, deck.currentPosition)
        assertTrue(feature.current.failed)
        // Once the row is audio, an error is the ordinary recovery's.
        assertFalse(feature.onPlayerError(PlaybackException("again", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)))
    }

    /** Until a frame has been drawn into the view that has the picture now, the screens show that it is on its way. */
    @Test
    fun thePictureCountsAsThereOnceAFrameIsDrawn() {
        play(omv, next)
        feature.onSurface(true)
        idle()
        assertTrue(merged)
        assertFalse(feature.current.drawn)
        firstFrame()
        assertTrue(feature.current.drawn)

        // Over the whole screen: another view, empty at first.
        feature.onSurface(true)
        assertFalse(feature.current.drawn)
        firstFrame()
        assertTrue(feature.current.drawn)

        feature.onSurface(false)
        assertFalse(feature.current.drawn)
    }

    @Test
    fun aFrameOfTheLastSongIsNoneOfThisOnes() {
        play(omv, next)
        feature.onSurface(true)
        idle()
        firstFrame()
        deck.seekToNextMediaItem()
        idle()
        assertFalse(feature.current.drawn)
    }

    /** Now Playing open on a song that has a video: looked up ahead, and nothing about what plays changes. */
    @Test
    fun theVideoOfASongIsLookedUpAhead() {
        preferSongs = true
        play(atv, next)
        feature.prepare()
        idle()
        assertEquals(listOf("omvFixture1@720"), found)
        assertEquals(atv.videoId, deck.currentMediaItem?.mediaId)
        assertEquals(VideoOffer(mediaId = atv.videoId, available = true, mode = VideoMode.SONG), feature.current)
    }

    @Test
    fun nothingIsLookedUpAheadWithoutAVideoOrInAParty() {
        play(next, omv)
        feature.prepare()
        inParty = true
        deck.seekToNextMediaItem()
        idle()
        feature.prepare()
        idle()
        assertTrue(found.isEmpty())
    }

    @Test
    fun theNextTrackDoesNotKeepAPicture() {
        play(omv, next)
        feature.onSurface(true)
        idle()
        assertTrue(merged)
        deck.seekToNextMediaItem()
        idle()
        assertEquals(next.videoId, deck.currentMediaItem?.mediaId)
        val previous = deck.getMediaItemAt(0).localConfiguration?.uri?.toString()
        assertNull("the row behind plays as audio when it comes back", PictureUris.pictureHeightOf(previous))
        assertTrue(videoTrackOff)
    }
}
