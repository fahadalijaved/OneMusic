package com.fahadali.onemusic.playback

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.QueueOrderTimeline
import com.fahadali.onemusic.engine.playback.SessionPlayer
import com.fahadali.onemusic.engine.playback.SwappablePlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The session's two player layers on a real looper with real ExoPlayer decks (no media is prepared): the facade projects the
 * playing deck, passes requests through the session player, survives a deck handoff and releases its delegate once.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SwappablePlayerFacadeTest {

    private lateinit var deckA: ExoPlayer
    private lateinit var deckB: ExoPlayer
    private var appShuffle = false
    private var intents = 0

    private val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    private val items = List(4) { MediaItem.Builder().setMediaId("m$it").setUri("file:///music/$it.flac").build() }

    private fun deck() = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).setLooper(Looper.getMainLooper()).build()

    private fun inner(deck: Player) = SessionPlayer(deck, onUserIntent = { intents++ }, shuffleEnabled = { appShuffle })

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Before
    fun setUp() {
        deckA = deck()
        deckB = deck()
    }

    @After
    fun tearDown() {
        deckA.release()
        deckB.release()
    }

    @Test
    fun theFacadeShowsTheDeckAndPassesRequestsThroughTheSessionPlayer() {
        val facade = SwappablePlayer(inner(deckA))
        facade.setMediaItems(items)
        idle()
        assertEquals(4, deckA.mediaItemCount)
        assertEquals(4, facade.mediaItemCount)
        assertTrue(facade.currentTimeline.getWindow(0, androidx.media3.common.Timeline.Window()).mediaItem.mediaId == "m0")

        facade.seekToNextMediaItem()
        idle()
        assertEquals(1, deckA.currentMediaItemIndex)
        assertEquals(1, facade.currentMediaItemIndex)
        assertTrue("requests through the facade are the listener's", intents > 0)
        facade.release()
    }

    @Test
    fun aLyricLineStandsForTheNameOnlyWhereItIsShown() {
        val facade = SwappablePlayer(inner(deckA))
        facade.setMediaItems(listOf(MediaItem.Builder().setMediaId("m0").setUri("file:///music/0.flac").setMediaMetadata(MediaMetadata.Builder().setTitle("Its name").setArtist("Somebody").build()).build()))
        idle()
        var told = 0
        facade.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                told++
            }
        })
        facade.say("What is sung")
        idle()
        assertEquals("What is sung", facade.mediaMetadata.displayTitle)
        assertEquals("Its name", facade.mediaMetadata.title)
        assertEquals("Somebody", facade.mediaMetadata.subtitle)
        assertEquals("a car's radio reads it", "Somebody", facade.mediaMetadata.artist)
        facade.say("What is sung", alone = true)
        idle()
        assertEquals("One UI would write it behind the line", null, facade.mediaMetadata.artist)
        assertEquals("Somebody", facade.mediaMetadata.subtitle)
        facade.say("What is sung")
        idle()
        assertEquals("Somebody", facade.mediaMetadata.artist)
        assertEquals("told of each change, once", 3, told)
        facade.say(null)
        idle()
        assertEquals(null, facade.mediaMetadata.displayTitle)
        assertEquals(4, told)
        facade.release()
    }

    @Test
    fun withTheAppsShuffleOnNextIsStillTheNextRow() {
        appShuffle = true
        val facade = SwappablePlayer(inner(deckA))
        facade.setMediaItems(items, 1, 0L)
        idle()
        assertTrue(facade.shuffleModeEnabled)
        assertEquals(2, facade.nextMediaItemIndex)
        assertEquals(0, facade.previousMediaItemIndex)
        assertEquals(0, QueueOrderTimeline(deckA.currentTimeline).getFirstWindowIndex(true))
        facade.release()
    }

    @Test
    fun anUnsetStartIndexStartsTheNewListFromTheTop() {
        val facade = SwappablePlayer(inner(deckA))
        facade.setMediaItems(items, 3, 0L)
        idle()
        // A shorter list with a reset position must not keep index 3 (which would throw).
        facade.setMediaItems(items.take(2), /* resetPosition = */ true)
        idle()
        assertEquals(2, deckA.mediaItemCount)
        assertEquals(0, deckA.currentMediaItemIndex)
        facade.release()
    }

    @Test
    fun adoptingTheOtherDeckMovesTheSessionToIt() {
        val facade = SwappablePlayer(inner(deckA))
        facade.setMediaItems(items)
        idle()
        deckB.setMediaItems(items.take(1))
        var moved = false
        facade.adopt(deckA, deckB, attributes, moveListeners = { moved = true }) { inner(it) }
        idle()
        assertTrue(moved)
        assertEquals(1, facade.mediaItemCount)
        assertSame(deckB, (facade.current as SessionPlayer).wrappedPlayer)
        facade.release()
    }

    @Test
    fun aVideoSurfaceGoesToThePlayingDeckAndFollowsAHandoff() {
        val seen = mutableListOf<String>()
        fun recording(deck: ExoPlayer, name: String) = object : ForwardingPlayer(inner(deck)) {
            override fun setVideoSurface(surface: Surface?) {
                seen += "$name:${surface != null}"
                super.setVideoSurface(surface)
            }

            override fun clearVideoSurface() {
                seen += "$name:clear"
                super.clearVideoSurface()
            }
        }
        val facade = SwappablePlayer(recording(deckA, "a"))
        val outputs = mutableListOf<Boolean>()
        facade.onVideoOutput = { outputs += it }
        facade.setMediaItems(items)
        idle()
        // Now Playing's picture of a music video: the command is offered, as the deck offers it.
        assertTrue(facade.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE))
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        facade.setVideoSurface(surface)
        idle()
        // The full-screen page's in place of Now Playing's: told of too, for nothing has been drawn there yet.
        val texture2 = SurfaceTexture(1)
        val surface2 = Surface(texture2)
        facade.setVideoSurface(surface2)
        idle()
        facade.switchTo(recording(deckB, "b"))
        idle()
        facade.clearVideoSurface()
        idle()
        assertEquals(listOf("a:true", "a:true", "a:clear", "b:true", "b:clear"), seen)
        assertEquals(listOf(true, true, false), outputs)
        facade.release()
        surface.release()
        texture.release()
        surface2.release()
        texture2.release()
    }

    @Test
    fun releaseReachesTheDelegateOnce() {
        var releases = 0
        val counting = object : ForwardingPlayer(deckA) {
            override fun release() {
                releases++
                super.release()
            }
        }
        val facade = SwappablePlayer(counting)
        facade.release()
        facade.release()
        idle()
        assertEquals(1, releases)
    }
}
