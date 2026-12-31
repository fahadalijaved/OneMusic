package com.fahadali.onemusic.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.Crossfade
import com.fahadali.onemusic.engine.playback.SleepTimer
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.sound.DeckSound
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A crossfade between two players that keep time with the test's clock: when the next song is loaded, when the session moves to it and
 * with what queue, how the two volumes go, and everything that stops or prevents a fade.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CrossfadeTest {

    /** Enough of an ExoPlayer for a crossfade: a queue, a position that runs while it plays, and the events a change brings. */
    private inner class Deck(val name: String, private val now: () -> Long) {
        val items = mutableListOf<MediaItem>()
        var index = 0
        var playWhenReady = false
        var state = Player.STATE_IDLE
        var volume = 1f
        var repeat = Player.REPEAT_MODE_OFF
        var speed = PlaybackParameters(1f)
        var skipSilence = false
        var session = 0
        var error: ExoPlaybackException? = null
        var released = false
        private var from = 0L
        private var since = 0L
        val listeners = mutableListOf<Player.Listener>()

        /** What its preparing comes to: ready at once, or it goes on loading. */
        var loads = true

        val isPlaying get() = playWhenReady && state == Player.STATE_READY
        var position: Long
            get() = if (isPlaying) from + ((now() - since) * speed.speed).toLong() else from
            set(value) {
                from = value
                since = now()
            }

        /** Runs [change] with the position kept through it, then tells the crossfade as the service does. */
        fun change(vararg events: Int, change: () -> Unit) {
            val at = position
            change()
            position = at
            if (this === current && events.isNotEmpty()) fade.onDeckEvents(player, eventsOf(*events))
        }

        val player: ExoPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            @Suppress("UNCHECKED_CAST")
            when (method.name) {
                "getMediaItemCount" -> items.size
                "getMediaItemAt" -> items[args[0] as Int]
                "getCurrentMediaItemIndex" -> index
                "getCurrentMediaItem" -> items.getOrNull(index)
                "getNextMediaItemIndex" -> when {
                    repeat == Player.REPEAT_MODE_ONE -> index
                    index + 1 < items.size -> index + 1
                    repeat == Player.REPEAT_MODE_ALL -> 0
                    else -> C.INDEX_UNSET
                }
                "getDuration" -> if (state == Player.STATE_IDLE) C.TIME_UNSET else items.getOrNull(index)?.let { lengths[it.mediaId] } ?: C.TIME_UNSET
                "getCurrentPosition" -> position
                "isPlaying" -> isPlaying
                "getPlaybackState" -> state
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackSuppressionReason" -> Player.PLAYBACK_SUPPRESSION_REASON_NONE
                "getPlayerError" -> error
                "getPlaybackParameters" -> speed
                "setPlaybackParameters" -> change { speed = args[0] as PlaybackParameters }
                "getSkipSilenceEnabled" -> skipSilence
                "setSkipSilenceEnabled" -> skipSilence = args[0] as Boolean
                "getRepeatMode" -> repeat
                "setRepeatMode" -> repeat = args[0] as Int
                "getAudioSessionId" -> session
                "setAudioSessionId" -> session = args[0] as Int
                "getVolume" -> volume
                "setVolume" -> volume = args[0] as Float
                "setPlayWhenReady" -> change { playWhenReady = args[0] as Boolean }
                "play" -> change { playWhenReady = true }
                "setMediaItem" -> { items.clear(); items += args[0] as MediaItem; index = 0; position = 0 }
                "addMediaItems" -> add(args)
                "clearMediaItems" -> { items.clear(); index = 0; position = 0 }
                "prepare" -> { error = null; state = if (loads) Player.STATE_READY else Player.STATE_BUFFERING }
                "stop" -> change { state = Player.STATE_IDLE }
                "release" -> released = true
                "addListener" -> listeners += args[0] as Player.Listener
                "removeListener" -> listeners -= args[0] as Player.Listener
                "hashCode" -> System.identityHashCode(this)
                "equals" -> args[0] === self()
                else -> null
            }.let { if (method.returnType == Void.TYPE) null else it }
        } as ExoPlayer

        private fun self(): Any = player

        @Suppress("UNCHECKED_CAST")
        private fun add(args: Array<Any?>) {
            val at = if (args.size == 1) items.size else args[0] as Int
            val more = args.last() as List<MediaItem>
            items.addAll(at, more)
            if (args.size > 1 && at <= index) index += more.size
        }
    }

    private val lengths = mapOf("a" to 60_000L, "b" to 50_000L, "c" to 40_000L, "d" to 3_000L)
    private val settings = SettingsStore(
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("crossfade-test", Context.MODE_PRIVATE),
    )
    private lateinit var started: Deck
    private lateinit var current: Deck
    private lateinit var fade: Crossfade
    private val built = mutableListOf<Deck>()
    private val handovers = mutableListOf<Pair<String, String>>()
    private var pictureOn: String? = null

    /** The new song is paused as soon as the session hears of it. */
    private var stopOnArrival = false

    private fun eventsOf(vararg events: Int) = Player.Events(FlagSet.Builder().addAll(*events).build())

    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    /** "a" playing from the start of [ids], with [seconds] of crossfade. */
    private fun TestScope.playing(vararg ids: String, seconds: Int = 5, timer: SleepTimer? = null, sound: DeckSound? = null): Deck {
        val now = { testScheduler.currentTime }
        settings[Keys.CROSSFADE_SECONDS] = seconds
        val first = Deck("first", now).apply { session = 7 }
        first.items += ids.map(::item)
        first.state = Player.STATE_READY
        first.playWhenReady = true
        first.position = 0
        started = first
        current = first
        fade = Crossfade(
            scope = backgroundScope,
            settings = settings,
            sleepTimer = timer,
            deck = { current.player },
            buildSpare = { Deck("second", now).also { built += it }.player },
            blends = { it.mediaId != pictureOn },
            handOver = { out, into ->
                handovers += out.name() to into.name()
                current = deckOf(into)
                if (stopOnArrival) current.playWhenReady = false
            },
            clock = now,
            sound = sound,
        )
        fade.start()
        runCurrent()
        return first
    }

    private fun deckOf(player: ExoPlayer) = (built + started).first { it.player === player }
    private fun ExoPlayer.name() = deckOf(this).name
    private val second get() = built.single()
    private fun Deck.queue() = items.joinToString("") { it.mediaId }

    @Test
    fun theNextSongIsLoadedAheadAndTakesTheSessionWhenTheFadeStarts() = runTest {
        val first = playing("a", "b", "c")
        advanceTimeBy(44_900)
        assertTrue("nothing is loaded long before the end", built.isEmpty())

        advanceTimeBy(200)
        assertEquals("b", second.queue())
        assertFalse(second.playWhenReady)
        assertEquals("the sound effects hold through the change", 7, second.session)
        assertTrue(handovers.isEmpty())

        advanceTimeBy(9_850)
        assertTrue("a plays alone until five seconds before its end", handovers.isEmpty())
        advanceTimeBy(100)
        assertEquals(listOf("first" to "second"), handovers)
        assertTrue(second.isPlaying)
        assertEquals("the whole queue goes along", "abc", second.queue())
        assertEquals(1, second.index)
        assertTrue("a goes on under it", first.isPlaying)
        assertEquals("the leaving player keeps its queue: cutting it would break its sound", "abc", first.queue())
    }

    @Test
    fun oneSongGoesDownAsTheOtherComesUp() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(55_050)
        assertTrue(first.volume > 0.95f)
        assertTrue(second.volume < 0.1f)
        advanceTimeBy(2_500)
        assertEquals(0.6f, first.volume, 0.05f)
        assertEquals(0.6f, second.volume, 0.05f)
        advanceTimeBy(2_600)
        assertEquals(1f, second.volume)
        assertTrue("the first player is emptied for the next change", first.items.isEmpty())
        assertEquals(1f, first.volume)
        assertEquals(Player.STATE_IDLE, first.state)
        assertTrue(first.listeners.isEmpty())
    }

    @Test
    fun theFirstPlayerBringsTheSongAfter() = runTest {
        val first = playing("a", "b", "c")
        advanceTimeBy(55_000 + 45_500)
        assertEquals(listOf("first" to "second", "second" to "first"), handovers)
        assertEquals("no third player", 1, built.size)
        assertEquals("abc", first.queue())
        assertEquals(2, first.index)
        assertTrue(first.isPlaying)
    }

    @Test
    fun switchedOffThereIsNoFade() = runTest {
        playing("a", "b", seconds = 0)
        advanceTimeBy(59_000)
        assertTrue(built.isEmpty())
    }

    @Test
    fun autoMixCanRunWithManualCrossfadeOffAndWithoutMeasurements() = runTest {
        playing("a", "b", seconds = 0)
        settings[Keys.AUTO_MIX] = true
        advanceTimeBy(56_950)
        assertTrue(handovers.isEmpty())
        advanceTimeBy(100)
        assertEquals(listOf("first" to "second"), handovers)
        assertEquals(0, settings[Keys.CROSSFADE_SECONDS])
    }

    @Test
    fun autoMixRespondsToThePlayingDeckGoingQuiet() = runTest {
        val sound = DeckSound(settings, RuntimeState(), null)
        settings[Keys.AUTO_MIX] = true
        val first = playing("a", "b", seconds = 0, sound = sound)
        val processor = sound.processor()
        sound.follow(first.player, processor)
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
        advanceTimeBy(54_900)
        processor.queueInput(ByteBuffer.allocateDirect(48_000 * 4))
        assertTrue(handovers.isEmpty())
        advanceTimeBy(300)
        assertEquals("the quiet ending allows a five-second overlap", listOf("first" to "second"), handovers)
        advanceTimeBy(1_200)
        assertEquals("the incoming song reaches full volume before the silence ends", 1f, second.volume)
    }

    @Test
    fun switchingAutoMixOffRestoresTheManualFade() = runTest {
        settings[Keys.AUTO_MIX] = true
        playing("a", "b", seconds = 5)
        advanceTimeBy(52_000)
        settings[Keys.AUTO_MIX] = false
        advanceTimeBy(3_050)
        assertEquals(listOf("first" to "second"), handovers)
        assertEquals(5, settings[Keys.CROSSFADE_SECONDS])
    }

    @Test
    fun autoMixLeavesAdjacentAlbumTracksAlone() = runTest {
        settings[Keys.AUTO_MIX] = true
        val first = playing("a", "b")
        first.change(Player.EVENT_TIMELINE_CHANGED) {
            first.items.replaceAll { Song(it.mediaId, "Title", "Artist", null, albumId = "record").toMediaItem() }
        }
        advanceTimeBy(59_000)
        assertTrue(built.isEmpty())
    }

    @Test
    fun autoMixStopsWhenTheSpareRevealsAShortClip() = runTest {
        settings[Keys.AUTO_MIX] = true
        playing("a", "d")
        advanceTimeBy(59_000)
        assertTrue(second.items.isEmpty())
        assertTrue(handovers.isEmpty())
    }

    @Test
    fun repeatOneHasNoFade() = runTest {
        playing("a", "b").repeat = Player.REPEAT_MODE_ONE
        advanceTimeBy(59_000)
        assertTrue(built.isEmpty())
    }

    @Test
    fun theLastSongHasNoFade() = runTest {
        playing("a")
        advanceTimeBy(59_000)
        assertTrue(built.isEmpty())
    }

    @Test
    fun repeatAllBlendsTheEndIntoTheStart() = runTest {
        val first = playing("b", "a")
        first.repeat = Player.REPEAT_MODE_ALL
        first.index = 1
        first.position = 50_000
        first.change(Player.EVENT_POSITION_DISCONTINUITY) {}
        advanceTimeBy(5_100)
        assertEquals(listOf("first" to "second"), handovers)
        assertEquals("ba", second.queue())
        assertEquals(0, second.index)
        assertEquals(Player.REPEAT_MODE_ALL, second.repeat)
    }

    @Test
    fun aSeekPastTheStartOfTheFadeStillBlendsWhatIsLeft() = runTest {
        val first = playing("a", "b")
        first.change(Player.EVENT_POSITION_DISCONTINUITY) {}
        first.position = 57_000
        first.change(Player.EVENT_POSITION_DISCONTINUITY) {}
        runCurrent()
        advanceTimeBy(100)
        assertEquals(listOf("first" to "second"), handovers)
        advanceTimeBy(3_000)
        assertEquals(1f, second.volume)
        assertTrue(first.items.isEmpty())
    }

    @Test
    fun aNextSongThatIsNotLoadedInTimeSimplyFollows() = runTest {
        val first = playing("a", "b")
        first.position = 44_000
        first.change(Player.EVENT_POSITION_DISCONTINUITY) {}
        advanceTimeBy(1_100)
        second.state = Player.STATE_BUFFERING
        advanceTimeBy(14_500)
        assertTrue(handovers.isEmpty())
        assertTrue("the second player is let go", second.items.isEmpty())
        assertEquals(1f, first.volume)
    }

    @Test
    fun aNextSongThatIsReadyLateGetsAShorterFade() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(45_100)
        second.state = Player.STATE_BUFFERING
        advanceTimeBy(12_000)
        assertTrue(handovers.isEmpty())
        second.state = Player.STATE_READY
        advanceTimeBy(200)
        assertEquals(1, handovers.size)
        advanceTimeBy(2_800)
        assertEquals(1f, second.volume)
        assertTrue(first.items.isEmpty())
    }

    @Test
    fun aNextSongThatCannotBePlayedIsNotAskedForAgain() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(45_100)
        second.state = Player.STATE_IDLE
        second.error = ExoPlaybackException.createForSource(IOException("no"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        advanceTimeBy(3_000)
        assertTrue(second.items.isEmpty())
        first.change(Player.EVENT_TIMELINE_CHANGED) {}
        advanceTimeBy(5_000)
        assertTrue("it isn't loaded again", second.items.isEmpty())
        assertTrue(handovers.isEmpty())
    }

    @Test
    fun anotherNextSongTakesTheLoadedOnesPlace() = runTest {
        val first = playing("a", "b", "c")
        advanceTimeBy(46_000)
        assertEquals("b", second.queue())
        first.change(Player.EVENT_TIMELINE_CHANGED) { first.items.removeAt(1) }
        runCurrent()
        assertEquals("c", second.queue())
        advanceTimeBy(9_200)
        assertEquals("ac", second.queue())
        assertEquals(1, second.index)
    }

    @Test
    fun aPauseSilencesTheLeavingSongAtOnce() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(56_000)
        second.change(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED) { second.playWhenReady = false }
        assertTrue(first.items.isEmpty())
        assertFalse(first.playWhenReady)
        assertEquals("the song plays at full on its return", 1f, second.volume)
    }

    @Test
    fun aPauseBeforeTheFadeOnlyDelaysIt() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(50_000)
        first.change(Player.EVENT_IS_PLAYING_CHANGED) { first.playWhenReady = false }
        advanceTimeBy(600_000)
        assertTrue(handovers.isEmpty())
        first.change(Player.EVENT_IS_PLAYING_CHANGED) { first.playWhenReady = true }
        advanceTimeBy(4_900)
        assertTrue(handovers.isEmpty())
        advanceTimeBy(200)
        assertEquals(1, handovers.size)
    }

    @Test
    fun skippingCutsTheLeavingSongInAMoment() = runTest {
        val first = playing("a", "b", "c")
        advanceTimeBy(56_000)
        fade.onSkipRequested()
        advanceTimeBy(60)
        assertTrue("no click", first.volume in 0.01f..0.8f)
        advanceTimeBy(100)
        assertTrue(first.items.isEmpty())
        assertEquals(1f, second.volume)
    }

    @Test
    fun anEditOfTheQueueLeavesTheFadeAlone() = runTest {
        val first = playing("a", "b", "c")
        advanceTimeBy(56_000)
        fade.cancelVisual()
        second.change(Player.EVENT_TIMELINE_CHANGED) { second.items += item("d") }
        advanceTimeBy(1_000)
        assertTrue(first.isPlaying)
        assertFalse(fade.isTransitioning())
        advanceTimeBy(3_200)
        assertEquals(1f, second.volume)
    }

    @Test
    fun theLeavingSongIsSilentIfItsPlayerRunsOnIntoTheNext() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(56_000)
        first.index = 1
        first.position = 0
        first.listeners.toList().forEach { it.onMediaItemTransition(first.items[1], Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
        assertEquals(0f, first.volume)
        advanceTimeBy(60)
        assertEquals("and stays so", 0f, first.volume)
        advanceTimeBy(4_200)
        assertTrue(first.items.isEmpty())
    }

    @Test
    fun stopAfterThisSongLetsItPlayOut() = runTest {
        val timer = SleepTimer { testScheduler.currentTime }
        playing("a", "b", timer = timer)
        advanceTimeBy(50_000)
        assertEquals("b", second.queue())
        timer.startAfterTrack()
        advanceTimeBy(9_000)
        assertTrue(handovers.isEmpty())
        assertTrue(second.items.isEmpty())
    }

    @Test
    fun aSleepTimerAboutToStopHasTheVolumeToItself() = runTest {
        val timer = SleepTimer { testScheduler.currentTime }
        timer.start(1)
        playing("a", "b", timer = timer)
        advanceTimeBy(59_000)
        assertTrue(handovers.isEmpty())
        assertTrue(built.isEmpty())
    }

    @Test
    fun aMusicVideosPictureStaysOnItsPlayer() = runTest {
        pictureOn = "b"
        playing("a", "b")
        advanceTimeBy(59_000)
        assertTrue(built.isEmpty())
    }

    @Test
    fun theListenersSpeedGoesAlongAndCountsAsListeningTime() = runTest {
        val first = playing("a", "b")
        first.change(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED) { first.speed = PlaybackParameters(2f) }
        runCurrent()
        // A minute of song in half a minute: the fade starts five seconds before that.
        advanceTimeBy(24_900)
        assertTrue(handovers.isEmpty())
        advanceTimeBy(200)
        assertEquals(1, handovers.size)
        assertEquals(2f, second.speed.speed)
    }

    @Test
    fun aShortNextSongIsNotSwallowed() = runTest {
        val first = playing("a", "d")
        advanceTimeBy(58_800)
        assertTrue("three seconds of song get one of fade", handovers.isEmpty())
        advanceTimeBy(300)
        assertEquals(1, handovers.size)
        assertTrue(first.isPlaying)
    }

    @Test
    fun aSongStoppedAsItArrivesStopsTheLeavingOneToo() = runTest {
        stopOnArrival = true
        val first = playing("a", "b")
        advanceTimeBy(56_000)
        assertEquals(1, handovers.size)
        assertFalse(first.playWhenReady)
        assertTrue(first.items.isEmpty())
        assertEquals("ready for when it is played", 1f, second.volume)
    }

    @Test
    fun theSecondPlayerIsReleasedWithTheService() = runTest {
        val first = playing("a", "b")
        advanceTimeBy(56_000)
        fade.release()
        assertTrue(first.released)
        assertFalse("the session's own player is the service's to release", second.released)
    }
}
