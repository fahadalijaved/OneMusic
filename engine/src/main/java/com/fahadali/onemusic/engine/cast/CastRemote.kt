package com.fahadali.onemusic.engine.cast

import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.add

/** A song as a TV needs it: where to fetch it, as what, and what to show. */
data class CastSong(
    val url: String,
    val contentType: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val picture: String?,
    val durationMs: Long?,
)

/** What a TV says of the song it has: [positionMs] at [at], on the clock the [CastRemote] was given. */
data class CastStatus(
    val state: State,
    /** The address of the song, as it was given to the TV; null when it does not say which. */
    val url: String?,
    val positionMs: Long,
    val at: Long,
    /** The songs it knows of, by address, and the number each has there. */
    val items: Map<String, Int> = emptyMap(),
) {
    enum class State { LOADING, PLAYING, PAUSED, FINISHED, FAILED, STOPPED, INTERRUPTED, EMPTY }
}

/** Why there is no more to hear from a TV. */
enum class CastEnd {
    /** The line broke; the TV may well play on. */
    LOST,

    /** Something else plays there now, or the player was closed there. */
    TAKEN,
}

/**
 * The player on a TV, over one line to it ([CastLine]): what it is asked, and what it says. The player is the one every such TV and
 * speaker has for whoever has none of their own there ([PLAYER]).
 *
 * All of it on [scope]'s one thread.
 */
