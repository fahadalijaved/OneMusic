package com.fahadali.onemusic.engine.party

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
import org.junit.BeforeClass
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs

/** Two phones' sessions against the server itself (`server/server.mjs`), started here on this machine. Without Node.js they are skipped. */
class PartySessionTest {

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(main)
    private val client = OkHttpClient()
    private val cable = Cable(port)

    private fun phone(address: String = "ws://127.0.0.1:$port/listen") = PartySession(scope, { address }, { System.nanoTime() / 1_000_000 }, { client })

    /** As the app does it: on the one thread the session lives on. */
    private fun session(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { withContext(main) { block() } } }

    @After
    fun tearDown() {
        scope.cancel()
        cable.close()
        client.dispatcher.executorService.shutdown()
        main.close()
    }

    private suspend fun PartySession.until(what: (PartyState) -> Boolean) = withTimeout(8_000) { state.first(what) }

    private val track = PartyTrack(entry = "e1", id = "dQw4w9WgXcQ", title = "A song", artist = "Somebody", ms = 200_000)

    private fun PartySession.plays(track: PartyTrack) = send {
        put("t", "track")
        put("track", Json.encodeToJsonElement(PartyTrack.serializer(), track))
        put("pos", 0)
        put("playing", true)
    }

    @Test
    fun `two phones meet by a code, start a song at one instant and read the same clock`() = session {
        val ada = phone()
        val ben = phone()
        assertNull(ada.start("Ada"))
        val code = ada.state.value.code!!
        assertEquals(6, code.length)
        assertNull("as somebody types it", ben.join(" ${code.lowercase().take(3)} ${code.lowercase().drop(3)}", "Ben"))
        assertEquals(listOf("Ada", "Ben"), ada.until { it.members.size == 2 }.members.map { it.name })
        assertTrue(ada.state.value.isHost && !ben.state.value.isHost)

        ada.plays(track)
        for (phone in listOf(ada, ben)) {
            val waiting = phone.until { it.playback.starting }.playback
            assertEquals("e1" to "A song", waiting.track?.entry to waiting.track?.title)
            phone.send { put("t", "ready"); put("seq", waiting.seq) }
        }
        val starts = listOf(ada, ben).map { it.until { s -> s.playback.playing && !s.playback.starting }.playback }
        assertEquals("one instant", starts[0].at, starts[1].at)
        val apart = abs(ada.serverNow()!! - ben.serverNow()!!)
        assertTrue("$apart ms", apart < 50)
        assertTrue(ada.untilStartMs() in 0..2_000)
        ada.leave()
        assertEquals("the one who is left leads", true, ben.until { it.members.size == 1 }.isHost)
        ben.leave()
        assertFalse(ben.state.value.inParty)
    }

    @Test
    fun `the host decides who controls and who stays`() = session {
        val ada = phone()
        val ben = phone()
        ada.start("Ada")
        ben.join(ada.state.value.code!!, "Ben")
        ada.setLocked(true)
        assertTrue(ben.until { it.locked }.controlsLocked)
        assertFalse(ada.state.value.controlsLocked)
        val why = async { ben.notices.first { it is PartyNotice.Ended } }
        ada.remove(ada.until { it.members.size == 2 }.members.last())
        assertEquals(PartyNotice.Ended(PartyProblem.REMOVED), why.await())
        assertFalse(ben.state.value.inParty)
        ada.leave()
    }

    @Test
    fun `what cannot be is said, and leaves the phone as it was`() = session {
        val ben = phone()
        assertEquals(PartyProblem.NO_SESSION, ben.join("ZZZ999", "Ben"))
        assertFalse(ben.state.value.inParty)
        assertEquals(PartyProblem.UNREACHABLE, phone("ws://127.0.0.1:1/listen").start("Ben"))
    }

    @Test
    fun `a line that breaks is taken up again, in the same place`() = session {
        val ada = phone("ws://127.0.0.1:${cable.port}/listen")
        val ben = phone()
        ada.start("Ada")
        ben.join(ada.state.value.code!!, "Ben")
        val before = ada.until { it.members.size == 2 }
        cable.cut()
        ada.until { !it.connected }
        ben.plays(track)
        val after = ada.until { it.connected && it.playback.track != null }
        assertEquals(before.code to before.you, after.code to after.you)
        assertEquals("nobody came or went", 2, after.members.size)
        assertTrue("and Ada is still the host", after.isHost && after.startedHere)
        ada.leave()
        ben.leave()
    }

    /** A line to the server that can be cut. */
    private class Cable(private val to: Int) : Closeable {
        private val door = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        private val ends = CopyOnWriteArrayList<Socket>()
        val port: Int get() = door.localPort

        init {
            thread(isDaemon = true) {
                while (!door.isClosed) {
                    val near = runCatching { door.accept() }.getOrNull() ?: break
                    val far = Socket(InetAddress.getLoopbackAddress(), to)
                    ends += listOf(near, far)
                    pass(near.getInputStream(), far.getOutputStream())
                    pass(far.getInputStream(), near.getOutputStream())
                }
            }
        }

        private fun pass(from: InputStream, to: OutputStream) = thread(isDaemon = true) { runCatching { from.copyTo(to, 512) } }

        fun cut() {
            ends.forEach { it.close() }
            ends.clear()
        }

        override fun close() {
            door.close()
            cut()
        }
    }

    companion object {
        private var server: Process? = null
        private var port = 0

        @JvmStatic
        @BeforeClass
        fun startServer() {
            // The one on Cloudflare, say, in `wrangler dev`: PARTY_PORT=8788.
            System.getenv("PARTY_PORT")?.let {
                port = it.toInt()
                return
            }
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
            server = started
            val said = started!!.inputStream.bufferedReader().readLine()
            assertTrue("the server started: $said", said.orEmpty().contains("$port"))
        }

        @JvmStatic
        @AfterClass
        fun stopServer() {
            server?.destroy()
        }
    }
}
