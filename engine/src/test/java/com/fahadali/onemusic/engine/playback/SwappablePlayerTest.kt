package com.fahadali.onemusic.engine.playback

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The facade's rules that need no Android runtime: the order of the session handoff between two decks, how each seek command is
 * passed on, and the reset-position list. The facade itself, on a looper, is covered in the app's Robolectric tests.
 */
class SwappablePlayerTest {

    private val log = mutableListOf<String>()
    private val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

    @Test
    fun theOutgoingDeckLetsGoOfFocusBeforeTheIncomingOneTakesIt() {
        val outgoing = RecordingPlayers.exoPlayer(log, "out")
        val incoming = RecordingPlayers.exoPlayer(log, "in")

        SwappablePlayer.handOff(outgoing, incoming, attributes, moveListeners = { log += "moveListeners" }) { log += "switch" }

        assertEquals(
            listOf(
                "out.setAudioAttributes($attributes,false)",
                "out.setHandleAudioBecomingNoisy(false)",
                "in.setAudioAttributes($attributes,true)",
                "in.setHandleAudioBecomingNoisy(true)",
                "moveListeners",
                "switch",
            ),
            log,
        )
    }

    @Test
    fun aSessionOwnerHoldsFocusAndNoisyTogether() {
        val deck = RecordingPlayers.exoPlayer(log, "deck")
        SwappablePlayer.setSessionOwner(deck, attributes, owns = true)
        SwappablePlayer.setSessionOwner(deck, attributes, owns = false)
        assertEquals(
            listOf(
                "deck.setAudioAttributes($attributes,true)",
                "deck.setHandleAudioBecomingNoisy(true)",
                "deck.setAudioAttributes($attributes,false)",
                "deck.setHandleAudioBecomingNoisy(false)",
            ),
            log,
        )
    }

    private fun seek(command: Int, index: Int = C.INDEX_UNSET, position: Long = 0L, current: Int = 0): String {
        log.clear()
        val delegate = RecordingPlayers.player(log, "d", mapOf("getCurrentMediaItemIndex" to current))
        SwappablePlayer.dispatchSeek(delegate, index, position, command)
        return log.single()
    }

    @Test
    fun everySeekCommandReachesItsOwnMethod() {
        assertEquals("d.seekToNext()", seek(Player.COMMAND_SEEK_TO_NEXT))
        assertEquals("d.seekToNextMediaItem()", seek(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertEquals("d.seekToPrevious()", seek(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertEquals("d.seekToPreviousMediaItem()", seek(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertEquals("d.seekBack()", seek(Player.COMMAND_SEEK_BACK))
        assertEquals("d.seekForward()", seek(Player.COMMAND_SEEK_FORWARD))
        assertEquals("d.seekTo(1234)", seek(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, index = 0, position = 1234L))
    }

    @Test
    fun aJumpToAnotherRowStaysARowSeek() {
        assertEquals("d.seekTo(4,500)", seek(Player.COMMAND_SEEK_TO_MEDIA_ITEM, index = 4, position = 500L))
        assertEquals("d.seekTo(500)", seek(Player.COMMAND_SEEK_TO_MEDIA_ITEM, index = C.INDEX_UNSET, position = 500L))
    }

    @Test
    fun theDefaultPositionOfTheCurrentRowIsNotARowJump() {
        assertEquals("d.seekToDefaultPosition()", seek(Player.COMMAND_SEEK_TO_DEFAULT_POSITION, index = 2, current = 2))
        assertEquals("d.seekToDefaultPosition()", seek(Player.COMMAND_SEEK_TO_DEFAULT_POSITION))
        assertEquals("d.seekToDefaultPosition(5)", seek(Player.COMMAND_SEEK_TO_DEFAULT_POSITION, index = 5, current = 2))
    }

    @Test
    fun anUnsetStartIndexResetsThePositionInsteadOfKeepingIt() {
        val delegate = RecordingPlayers.player(log, "d")
        val items = listOf(MediaItem.Builder().setMediaId("a").build())
        SwappablePlayer.dispatchSetMediaItems(delegate, items, C.INDEX_UNSET, C.TIME_UNSET)
        SwappablePlayer.dispatchSetMediaItems(delegate, items, 0, 2_000L)
        assertEquals(listOf("d.setMediaItems(list1,true)", "d.setMediaItems(list1,0,2000)"), log)
    }

    @Test
    fun anEmptyQueueIsNeverReportedAsPlaying() {
        assertEquals(Player.STATE_IDLE, SwappablePlayer.projectedPlaybackState(timelineEmpty = true, Player.STATE_READY))
        assertEquals(Player.STATE_IDLE, SwappablePlayer.projectedPlaybackState(timelineEmpty = true, Player.STATE_BUFFERING))
        assertEquals(Player.STATE_ENDED, SwappablePlayer.projectedPlaybackState(timelineEmpty = true, Player.STATE_ENDED))
        assertEquals(Player.STATE_READY, SwappablePlayer.projectedPlaybackState(timelineEmpty = false, Player.STATE_READY))
    }
}
