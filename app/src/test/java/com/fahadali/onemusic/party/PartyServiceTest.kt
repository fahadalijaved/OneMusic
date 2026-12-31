package com.fahadali.onemusic.party

import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.cast.FakeTv
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.party.PartyNotice
import com.fahadali.onemusic.engine.party.PartySession
import com.fahadali.onemusic.engine.party.PartyTrack
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.playback.queue.contextCycleId
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.net.ServerSocket
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * The playback service itself in a session on the real server (`server/server.mjs`), with a second phone listening in: a long list,
 * of which the player holds only the next stretch, goes on for everybody, and one's own music is back after somebody else's session.
 * Without Node.js these are skipped.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PartyServiceTest {

    private val app = ApplicationProvider.getApplicationContext<OneMusicApp>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = OkHttpClient()
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var session: MediaSession
    private lateinit var controller: MediaController
    private lateinit var actions: PlaybackActions
    private lateinit var mine: PartySession
    private lateinit var theirs: PartySession

    private inner class Link : SessionLink {
        override val player: Player get() = controller
        override val sessionExtras: Bundle get() = controller.sessionExtras
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
            controller.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)

        override fun release() {
            held = false
        }
    }

    /** Whether the app holds on to the playback service. */
    private var held = false

    private fun until(what: String, condition: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "never: $what" }
            main.idleFor(Duration.ofMillis(5))
            Thread.sleep(2)
        }
    }

    private fun <T> run(block: suspend () -> T): T {
        val work = scope.async { block() }
        until("the command answered") { work.isCompleted }
        return work.getCompleted()
    }

    private fun session() = PartySession(scope, { "ws://127.0.0.1:$port/listen" }, SystemClock::elapsedRealtime) { client }

    private fun songs(of: String, count: Int) =
        List(count) { i -> Song(videoId = of + i.toString().padStart(11 - of.length, '0'), title = "$of $i", artist = "Artist", thumbnailUrl = null, durationText = "3:20") }

    private val rows get() = (0 until session.player.mediaItemCount).map { session.player.getMediaItemAt(it).mediaId }
    private val upcoming get() = rows.drop(session.player.currentMediaItemIndex + 1)
    private val told get() = theirs.state.value.queue.items.map { it.id }

    /** As a tap on the queue does; the player keeps only so much of what has played, so a row's place moves. */
    private fun goTo(song: Song) = session.player.seekTo(rows.indexOf(song.videoId).also { check(it >= 0) { "${song.title} is not in the player" } }, 0)

    @Before
    fun setUp() {
        app.graph.settings[Keys.AUTOPLAY] = false
        mine = session()
        theirs = session()
        app.graph.party = mine
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            app.packageName, 0, 0, MediaLibraryInfo.VERSION_INT, MediaLibraryInfo.VERSION_INT, true, Bundle.EMPTY, true,
        )
        session = checkNotNull(service.get().onGetSession(info))
        val connecting = MediaController.Builder(app, session.token).buildAsync()
        until("connected") { connecting.isDone }
        controller = connecting.get()
        app.graph.playbackClient = PlaybackClient(connector = { held = true; Futures.immediateFuture<SessionLink>(Link()) }, scope = scope)
        actions = PlaybackActions(app.graph.playbackClient, app.graph.settings)
    }

    @After
    fun tearDown() {
        mine.leave()
        theirs.leave()
        controller.release()
        service.destroy()
        scope.cancel()
        client.dispatcher.executorService.shutdown()
    }

    @Test
    fun aLongListGoesOnForEverybody() {
        val list = songs("list", 90)
        assertTrue(run { actions.playContext(list, 0, QueueSource("Playlist", PlaybackSourceType.PLAYLIST), shuffle = false) })
        until("the next stretch is there") { upcoming.size >= 25 }
        assertNull(run { mine.start("Ada") })
        assertNull(run { theirs.join(mine.state.value.code!!, "Ben") })
        until("the other phone knows what follows") { told.size >= 25 && theirs.state.value.playback.track?.id == list[0].videoId }

        for (at in listOf(20, 40, 60)) {
            goTo(list[at])
            until("song $at for both, with more behind it") {
                theirs.state.value.playback.track?.id == list[at].videoId && told.size >= 25 && told == upcoming.take(told.size)
            }
            assertEquals(list[at + 1].videoId, told.first())
        }
        goTo(list[85])
        until("the end of the list") { theirs.state.value.playback.track?.id == list[85].videoId && told == list.drop(86).map { it.videoId } }
    }

    @Test
    fun aSessionBringsTheMusicBackFromATv() {
        val tv = FakeTv(SystemClock::elapsedRealtime)
        val cast = app.graph.cast
        assertTrue(run { actions.playContext(songs("list", 3), 0, QueueSource("Playlist", PlaybackSourceType.PLAYLIST), shuffle = false) })
        cast.playOn(tv.device)
        until("the TV is there") { cast.away }
        assertNull(run { mine.start("Ada") })
        until("the TV is left") { cast.state.value == CastState.Phone && !tv.running }
        cast.playOn(tv.device)
        until("no TV while together") { cast.state.value == CastState.Phone }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertFalse(tv.running)
        tv.close()
    }

    @Test
    fun theServiceStaysForAsLongAsTheSessionDoes() {
        until("nobody holds it") { !held }
        assertNull(run { mine.start("Ada") })
        until("the app holds it") { held }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
        assertTrue("with no music and no screen of the app open", held)
        mine.leave()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
        assertFalse(held)
    }

    @Test
    fun aListGoesOnBehindWhatSomebodyElseTookOut() {
        val list = songs("list", 90)
        assertTrue(run { actions.playContext(list, 0, QueueSource("Playlist", PlaybackSourceType.PLAYLIST), shuffle = false) })
        until("the next stretch is there") { upcoming.size >= 25 }
        assertNull(run { mine.start("Ada") })
        assertNull(run { theirs.join(mine.state.value.code!!, "Ben") })
        until("the other phone knows what follows") { told.size >= 25 }
        val fewer = theirs.state.value.queue.let { q -> q.items.filterIndexed { i, _ -> i != 3 } }
        theirs.send { put("t", "queue"); put("base", theirs.state.value.queue.seq); put("items", Json.encodeToJsonElement(ListSerializer(PartyTrack.serializer()), fewer)) }
        until("it is gone here too") { list[4].videoId !in upcoming }
        goTo(list[22])
        until("the list goes on") { list[45].videoId in upcoming && list[45].videoId in told }
        assertEquals(upcoming.distinct(), upcoming)
        assertFalse(list[4].videoId in rows)
        assertTrue("the rows are still the list's", (0 until session.player.mediaItemCount).all { session.player.getMediaItemAt(it).contextCycleId != null })
        // Shuffled, what is still to come is the same songs.
        val before = upcoming
        assertTrue(run { actions.toggleShuffle() })
        until("they are mixed") { upcoming != before }
        assertTrue("$before $upcoming", upcoming.containsAll(before.take(2)))
        assertFalse(list[4].videoId in upcoming)
        assertTrue(run { actions.toggleShuffle() })
    }

    @Test
    fun aSongSomebodyAddsDoesNotMoveTheListOn() {
        val list = songs("list", 90)
        assertTrue(run { actions.playContext(list, 0, QueueSource("Playlist", PlaybackSourceType.PLAYLIST), shuffle = false) })
        until("the next stretch is there") { upcoming.size >= 25 }
        assertNull(run { mine.start("Ada") })
        assertNull(run { theirs.join(mine.state.value.code!!, "Ben") })
        until("the other phone knows what follows") { told.size >= 25 }
        // The list has it too, much later.
        val q = theirs.state.value.queue
        val added = q.items.first().copy(entry = "added", id = list[70].videoId, title = list[70].title)
        theirs.send { put("t", "queue"); put("base", q.seq); put("items", Json.encodeToJsonElement(ListSerializer(PartyTrack.serializer()), listOf(added) + q.items)) }
        until("it is next here") { upcoming.firstOrNull() == added.id }
        goTo(list[70])
        goTo(list[20])
        until("the list goes on where it was") { list[30].videoId in upcoming }
        assertFalse(list[75].videoId in upcoming)
    }

    @Test
    fun whoStaysIsTheHostAndHearsOfIt() {
        val heard = mutableListOf<PartyNotice>()
        scope.launch { mine.notices.collect { heard += it } }
        assertNull(run { theirs.start("Ben") })
        assertNull(run { mine.join(theirs.state.value.code!!, "Ada") })
        until("both are there") { mine.state.value.members.size == 2 }
        assertFalse(mine.state.value.isHost)
        theirs.leave()
        until("it is this phone's session now") { mine.state.value.isHost }
        until("and it says so") { heard.lastOrNull() == PartyNotice.NowHost }
        assertEquals(listOf(PartyNotice.Left("Ben"), PartyNotice.NowHost), heard)
    }

    @Test
    fun onesOwnListIsBackAfterSomebodyElsesSession() {
        val list = songs("mine", 60)
        assertTrue(run { actions.playContext(list, 3, QueueSource("Playlist", PlaybackSourceType.PLAYLIST), shuffle = false) })
        until("the next stretch is there") { upcoming.size >= 25 }
        assertNull(run { theirs.start("Ben") })
        val song = PartyTrack(entry = "e1", id = songs("theirs", 1).single().videoId, title = "Theirs", artist = "Somebody", ms = 200_000)
        theirs.send { put("t", "track"); put("track", Json.encodeToJsonElement(PartyTrack.serializer(), song)); put("pos", 0); put("playing", true) }
        until("the other phone's song stands") { theirs.state.value.playback.track != null }

        assertNull(run { mine.join(theirs.state.value.code!!, "Ada") })
        until("their song is here, and nothing of the list") { rows == listOf(song.id) }
        mine.leave()
        until("the list is back where it was") { session.player.currentMediaItem?.mediaId == list[3].videoId && upcoming.size >= 25 }
        assertFalse(session.player.playWhenReady)
        // And goes on past the stretch that was held.
        goTo(list[25])
        until("more of it comes in") { list[45].videoId in rows }
    }

    companion object {
        private lateinit var node: Process
        private var port = 0

        @BeforeClass
        @JvmStatic
        fun startServer() {
            val script = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "server/server.mjs") }.firstOrNull { it.isFile }
            assumeTrue("the server is not here", script != null)
            port = ServerSocket(0).use { it.localPort }
            val started = runCatching {
                ProcessBuilder("node", script!!.path).redirectErrorStream(true).apply {
                    environment()["PORT"] = "$port"
                    environment()["HOST"] = "127.0.0.1"
                }.start()
            }.getOrNull()
            assumeTrue("there is no Node.js here", started != null)
            node = started!!
            node.inputStream.bufferedReader().readLine()
        }

        @AfterClass
        @JvmStatic
        fun stopServer() {
            if (::node.isInitialized) node.destroy()
        }
    }
}
