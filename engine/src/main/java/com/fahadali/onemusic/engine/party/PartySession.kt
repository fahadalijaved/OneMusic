package com.fahadali.onemusic.engine.party

import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * This phone's side of a listening session: who is in it, what it says plays, and the line to the server, which is taken up again
 * whenever it breaks. It never touches the player; [PartySync] does that, from what this publishes.
 *
 * Nothing about the listener leaves the phone but the name they type: no account, no picture. A session is held in memory only, so it
 * ends with the app.
 *
 * Everything here runs on [scope]'s one thread (the main thread).
 */
class PartySession(
    private val scope: CoroutineScope,
    /** The server's address (`wss://…/listen`), asked for each time; null when there is none. */
    private val address: () -> String?,
    /** Milliseconds since the phone started. */
    private val elapsed: () -> Long,
    client: () -> OkHttpClient,
) : PartyLink {
    private val http by lazy { client().newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build() }
    private val json = Json { ignoreUnknownKeys = true }
    private val clock = PartyClock(elapsed)

    private val _state = MutableStateFlow(PartyState())
    override val state: StateFlow<PartyState> = _state.asStateFlow()

    private val _notices = MutableSharedFlow<PartyNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<PartyNotice> = _notices.asSharedFlow()

    private val _returns = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val returns: SharedFlow<Unit> = _returns.asSharedFlow()

    /** Back to what the others hear, after standing aside. */
    fun comeBack() {
        _returns.tryEmit(Unit)
    }

    override fun tell(notice: PartyNotice) {
        _notices.tryEmit(notice)
    }

    private var token: String? = null
    private var line: WebSocket? = null
    private var job: Job? = null
    private var over: PartyProblem? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Whether a session can be had at all: a server is known. */
    val available: Boolean get() = address() != null

    /** Starts a session under [name]; null when it stands. */
    suspend fun start(name: String): PartyProblem? = enter(startedHere = true) { put("t", "create"); put("name", name) }

    /** Joins the session with [code]; null when this phone is in. */
    suspend fun join(code: String, name: String): PartyProblem? = enter(startedHere = false) { put("t", "join"); put("code", code); put("name", name) }

    private suspend fun enter(startedHere: Boolean, hello: JsonObjectBuilder.() -> Unit): PartyProblem? {
        leave()
        over = null
        val entered = CompletableDeferred<PartyProblem?>()
        job = scope.launch { keep(message(hello), startedHere, entered) }
        return entered.await()
    }

    override fun leave() {
        send { put("t", "leave") }
        hangUp()
        _state.value = PartyState()
    }

    private fun hangUp() {
        job?.cancel()
        job = null
        line = null
        token = null
        clock.forget()
    }

    /** Only the host changes what plays, or everyone. For the host. */
    fun setLocked(locked: Boolean) = send { put("t", "locked"); put("on", locked) }

    /** Takes someone out of the session. For the host. */
    fun remove(member: PartyMember) = send { put("t", "remove"); put("member", member.id) }

    /** The network is back, or the app is in front again: a waiting reconnection is tried now. */
    fun nudge() {
        wake.trySend(Unit)
    }

    override fun send(message: JsonObjectBuilder.() -> Unit): Boolean {
        if (!say(message)) return false
        // Not every message has an answer of its own; this one's shows that the line is alive ([heardAt]).
        sayTime()
        return true
    }

    private fun say(message: JsonObjectBuilder.() -> Unit): Boolean = line?.send(json.encodeToString(JsonObject.serializer(), message(message))) == true

    private fun sayTime() = say { put("t", "ping"); put("at", elapsed()) }

    private var lastHeard = 0L
    override fun heardAt(): Long = lastHeard

    private fun message(build: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject { put("v", VERSION); build() }

    // Time.

    override fun serverNow(): Long? = clock.server()

    // The line.

    private suspend fun keep(first: JsonObject, startedHere: Boolean, entered: CompletableDeferred<PartyProblem?>) {
        var hello = first
        var tries = 0
        while (true) {
            var welcomed = false
            converse(hello) { heard ->
                if (heard.t == "welcome") {
                    welcomed = true
                    tries = 0
                    token = heard.token
                    _state.value = PartyState(
                        code = heard.code, you = heard.you, startedHere = startedHere, members = heard.members.orEmpty(), locked = heard.locked == true,
                        playback = heard.playback?.checked() ?: PartyPlayback(), queue = heard.queue?.checked() ?: PartyQueue(), connected = true,
                    )
                    entered.complete(null)
                }
            }
            line = null
            if (!entered.isCompleted) {
                entered.complete(over ?: PartyProblem.UNREACHABLE)
                hangUp()
                return
            }
            over?.let { why ->
                hangUp()
                _state.value = PartyState()
                tell(PartyNotice.Ended(why))
                return
            }
            _state.update { it.copy(connected = false) }
            clock.forget()
            if (!welcomed) tries++
            hello = message { put("t", "resume"); put("code", _state.value.code); put("token", token) }
            withTimeoutOrNull(RETRY_MS[tries.coerceAtMost(RETRY_MS.lastIndex)]) { wake.receive() }
        }
    }

    /** One connection, from its greeting to its end, however it ends. */
    private suspend fun converse(hello: JsonObject, onHeard: (Heard) -> Unit) {
        val url = address() ?: return
        val incoming = Channel<String>(Channel.UNLIMITED)
        val greeted = AtomicLong(elapsed())
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                greeted.set(elapsed())
                webSocket.send(json.encodeToString(JsonObject.serializer(), hello))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                incoming.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL, null)
                incoming.close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                incoming.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                incoming.close()
            }
        }
        // An http address, as OkHttp wants it; it says ws or wss itself. The session to go to is named in it as well: a server may keep
        // each somewhere else.
        val door = url.replaceFirst("ws", "http").toHttpUrlOrNull()?.newBuilder() ?: return
        hello["code"]?.jsonPrimitive?.contentOrNull?.let { door.addQueryParameter("code", it) }
        val request = Request.Builder().url(door.build()).build()
        val socket = http.newWebSocket(request, listener)
        try {
            coroutineScope {
                val first = withTimeoutOrNull(HELLO_MS) { incoming.receiveCatching().getOrNull() }
                if (first == null) {
                    socket.cancel()
                    return@coroutineScope
                }
                line = socket
                val pings = launch { ping() }
                var text: String? = first
                while (text != null) {
                    lastHeard = elapsed()
                    val heard = runCatching { json.decodeFromString(Heard.serializer(), text!!) }.getOrNull()
                    if (heard != null) {
                        // The greeting's answer is a first reading of the clock, before any ping is back.
                        if (heard.t == "welcome") heard.now?.let { clock.heard(greeted.get(), it) }
                        onHeard(heard)
                        take(heard)
                    }
                    // After its last word there is nothing to wait for, whether or not the line is closed at the other end.
                    text = if (over != null) null else incoming.receiveCatching().getOrNull()
                }
                pings.cancel()
            }
        } finally {
            // Closed rather than cut off: what was just sent (that this phone leaves) still goes out.
            socket.close(NORMAL, null)
        }
    }

    private suspend fun ping() {
        repeat(FIRST_PINGS) {
            sayTime()
            delay(FIRST_PING_GAP_MS)
        }
        while (true) {
            delay(PING_MS)
            repeat(2) {
                sayTime()
                delay(FIRST_PING_GAP_MS)
            }
        }
    }

    private fun take(heard: Heard) {
        when (heard.t) {
            // Not heard for a while (the phone slept), and asked whether it is still there.
            "ping" -> sayTime()
            "pong" -> if (heard.at != null && heard.now != null) clock.heard(heard.at, heard.now)
            "state" -> heard.playback?.let { p -> _state.update { it.copy(playback = p.checked()) } }
            "queue" -> heard.queue?.let { q -> _state.update { it.copy(queue = q.checked()) } }
            "members" -> {
                val was = _state.value
                val before = was.members
                val now = heard.members ?: before
                _state.update { it.copy(members = now, locked = heard.locked ?: it.locked) }
                for (m in now) if (before.none { it.id == m.id }) tell(PartyNotice.Joined(m.name))
                for (m in before) if (now.none { it.id == m.id }) tell(PartyNotice.Left(m.name))
                if (was.me != null && !was.isHost && _state.value.isHost) tell(PartyNotice.NowHost)
            }
            "error" -> if (heard.last == true) over = PartyProblem.of(heard.error)
            "bye" -> over = if (heard.reason == "removed") PartyProblem.REMOVED else PartyProblem.NO_SESSION
        }
    }

    // Whatever a server says, only YouTube Music songs reach the player.

    private fun PartyPlayback.checked() = if (track == null || YouTubeUris.isVideoId(track.id)) this else copy(track = null, playing = false, starting = false)

    private fun PartyQueue.checked() = if (items.all { YouTubeUris.isVideoId(it.id) }) this else copy(items = items.filter { YouTubeUris.isVideoId(it.id) })

    /** Any message of the server's; each kind fills in its own part. */
    @Serializable
    internal data class Heard(
        val t: String = "",
        val error: String? = null,
        val last: Boolean? = null,
        val reason: String? = null,
        val code: String? = null,
        val you: String? = null,
        val token: String? = null,
        val members: List<PartyMember>? = null,
        val locked: Boolean? = null,
        val playback: PartyPlayback? = null,
        val queue: PartyQueue? = null,
        val at: Long? = null,
        val now: Long? = null,
    )

    companion object {
        /** The version of the messages; the server refuses another. */
        const val VERSION = 1

        private const val NORMAL = 1000
        private const val HELLO_MS = 12_000L
        private const val FIRST_PINGS = 5
        private const val FIRST_PING_GAP_MS = 150L
        private const val PING_MS = 15_000L
        private val RETRY_MS = longArrayOf(300, 1_000, 2_000, 4_000, 8_000, 15_000)

        /**
         * The address someone typed, as the server's: `wss://host/listen`, whatever they left out. Null when it is none. Without
         * encryption only on this very phone (tests): a session's messages do not cross a network in the open.
         */
        fun address(typed: String): String? {
            val bare = typed.trim().trimEnd('/')
            if (bare.isEmpty() || bare.any(Char::isWhitespace)) return null
            val scheme = bare.substringBefore("://", "")
            val rest = bare.substringAfter("://").removeSuffix("/listen")
            val host = rest.substringBefore('/').substringBefore(':')
            val here = host == "127.0.0.1" || host == "localhost"
            if (scheme !in listOf("", "https", "wss") && !(here && scheme in listOf("http", "ws"))) return null
            if (!here && !Regex("""([A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?\.)+[A-Za-z]{2,}""").matches(host)) return null
            if (!Regex("""[A-Za-z0-9.-]+(:\d{1,5})?(/[A-Za-z0-9._~/-]*)?""").matches(rest)) return null
            return (if (scheme == "http" || scheme == "ws") "ws://" else "wss://") + rest + "/listen"
        }
    }
}
