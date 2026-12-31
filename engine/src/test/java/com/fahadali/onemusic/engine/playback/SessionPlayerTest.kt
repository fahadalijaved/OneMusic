package com.fahadali.onemusic.engine.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The session player's door rules, around a recording deck. */
class SessionPlayerTest {

    private val log = mutableListOf<String>()
    private var intents = 0
    private var shuffle = false
    private var shuffleRequests = 0
    private val moved = mutableListOf<String>()

    private val items = List(6) { MediaItem.Builder().setMediaId("m$it").build() }

    private var state = Player.STATE_READY
    private var meantToPlay = false

    private fun deck(current: Int = 2) = RecordingPlayers.player(
        log, "deck",
        mapOf(
            "getPlayWhenReady" to { _: Array<Any?> -> meantToPlay },
            "getMediaItemCount" to items.size,
            "getCurrentMediaItemIndex" to current,
            "getMediaItemAt" to { args: Array<Any?> -> items[args[0] as Int] },
            "getCurrentMediaItem" to items[current],
            "getMaxSeekToPreviousPosition" to 10_000L,
            "getSeekBackIncrement" to 5_000L,
            "getPlaybackState" to { _: Array<Any?> -> state },
        ),
    )

    private fun sessionPlayer(
        party: PartyGate = PartyGate.None,
        remote: RemoteOutput = RemoteOutput.None,
        transition: TransitionState = TransitionState.None,
        current: Int = 2,
    ) = SessionPlayer(
        deck(current), party, remote, transition,
        onUserIntent = { intents++ },
        shuffleEnabled = { shuffle },
        onShuffleRequest = { shuffleRequests++ },
        onRowsMoved = { rows -> moved += rows.map { it.mediaId } },
    )

    @Test
    fun everyRequestFromOutsideIsTheListenersIntent() {
        val player = sessionPlayer()
        player.play()
        player.pause()
        player.seekTo(1_000L)
        player.seekToNext()
        player.seekToNextMediaItem()
        player.seekToPreviousMediaItem()
        player.addMediaItems(listOf(items[0]))
        player.removeMediaItem(4)
        player.moveMediaItem(4, 5)
        player.clearMediaItems()
        player.stop()
        assertEquals(11, intents)
    }

    @Test
    fun previousFromAControllerRestartsLikeBackInTheApp() {
        sessionPlayer().seekToPreviousMediaItem()
        assertEquals(listOf("deck.seekToPrevious()"), log)
    }

    @Test
    fun anEarlierRowIsAPlainSeekAndALaterRowIsAJumpThatDoesNotStartPlayback() {
        val player = sessionPlayer(current = 2)
        player.seekTo(0, 700L)
        assertEquals(listOf("deck.seekTo(0,700)"), log)
        log.clear()
        player.seekTo(4, 0L)
        assertTrue(log.toString(), "deck.seekTo(4,0)" in log)
        assertFalse(log.toString(), "deck.play()" in log)
        log.clear()
        player.seekTo(9, 0L)
        assertEquals("a row that does not exist is ignored", emptyList<String>(), log)
    }

    @Test
    fun aRowPickedFromASystemSurfaceFollowsTheSameJumpRules() {
        val player = sessionPlayer(current = 2)
        player.seekToDefaultPosition(0)
        assertEquals(listOf("deck.seekToDefaultPosition(0)"), log)
        log.clear()
        player.seekToDefaultPosition(4)
        assertTrue(log.toString(), "deck.seekTo(4,${C.TIME_UNSET})" in log)
        assertFalse(log.toString(), "deck.seekToDefaultPosition(4)" in log)
        assertFalse(log.toString(), "deck.play()" in log)
        assertEquals(2, intents)
    }

    @Test
    fun shuffleIsTheAppsAndNeverReachesTheDeck() {
        val player = sessionPlayer()
        assertFalse(player.shuffleModeEnabled)
        player.shuffleModeEnabled = true
        assertEquals(1, shuffleRequests)
        shuffle = true
        assertTrue(player.shuffleModeEnabled)
        player.shuffleModeEnabled = true
        assertEquals("asking for the state it is already in changes nothing", 1, shuffleRequests)
        player.shuffleModeEnabled = false
        assertEquals(2, shuffleRequests)
        assertFalse(log.any { "setShuffleModeEnabled" in it })
    }

    @Test
    fun aShuffleChangeIsAnnouncedToListenersAddedThroughThePlayer() {
        val player = sessionPlayer()
        val heard = mutableListOf<String>()
        val listener = object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                heard += "changed:$shuffleModeEnabled"
            }