class CastRemote(
    private val scope: CoroutineScope,
    private val line: CastLine,
    /** Milliseconds, for the times of what the TV says. */
    private val clock: () -> Long,
) {
    sealed interface Answer {
        /** Done, and this is how it stands now. */
        data class Done(val status: CastStatus?) : Answer

        /** It will not, or cannot. */
        data class Refused(val why: String) : Answer

        /** Nothing was heard back. */
        data object Silent : Answer
    }

    val here: InetAddress get() = line.here
    val there: InetAddress get() = line.there

    private val _status = MutableSharedFlow<CastStatus>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Everything the TV says of the song, asked for or not. */
    val status: SharedFlow<CastStatus> = _status.asSharedFlow()

    private val _volume = MutableStateFlow<Float?>(null)

    /** From 0 to 1; null until the TV has said, and for one whose volume cannot be changed from here. */
    val volume: StateFlow<Float?> = _volume.asStateFlow()

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    /** Completed when there is no more to hear. */
    val ended = CompletableDeferred<CastEnd>()

    private val waiting = HashMap<Int, CompletableDeferred<JsonObject?>>()
    private var lastId = 0
    private var heardAt = clock()

    /** The player running there: its session, and the name it answers to. */
    private var app: App? = null

    /** The one the TV last said it runs, ours or somebody else's. */
    private var running: App? = null
    private var media: Int? = null
    private var urls: Map<Int, String> = emptyMap()

    data class App(val session: String, val name: String)

    /** The player there now, to [rejoin] after the line broke. */
    val player: App? get() = app

    private val jobs = mutableListOf<Job>()

    init {
        jobs += scope.launch {
            for (message in line.incoming) hear(message)
            end(CastEnd.LOST)
        }
        jobs += scope.launch {
            while (true) {
                delay(BEAT_MS)
                if (clock() - heardAt > SILENT_MS) return@launch line.close()
                say(PLATFORM, BEAT, """{"type":"PING"}""")
            }
        }
        say(PLATFORM, CONNECTION, CONNECT)
    }

    private fun end(why: CastEnd) {
        if (!ended.complete(why)) return
        waiting.values.toList().forEach { it.complete(null) }
        waiting.clear()
    }

    private fun say(to: String, subject: String, text: String) = line.send(CastMessage(ME, to, subject, text))

    /** Asks, and waits for the answer to that; null when there is none. */
    private suspend fun ask(to: String, subject: String, type: String, timeoutMs: Long = ANSWER_MS, body: JsonObjectBuilder.() -> Unit = {}): JsonObject? {
        if (ended.isCompleted) return null
        val id = ++lastId
        val answer = CompletableDeferred<JsonObject?>()
        waiting[id] = answer
        say(to, subject, buildJsonObject { put("type", type); put("requestId", id); body() }.toString())
        return try {
            withTimeoutOrNull(timeoutMs) { answer.await() }
        } finally {
            waiting.remove(id)
        }
    }

    // The TV itself.

    /** Starts the player there; false when it will not start. */
    suspend fun launch(): Boolean {
        val answer = ask(PLATFORM, RECEIVER, "LAUNCH", LAUNCH_MS) { put("appId", PLAYER) } ?: return false
        if (answer.type != "RECEIVER_STATUS") return false
        // Some answer first and start then.
        return withTimeoutOrNull(LAUNCH_MS) {
            while (!enter(null)) {
                delay(LOOK_AGAIN_MS)
                ask(PLATFORM, RECEIVER, "GET_STATUS")
                if (ended.isCompleted) return@withTimeoutOrNull false
            }
            true
        } ?: false
    }

    /** After the line broke: back to [was], if that still runs there. What it plays is told through [status]. */
    suspend fun rejoin(was: App): Boolean {
        ask(PLATFORM, RECEIVER, "GET_STATUS") ?: return false
        if (!enter(was)) return false
        ask(app!!.name, MEDIA, "GET_STATUS")
        return true
    }

    private fun enter(was: App?): Boolean {
        val found = running ?: return false
        if (was != null && found.session != was.session) return false
        if (app != found) {
            app = found
            say(found.name, CONNECTION, CONNECT)
        }
        return true
    }

    fun setVolume(level: Float) {
        val to = level.coerceIn(0f, 1f)
        _volume.value = to
        order(PLATFORM, RECEIVER, "SET_VOLUME") { putJsonObject("volume") { put("level", to) } }
        volumeAsked = lastId
        volumeAskedAt = clock()
    }

    /** The last volume asked for: until the TV has answered that one, what it says of the ones before is old. */
    private var volumeAsked: Int? = null
    private var volumeAskedAt = 0L

    fun setMuted(muted: Boolean) {
        _muted.value = muted
        order(PLATFORM, RECEIVER, "SET_VOLUME") { putJsonObject("volume") { put("muted", muted) } }
    }

    private fun order(to: String, subject: String, type: String, body: JsonObjectBuilder.() -> Unit) =
        say(to, subject, buildJsonObject { put("type", type); put("requestId", ++lastId); body() }.toString())

    /** Closes the player there, and the line. */
    fun leave() {
        app?.let { order(PLATFORM, RECEIVER, "STOP") { put("sessionId", it.session) } }
        line.finish()
        end(CastEnd.LOST)
        jobs.forEach(Job::cancel)
    }

    fun close() {
        line.close()
        end(CastEnd.LOST)
        jobs.forEach(Job::cancel)
    }

    // The song.

    /** [song] instead of whatever is there, from [positionMs]. */
    suspend fun load(song: CastSong, positionMs: Long, play: Boolean): Answer {
        val to = app ?: return Answer.Refused("no player")
        urls = emptyMap()
        return answer(
            ask(to.name, MEDIA, "LOAD", LOAD_MS) {
                put("sessionId", to.session)
                put("media", media(song))
                put("autoplay", play)
                put("currentTime", positionMs / 1000.0)
            },
        )
    }

    /** [song] after the one that plays: the TV fetches it ahead, and goes on to it by itself. */
    suspend fun follow(song: CastSong): Answer = command("QUEUE_INSERT") {
        putJsonArray("items") {
            addJsonObject {
                put("media", media(song))
                put("autoplay", true)
                put("startTime", 0)
                put("preloadTime", PRELOAD_S)
            }
        }
    }

    /** Takes the song with that number out of what follows. */
    suspend fun drop(item: Int): Answer = command("QUEUE_REMOVE") { putJsonArray("itemIds") { add(item) } }

    suspend fun play(): Answer = command("PLAY")
    suspend fun pause(): Answer = command("PAUSE")
    suspend fun stop(): Answer = command("STOP")

    suspend fun seek(positionMs: Long): Answer = command("SEEK") { put("currentTime", positionMs / 1000.0) }

    /** Asks how the song stands; told through [status]. */
    suspend fun look(): Answer = command("GET_STATUS")

    private suspend fun command(type: String, body: JsonObjectBuilder.() -> Unit = {}): Answer {
        val to = app ?: return Answer.Refused("no player")
        val now = media ?: return Answer.Refused("no song")
        return answer(ask(to.name, MEDIA, type) { put("mediaSessionId", now); body() })
    }

    private fun answer(raw: JsonObject?): Answer = when (raw?.type) {
        null -> Answer.Silent
        "MEDIA_STATUS" -> Answer.Done(statusIn(raw))
        else -> Answer.Refused(raw.type.orEmpty())
    }

    private fun media(song: CastSong): JsonObject = buildJsonObject {
        put("contentId", song.url)
        put("contentType", song.contentType)
        put("streamType", "BUFFERED")
        song.durationMs?.let { put("duration", it / 1000.0) }
        putJsonObject("metadata") {
            put("metadataType", MUSIC)
            put("title", song.title)
            song.artist?.let { put("artist", it) }
            song.album?.let { put("albumName", it) }
            song.picture?.let { putJsonArray("images") { addJsonObject { put("url", it) } } }
        }
    }

    // What is heard.

    private fun hear(message: CastMessage) {
        heardAt = clock()
        val said = runCatching { Json.parseToJsonElement(message.text) as? JsonObject }.getOrNull() ?: return
        when (message.subject) {
            BEAT -> if (said.type == "PING") say(message.from, BEAT, """{"type":"PONG"}""")
            CONNECTION -> if (said.type == "CLOSE") {
                if (message.from == app?.name) end(CastEnd.TAKEN) else if (message.from == PLATFORM) line.close()
            }
            RECEIVER -> {
                if (said.type == "RECEIVER_STATUS") receiver(said)
                answered(said)
            }
            MEDIA -> {
                if (said.type == "MEDIA_STATUS") statusIn(said)?.let(_status::tryEmit)
                answered(said)
            }
        }
    }

    private fun answered(said: JsonObject) {
        said["requestId"].number()?.let { waiting[it] }?.complete(said)
    }

    private fun receiver(said: JsonObject) {
        val status = said["status"] as? JsonObject ?: return
        if (said["requestId"].number() == volumeAsked || clock() - volumeAskedAt > ANSWER_MS) volumeAsked = null
        (status["volume"] as? JsonObject)?.takeIf { volumeAsked == null }?.let { volume ->
            val fixed = volume["controlType"].text() == "fixed"
            _volume.value = if (fixed) null else (volume["level"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: _volume.value
            (volume["muted"] as? JsonPrimitive)?.booleanOrNull?.let { _muted.value = it }
        }
        val apps = (status["applications"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        running = apps.firstOrNull { it["appId"].text() == PLAYER }?.let { found ->
            App(found["sessionId"].text() ?: return@let null, found["transportId"].text() ?: return@let null)
        }
        val own = app
        if (own != null && running?.session != own.session) end(CastEnd.TAKEN)
    }

    private fun statusIn(said: JsonObject): CastStatus? {
        val status = (said["status"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return CastStatus(CastStatus.State.EMPTY, null, 0, clock())
        val idle = status["idleReason"].text()
        // Word of a song that made room for another comes after it, under its own number.
        if (idle != "INTERRUPTED") status["mediaSessionId"].number()?.let { media = it }
        fun urlOf(raw: Any?): String? = ((raw as? JsonObject)?.get("contentId") as? JsonPrimitive)?.contentOrNull
        val items = (status["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        for (item in items) {
            val number = item["itemId"].number() ?: continue
            urlOf(item["media"])?.let { urls = urls + (number to it) }
        }
        // Fetching a song it may call itself idle, without a reason, and say in another place what it is at.
        val fetching = (status["extendedStatus"] as? JsonObject)?.takeIf { idle == null && it["playerState"].text() == "LOADING" }
        val current = status["currentItemId"].number()
        // Which song it is comes with a change only; afterwards its number says it.
        val named = urlOf(status["media"])
        if (current != null && named != null) urls = urls + (current to named)
        val state = when (status["playerState"].text()) {
            "PLAYING" -> CastStatus.State.PLAYING
            "PAUSED" -> CastStatus.State.PAUSED
            "BUFFERING", "LOADING" -> CastStatus.State.LOADING
            else -> if (fetching != null) CastStatus.State.LOADING else when (idle) {
                "FINISHED" -> CastStatus.State.FINISHED
                "ERROR" -> CastStatus.State.FAILED
                "CANCELLED" -> CastStatus.State.STOPPED
                "INTERRUPTED" -> CastStatus.State.INTERRUPTED
                else -> CastStatus.State.EMPTY
            }
        }
        val position = (status["currentTime"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        return CastStatus(state, named ?: fetching?.let { urlOf(it["media"]) } ?: current?.let(urls::get), (position * 1000).toLong(), clock(), urls.entries.associate { (number, url) -> url to number })
    }

    companion object {
        /** The player that every TV and speaker has for songs handed to it by address. */
        const val PLAYER = "CC1AD845"

        const val ME = "sender-0"
        const val PLATFORM = "receiver-0"
        const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val BEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA = "urn:x-cast:com.google.cast.media"
        private const val CONNECT = """{"type":"CONNECT","origin":{}}"""

        /** What a song is, among films, shows and photos. */
        private const val MUSIC = 3

        private const val BEAT_MS = 5_000L
        private const val SILENT_MS = 16_000L
        private const val ANSWER_MS = 5_000L
        private const val LAUNCH_MS = 20_000L
        private const val LOAD_MS = 20_000L
        private const val LOOK_AGAIN_MS = 500L

        /** The next song is fetched this many seconds before it is needed. */
        private const val PRELOAD_S = 20

        private val JsonObject.type: String? get() = this["type"].text()
        private fun Any?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
        private fun Any?.number(): Int? = (this as? JsonPrimitive)?.intOrNull
    }
}
