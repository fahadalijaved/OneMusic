package com.fahadali.onemusic.lyrics

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsCache
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.source.LyricsSourceClient
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.Proxy
import java.time.Duration

/** The words outside the app go along with the music: on with it, off with a pause, a song without timed lyrics or the switch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveLyricsTest {

    @get:Rule val folder = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 8)
    private val listeners = ArrayList<Player.Listener>()
    private var playing = true
    private var buffering = false
    private var position = 0L
    private var item = song("dQw4w9WgXcQ")
    private var answer: List<LyricLine>? = listOf(LyricLine(1_000, "One"), LyricLine(4_000, "Two"), LyricLine(20_000, "Three"))

    private val deck = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
        when (method.name) {
            "isPlaying" -> playing && !buffering
            "getPlayWhenReady" -> playing
            "getCurrentPosition" -> position
            "getDuration" -> C.TIME_UNSET
            "getCurrentMediaItem" -> item
            "getPlaybackParameters" -> PlaybackParameters.DEFAULT
            "addListener" -> { listeners += args!![0] as Player.Listener; null }
            "removeListener" -> { listeners -= args!![0] as Player.Listener; null }
            else -> error("not expected: ${method.name}")
        }
    } as ExoPlayer

    private val host = object : ServiceHost {
        override val context: Context get() = app
        override val settings: SettingsStore get() = app.graph.settings
        override val runtime: RuntimeState get() = app.graph.runtime
        override val scope: CoroutineScope get() = this@LiveLyricsTest.scope
        override val player: ExoPlayer get() = deck
        override val sessionPlayer: Player get() = deck
        override val events: SharedFlow<PlaybackEvent> get() = this@LiveLyricsTest.events
    }

    private inner class Record : LiveLyrics.Sink {
        val said = ArrayList<String?>()
        var clears = 0
        var there = true
        override fun ready() = true
        override suspend fun show(song: Song, step: LiveLyricsSteps.Step): Boolean {
            if (there) said += step.piece
            return there
        }

        override fun clear() {
            clears++
        }
    }

    private val sink = Record()
    private val places = ArrayList<LiveLyrics.Place>()
    private val live by lazy {
        val repository = LyricsRepository(
            sources = LyricsSource.offered.map { s ->
                object : LyricsSourceClient {
                    override val source = s
                    override suspend fun find(track: LyricsTrack): List<LyricLine>? = answer
                }
            },
            embedded = EmbeddedLyrics { null },
            cache = LyricsCache(folder.newFolder("cache")),
            choices = app.graph.lyricsChoices,
            settings = app.graph.settings,
            io = Dispatchers.Main,
            offline = { false },
        )
        LiveLyrics(repository, app.graph.lyricsChoices, { LiveLyrics.Place.CONTROLS }, { place, _ -> places += place; sink }, io = Dispatchers.Main) { null }
    }

    private fun song(id: String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle("Made up $id").setArtist("Nobody").build()).build()

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** The music goes on for [ms]. */
    private fun play(ms: Long) = repeat((ms / 50).toInt()) {
        position += 50
        pass(50)
    }

    private fun start() {
        live.onAttach(host)
        pass(50)
        events.tryEmit(PlaybackEvent.TrackChanged(item, previousEnded = false))
        found()
    }

    /** The song's length never comes: the lyrics are looked up without it. They are read and written on threads of their own. */
    private fun found() {
        val said = sink.said.size
        val clears = sink.clears
        pass(6_000)
        repeat(500) {
            // While they are looked for the last ones are taken away too: that alone is no answer.
            if (sink.said.size > said || answer == null && sink.clears > clears) return
            Thread.sleep(10)
            pass(1)
        }
    }

    @After
    fun tearDown() {
        live.onDetach()
        scope.cancel()
    }

    @Test
    fun theWordsComeAsTheyAreSung() {
        start()
        assertEquals(listOf<String?>(null), sink.said)
        play(1_200)
        assertEquals(listOf(null, "One"), sink.said)
        play(3_000)
        assertEquals(listOf(null, "One", "Two"), sink.said)
    }

    @Test
    fun aJumpInTheSongShowsItsWordsAtOnce() {
        start()
        position = 21_000
        val at = Player.PositionInfo(null, 0, null, null, 0, 0, 0, C.INDEX_UNSET, C.INDEX_UNSET)
        listeners.toList().forEach { it.onPositionDiscontinuity(at, at, Player.DISCONTINUITY_REASON_SEEK) }
        pass(400)
        assertEquals("Three", sink.said.last())
    }

    private fun jump(to: MediaItem, reason: Int) {
        val at = Player.PositionInfo(null, 0, to, null, 0, 0, 0, C.INDEX_UNSET, C.INDEX_UNSET)
        listeners.toList().forEach { it.onPositionDiscontinuity(at, at, reason) }
    }

    @Test
    fun aJumpThatLoadsForAMomentLeavesThemThere() {
        start()
        play(1_200)
        val before = sink.clears
        position = 21_000
        buffering = true
        jump(item, Player.DISCONTINUITY_REASON_SEEK)
        pass(800)
        assertEquals(before, sink.clears)
        buffering = false
        events.tryEmit(PlaybackEvent.PlayingChanged(true))
        pass(400)
        assertEquals(before, sink.clears)
        assertEquals("Three", sink.said.last())
    }

    @Test
    fun theNextSongDoesNotBeginWithTheLastOnesWords() {
        start()
        play(1_200)
        val before = sink.said.size
        position = 0
        jump(song("bbbbbbbbbbb"), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        play(4_500)
        assertEquals(before, sink.said.size)
    }

    @Test
    fun aPauseTakesThemAwayAndPlayBringsThemBack() {
        start()
        play(1_200)
        val before = sink.clears
        playing = false
        events.tryEmit(PlaybackEvent.PlayingChanged(false))
        pass(1_000)
        assertEquals("not for a moment's silence", before, sink.clears)
        pass(1_000)
        assertEquals(before + 1, sink.clears)
        playing = true
        events.tryEmit(PlaybackEvent.PlayingChanged(true))
        pass(100)
        assertEquals("One", sink.said.last())
    }

    @Test
    fun swipedAwayTheyStayAwayForThatSong() {
        start()
        sink.there = false
        play(1_200)
        sink.there = true
        play(4_000)
        assertEquals(listOf<String?>(null), sink.said)
        item = song("aaaaaaaaaaa")
        position = 1_500
        events.tryEmit(PlaybackEvent.TrackChanged(item, previousEnded = false))
        found()
        assertEquals("One", sink.said.last())
    }

    @Test
    fun aSongWithoutTimedWordsShowsNothing() {
        answer = null
        start()
        play(2_000)
        assertTrue(sink.said.isEmpty())
        assertTrue(sink.clears > 0)
    }

    @Test
    fun theSwitchTurnsThemOffAtOnce() {
        start()
        play(1_200)
        val before = sink.clears
        app.graph.settings[Keys.LYRICS_LIVE] = LiveLyrics.Place.OFF
        pass(100)
        assertEquals(before + 1, sink.clears)
        play(4_000)
        assertEquals("One", sink.said.last())
    }

    @Test
    fun whereTheyStandIsTheSettingsWord() {
        assertEquals(LiveLyrics.Place.CARD, LiveLyrics.Place.unchosen(oneUi = true, cardAllowed = true))
        assertEquals("the Now Bar needs nobody's leave", LiveLyrics.Place.CONTROLS, LiveLyrics.Place.unchosen(oneUi = true, cardAllowed = false))
        assertEquals(null, LiveLyrics.Place.unchosen(oneUi = false, cardAllowed = true))
        assertEquals(LiveLyrics.Place.CARD, LiveLyrics.Place.of("", LiveLyrics.Place.CARD))
        assertEquals("off stays off", null, LiveLyrics.Place.of("off", LiveLyrics.Place.CARD))
        assertEquals("a choice stays one", LiveLyrics.Place.CONTROLS, LiveLyrics.Place.of("controls", LiveLyrics.Place.CARD))
        start()
        app.graph.settings[Keys.LYRICS_LIVE] = "card"
        pass(1_000)
        assertEquals(listOf(LiveLyrics.Place.CONTROLS, LiveLyrics.Place.CARD), places)
    }

    @Test
    fun theCardHasTheLineAndTheNextOnesAndNoCover() {
        val steps = LiveLyricsSteps.of(listOf(LyricLine(0, "Hello there my old friend"), LyricLine(4_000, "Again")))
        val open = android.app.PendingIntent.getActivity(app, 0, android.content.Intent(), android.app.PendingIntent.FLAG_IMMUTABLE)
        val card = LiveLyricsNotification.build(app, item.toSong(), steps.first(), null, open)
        assertEquals("Hello there my old friend", card.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString())
        assertEquals("Again", card.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
        fun rows(n: Int) = LiveLyricsNotification.build(app, item.toSong(), steps[n], null, open).extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString().lines().size
        assertEquals("the card keeps its size to the end of the song", List(steps.size) { LiveLyricsSteps.UNDER }, steps.indices.map(::rows))
        assertEquals("the status bar has room for a few words", steps.first().piece, card.shortCriticalText)
        assertEquals("One UI's round row would cut into it", null, card.getLargeIcon())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [36], qualifiers = "w384dp-h896dp-450dpi")
    fun aRowOnTheCardIsMeasuredInThePhonesLetters() {
        val ruler = LiveLyricsNotification.ruler(app)
        assertTrue(ruler.measure("iiiiiiiiii") < ruler.measure("WWWWWWWWWW"))
        assertTrue("wide letters leave room for fewer", ruler.measure("W".repeat(28)) > 1f)
        assertTrue(ruler.measure("Hello there my old friend") < 1f)
    }
}