            // The event set itself is an Android SparseBooleanArray, empty on the plain JVM: only its arrival is checked here.
            override fun onEvents(player: Player, events: Player.Events) {
                heard += "events"
            }
        }
        player.addListener(listener)
        player.onShuffleChanged(true)
        assertEquals(listOf("changed:true", "events"), heard)
        player.removeListener(listener)
        player.onShuffleChanged(false)
        assertEquals(2, heard.size)
    }

    @Test
    fun aLockedPartyRefusesTransportAndQueueEditsButNotStop() {
        var refused = 0
        var stopped = 0
        val locked = object : PartyGate by PartyGate.None {
            override val inParty = true
            override val controlsLocked = true
            override fun onStopped() {
                stopped++
            }
            override fun onLockedTransport(playing: Boolean) = true
            override fun onRefused() {
                refused++
            }
        }
        val player = sessionPlayer(party = locked)
        player.play()
        player.pause()
        player.seekTo(3, 0L)
        player.seekToNext()
        player.addMediaItems(listOf(items[0]))
        player.removeMediaItems(3, 4)
        player.shuffleModeEnabled = true
        assertEquals(emptyList<String>(), log)
        assertEquals(0, shuffleRequests)
        assertEquals("the listener hears why nothing happens", 5, refused)
        player.stop()
        assertEquals(listOf("deck.stop()"), log)
        assertEquals(5, refused)
        assertEquals("the party hears of it as this phone going quiet, not as a wish for everybody", 1 to 0, stopped to intents)
    }

    @Test
    fun aPartyCanHoldBackAPlay() {
        val deferring = object : PartyGate by PartyGate.None {
            override fun shouldDeferPlay() = true
        }
        sessionPlayer(party = deferring).play()
        assertEquals(emptyList<String>(), log)
        assertEquals(1, intents)
    }

    @Test
    fun aPartyPlaysEverySongOnceAndAtItsOwnSpeed() {
        val party = object : PartyGate by PartyGate.None {
            override val inParty = true
        }
        val player = sessionPlayer(party = party)
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.setPlaybackSpeed(1.5f)
        player.playbackParameters = PlaybackParameters(1.5f)
        assertEquals(emptyList<String>(), log)
        assertEquals("what keeps it in time is not shown as a speed", PlaybackParameters.DEFAULT, player.playbackParameters)
    }

    @Test
    fun whileAPartyIsAboutToStartThePlayerLoadsAndIsNotPaused() {
        var holds = true
        val party = object : PartyGate by PartyGate.None {
            override val holdsPlay get() = holds
        }
        val player = sessionPlayer(party = party)
        assertEquals(true to Player.STATE_BUFFERING, player.playWhenReady to player.playbackState)
        holds = false
        assertEquals(false to Player.STATE_READY, player.playWhenReady to player.playbackState)
    }

    @Test
    fun aRemoteSpeakerTakesTransportAndPosition() {
        val remoteLog = mutableListOf<String>()
        val remote = object : RemoteOutput {
            override val active = true
            override val playWhenReady = true
            override val isPlaying = true
            override val playbackState = Player.STATE_BUFFERING
            override val positionMs = 42_000L
            override fun play() { remoteLog += "play" }
            override fun pause() { remoteLog += "pause" }
            override fun seekTo(positionMs: Long) { remoteLog += "seek:$positionMs" }
        }
        val player = sessionPlayer(remote = remote)
        player.play()
        player.pause()
        player.seekTo(5_000L)
        player.seekBack()
        player.seekToPrevious()
        assertEquals(listOf("play", "pause", "seek:5000", "seek:37000", "seek:0"), remoteLog)
        assertEquals(emptyList<String>(), log)
        assertTrue(player.isPlaying)
        assertEquals(42_000L, player.currentPosition)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
    }

    @Test
    fun aSkipAbandonsATransitionAndAPauseStopsItsVisual() {
        val calls = mutableListOf<String>()
        val transition = object : TransitionState {
            override fun isTransitioning() = true
            override fun onSkipRequested() { calls += "skip" }
            override fun cancelVisual() { calls += "visual" }
        }
        val player = sessionPlayer(transition = transition)
        player.seekToNext()
        player.pause()
        assertEquals(listOf("skip", "visual"), calls)
    }

    @Test
    fun afterASongThatFailedTheOneGoneToIsPrepared() {
        val ways = mapOf<String, (Player) -> Unit>(
            "next" to { it.seekToNext() },
            "next song" to { it.seekToNextMediaItem() },
            "previous" to { it.seekToPreviousMediaItem() },
            "a later row" to { it.seekTo(4, 0L) },
            "an earlier row" to { it.seekTo(0, 0L) },
            "a row on a system surface" to { it.seekToDefaultPosition(4) },
        )
        for ((name, go) in ways) {
            state = Player.STATE_IDLE
            meantToPlay = true
            log.clear()
            go(sessionPlayer())
            assertEquals("$name: $log", "deck.prepare()", log.last())

            meantToPlay = false
            log.clear()
            go(sessionPlayer())
            assertFalse("paused, $name: $log", "deck.prepare()" in log)

            state = Player.STATE_READY
            meantToPlay = true
            log.clear()
            go(sessionPlayer())
            assertFalse("playing, $name: $log", "deck.prepare()" in log)
        }
    }

    @Test
    fun rowsMovedByHandAreReportedBeforeTheyMove() {
        val player = sessionPlayer()
        player.moveMediaItem(4, 3)
        player.moveMediaItems(3, 5, 2)
        player.moveMediaItem(3, 3)
        assertEquals(listOf("m4", "m3", "m4"), moved)
    }
}
