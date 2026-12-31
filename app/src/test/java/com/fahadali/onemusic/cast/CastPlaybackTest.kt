package com.fahadali.onemusic.cast

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.cast.CastClock
import com.fahadali.onemusic.engine.cast.CastNotice
import com.fahadali.onemusic.engine.cast.CastServer
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.cast.CastSink
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.cast.CastSync
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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

/** From a real player on the phone to a TV on this computer ([FakeTv]) and back, over a real line, with real files. Only the time is the test's. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CastPlaybackTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock(1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tv = FakeTv(clock::elapsedRealtime)
    private val session = CastSession { flowOf(listOf(tv.device)) }
    private val castClock = CastClock { clock.elapsedRealtime() * 1000 }
    private val speaker = Speaker(clock)
    private val notices = mutableListOf<CastNotice>()
    private val transitions = mutableListOf<Int>()
    private var stopsAfterSong = false
    private lateinit var player: ExoPlayer
    private lateinit var sync: CastSync
    private lateinit var dir: File

    private fun item(name: String, ms: Long): MediaItem {
        val uri = Uri.fromFile(wav(dir, name, ms))
        return MediaItem.Builder().setMediaId(uri.toString()).setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(name).setArtist("Somebody").build()).build()
    }

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "songs").apply { mkdirs() }
        player = TestExoPlayerBuilder(context).setClock(clock)
            .setRenderers(PlainRenderer(Handler(Looper.getMainLooper()), CastSink(speaker.sink, castClock)))
            .setMediaSourceFactory(DefaultMediaSourceFactory(context))
            .setLoadControl(DefaultLoadControl())
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { transitions += reason }
        })
        sync = CastSync(
            scope, session, { player }, castClock,
            CastServer(DefaultDataSource.Factory(context)) { null },
            { CastSync.Inside(null, 0) }, clock::elapsedRealtime,
            object : CastSync.Hooks {
                override val mayLeave = true
                override fun onAway() = Unit
                override fun onBack() = Unit
                override fun onVolume(cameOrWent: Boolean) = Unit
                override fun onShownChanged() = Unit
            },
            { stopsAfterSong },
        )
        player.addListener(sync)
        sync.attach()
        scope.launch { session.notices.collect { notices += it } }
    }

    @After
    fun tearDown() {
        sync.detach()
        run(100)
        scope.cancel()
        player.release()
        tv.close()
        dir.deleteRecursively()
    }

    /** Lets [ms] go by in small steps; between them everybody has a moment to talk. */
    private fun run(ms: Long) {
        val main = shadowOf(Looper.getMainLooper())
        repeat((ms / STEP).toInt()) {
            clock.advanceTime(STEP)
            tv.tick()
            main.idleFor(Duration.ofMillis(STEP))
            repeat(2) {
                val caughtUp = CountDownLatch(1)
                Handler(player.playbackLooper).post(caughtUp::countDown)
                caughtUp.await(10, TimeUnit.SECONDS)
                main.idle()
            }
            Thread.sleep(2)
        }
    }

    private fun until(what: String, withinMs: Long = 8_000, done: () -> Boolean) {
        repeat((withinMs / STEP).toInt()) {
            if (done()) return
            run(STEP)
        }
        error("not within $withinMs ms: $what; TV ${tv.state} ${tv.title} at ${tv.positionMs()}, asked ${tv.asked}; phone ${player.currentMediaItem?.mediaMetadata?.title} at ${player.currentPosition}, state ${player.playbackState}, plays ${player.playWhenReady}, ${session.state.value}, $notices")
    }

    private val playing: String get() = player.currentMediaItem?.mediaMetadata?.title.toString()

    /**
     * Side by side, as near as this can tell: time here goes in steps while the TV's word is on its way, more of them on a busy computer
     * (300 ms seen). The app itself takes a second and a half for a jump.
     */
    private fun together() = abs(player.currentPosition - tv.positionMs()) < 600

    /** Songs [songs] on the TV, the first [atMs] in. */
    private fun away(vararg songs: MediaItem, atMs: Long = 2_000) {
        player.setMediaItems(songs.toList())
        player.prepare()
        player.play()
        until("the phone plays") { player.currentPosition >= atMs }
        session.playOn(tv.device)
        until("the TV plays") { tv.state == "PLAYING" && together() && session.state.value == CastState.There(tv.device, waiting = false) }
    }

    @Test
    fun `goes to the TV where it is, silently here, and comes back where the TV was`() {
        away(item("One", 60_000), atMs = 3_000)
        assertEquals("One", tv.title)
        assertTrue("${tv.positionMs()}", tv.positionMs() in 2_900..5_000)
        val before = speaker.soundedMs
        run(5_000)
        assertEquals("nothing comes out of the phone", before, speaker.soundedMs)
        assertTrue("still playing here", player.isPlaying)
        assertTrue("side by side: ${player.currentPosition} and ${tv.positionMs()}", together())

        val there = tv.positionMs()
        session.playHere()
        until("back on the phone") { session.state.value == CastState.Phone && speaker.soundedMs > before + 500 }
        assertTrue("goes on from the same place", player.currentPosition in there - 200..there + 2_500)
        until("the TV is left") { !tv.running }
        assertTrue(notices.isEmpty())
    }

    @Test
    fun `pause, play and seek reach the TV`() {
        away(item("One", 60_000))
        player.pause()
        until("the TV pauses") { tv.state == "PAUSED" }
        run(1_000)
        assertFalse(player.playWhenReady)
        player.play()
        until("the TV plays on") { tv.state == "PLAYING" }
        player.seekTo(40_000)
        until("the TV is there") { tv.positionMs() in 40_000..42_000 && together() }
        player.seekTo(10_000)
        until("and back") { tv.positionMs() in 10_000..12_000 && together() }
        run(3_000)
        assertTrue(together())
        assertEquals("one order each", listOf("LAUNCH", "LOAD", "PAUSE", "PLAY", "SEEK", "SEEK"), tv.asked)
    }

    @Test
    fun `paused it goes there and comes back paused`() {
        player.setMediaItem(item("One", 60_000))
        player.prepare()
        player.seekTo(20_000)
        until("ready") { player.playbackState == Player.STATE_READY }
        session.playOn(tv.device)
        until("there, not playing") { tv.state == "PAUSED" && tv.positionMs() == player.currentPosition }
        run(1_000)
        assertEquals("PAUSED", tv.state)
        session.playHere()
        until("back") { session.state.value == CastState.Phone && !tv.running }
        run(500)
        assertFalse(player.playWhenReady)
        assertEquals(0, speaker.soundedMs)
        player.play()
        until("aloud again") { speaker.soundedMs > 500 }
        assertTrue(player.currentPosition in 20_000..22_000)
    }

    @Test
    fun `what is done on the TV is done here`() {
        away(item("One", 60_000))
        tv.pause()
        until("paused here too") { !player.playWhenReady }
        tv.play()
        until("playing here too") { player.playWhenReady }
        tv.seek(30_000)
        until("here too") { player.currentPosition in 30_000..32_000 && together() }
        run(1_000)
        assertEquals("nothing is said back", listOf("LAUNCH", "LOAD"), tv.asked)
    }

    @Test
    fun `the TV goes on to the next song by itself, and the phone with it`() {
        away(item("One", 8_000), item("Two", 60_000))
        until("the next one is there ahead of time") { tv.nextTitle == "Two" }
        assertEquals("One", tv.title)
        transitions.clear()
        until("the next song") { tv.title == "Two" && playing == "Two" && together() }
        assertEquals("as a song that has ended", listOf(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO), transitions)
        run(2_000)
        assertTrue(together())
        assertEquals("never loaded a second time", 1, tv.asked.count { it == "LOAD" })
    }

    @Test
    fun `one that says when a song is done goes on by itself as well`() {
        tv.saysWhenDone = true
        away(item("One", 8_000), item("Two", 60_000))
        until("the next song") { tv.title == "Two" && playing == "Two" && together() }
        run(6_000)
        assertTrue(together() && player.isPlaying)
        assertEquals("never loaded a second time", 1, tv.asked.count { it == "LOAD" })
        player.pause()
        until("and it listens") { tv.state == "PAUSED" }
    }

    @Test
    fun `one that calls itself idle while it fetches the next song is left to it`() {
        tv.fetchesNext = true
        away(item("One", 8_000), item("Two", 60_000))
        until("the next song") { tv.title == "Two" && playing == "Two" && together() }
        run(6_000)
        assertTrue(together() && player.isPlaying)
        assertEquals("never loaded a second time", 1, tv.asked.count { it == "LOAD" })
    }

    @Test
    fun `one that does not go on is told to`() {
        tv.forgetsNext = true
        away(item("One", 8_000), item("Two", 60_000))
        until("the next song", withinMs = 20_000) { tv.title == "Two" && playing == "Two" && tv.state == "PLAYING" && together() }
        assertEquals(2, tv.asked.count { it == "LOAD" })
    }

    @Test
    fun `another song next, and next and previous`() {
        away(item("One", 20_000), item("Two", 20_000), item("Three", 20_000))
        until("the next one is there") { tv.nextTitle == "Two" }
        player.moveMediaItem(1, 2)
        until("the other one instead") { tv.nextTitle == "Three" }
        player.seekToNextMediaItem()
        until("skipped to") { tv.title == "Three" && playing == "Three" && tv.state == "PLAYING" && together() }
        player.seekToPreviousMediaItem()
        until("back again") { tv.title == "One" && playing == "One" && together() }
    }

    @Test
    fun `the last song ends here as well`() {
        away(item("One", 6_000))
        until("ended") { player.playbackState == Player.STATE_ENDED }
        run(2_000)
        assertEquals("not started again", 1, tv.asked.count { it == "LOAD" })
        player.seekTo(0)
        until("once more, when asked to") { tv.state == "PLAYING" && tv.positionMs() < 2_000 && together() }
    }

    @Test
    fun `one song over and over`() {
        away(item("One", 6_000), item("Two", 6_000))
        player.repeatMode = Player.REPEAT_MODE_ONE
        transitions.clear()
        until("a second time") { transitions.isNotEmpty() }
        assertEquals(listOf(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT), transitions)
        until("on the TV too") { tv.title == "One" && tv.state == "PLAYING" && tv.positionMs() < 3_000 && together() }
    }

    @Test
    fun `nothing follows a song the music stops with`() {
        stopsAfterSong = true
        away(item("One", 8_000), item("Two", 8_000))
        run(4_000)
        assertNull(tv.nextTitle)
    }

    @Test
    fun `the line breaks and is found again while the TV plays on`() {
        away(item("One", 60_000))
        tv.gone = true
        until("noticed") { session.state.value == CastState.There(tv.device, waiting = true) }
        run(4_000)
        tv.gone = false
        until("found again") { session.state.value == CastState.There(tv.device, waiting = false) }
        run(1_000)
        assertTrue(together() && tv.state == "PLAYING" && player.isPlaying)
        assertEquals("the TV was left alone", listOf("LAUNCH", "LOAD"), tv.asked)
        player.pause()
        until("and it listens") { tv.state == "PAUSED" }
    }

    @Test
    fun `a TV that stays away gives the music back, paused`() {
        away(item("One", 60_000))
        val before = speaker.soundedMs
        tv.gone = true
        until("given up", withinMs = 40_000) { session.state.value == CastState.Phone }
        assertFalse(player.playWhenReady)
        run(500)
        assertEquals("the phone does not start playing aloud", before, speaker.soundedMs)
        assertEquals(listOf<CastNotice>(CastNotice.Lost(tv.device)), notices)
    }

    @Test
    fun `the player closed on the TV brings the music back, paused`() {
        away(item("One", 60_000))
        tv.quit()
        until("back") { session.state.value == CastState.Phone }
        assertFalse(player.playWhenReady)
        assertEquals(listOf<CastNotice>(CastNotice.Taken(tv.device)), notices)
        session.playOn(tv.device)
        until("there again") { tv.running && session.away }
    }

    @Test
    fun `a TV that does not answer changes nothing`() {
        tv.gone = true
        player.setMediaItem(item("One", 60_000))
        player.prepare()
        player.play()
        until("the phone plays") { player.currentPosition > 500 }
        session.playOn(tv.device)
        until("told") { notices.isNotEmpty() }
        assertEquals(listOf<CastNotice>(CastNotice.NotReached(tv.device)), notices)
        assertTrue(session.state.value == CastState.Phone && player.isPlaying && speaker.playing)
    }

    @Test
    fun `songs the TV cannot play are passed over, but not for ever`() {
        val odd = File(dir, "odd.wav").apply { writeBytes(ByteArray(5_000) { 7 }) }
        val alien = MediaItem.Builder().setMediaId(Uri.fromFile(odd).toString()).setUri(Uri.fromFile(odd)).setMediaMetadata(MediaMetadata.Builder().setTitle("Odd").build()).build()
        away(item("One", 60_000))
        player.addMediaItem(alien)
        player.addMediaItem(item("Two", 60_000))
        player.seekTo(1, 0)
        until("the one after it") { tv.title == "Two" && tv.state == "PLAYING" }
        assertEquals(CastNotice.CannotPlay("Odd", tv.device), notices.first())

        tv.refusesSongs = true
        player.addMediaItems((1..6).map { item("Refused $it", 5_000) })
        player.seekToNextMediaItem()
        until("back on the phone", withinMs = 20_000) { session.state.value == CastState.Phone }
        until("and why") { notices.last() == CastNotice.PlaysNone(tv.device) }
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `the volume goes both ways`() {
        away(item("One", 60_000))
        until("known") { session.volume.value?.let { abs(it - 0.4f) < 0.01 } == true }
        session.stepVolume(+1)
        until("louder there") { abs(tv.volume - 0.45) < 0.01 }
        tv.turnTo(0.2)
        until("known here") { session.volume.value?.let { abs(it - 0.2f) < 0.01 } == true }
        session.playHere()
        until("the phone's own again") { session.volume.value == null }
    }

    private companion object {
        const val STEP = 50L
    }
}
