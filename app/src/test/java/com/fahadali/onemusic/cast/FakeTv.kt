package com.fahadali.onemusic.cast

import com.fahadali.onemusic.engine.cast.CastDevice
import com.fahadali.onemusic.engine.cast.CastMessage
import com.fahadali.onemusic.engine.cast.CastRemote
import com.fahadali.onemusic.engine.cast.CastWire
import java.io.Closeable
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A TV on this computer: it speaks what a real one does over an encrypted line, fetches the songs it is given (16-bit stereo WAV at
 * 44.1 kHz) and goes through them at the pace of [clock]. The test says when it looks at the time ([tick]).
 */
class FakeTv(private val clock: () -> Long) : Closeable {

    class Song(val item: Int, val media: JsonObject, val lengthMs: Long, val plays: Boolean) {
        val title: String get() = media["metadata"]!!.jsonObject["title"]!!.jsonPrimitive.content
        val url: String get() = media["contentId"]!!.jsonPrimitive.content
    }

    /** Everything asked of it, by name. */
    val asked = CopyOnWriteArrayList<String>()
    val launches: Int get() = asked.count { it == "LAUNCH" }

    @Volatile var volume = 0.4; private set
    @Volatile var running = false; private set
    @Volatile var state = "IDLE"; private set
    @Volatile var refusesSongs = false

    /** Says that a song has ended before it goes on to the next, as some do. */
    @Volatile var saysWhenDone = false

    /** Calls itself idle while it fetches the next one. */
    @Volatile var fetchesNext = false

    /** Does not go on to the next song, whatever it was told. */
    @Volatile var forgetsNext = false

    /** Answers nobody, as when it has dropped off the network. */
    @Volatile var gone = false
        set(value) {
            field = value
            if (value) lines.forEach { runCatching { it.close() } }
        }

    private var session = 0
    private var media = 0
    private var items = 0
    private var song: Song? = null
    private var next: Song? = null
    private var idle: String? = null

    /** What it is fetching, and says so. */
    private var fetching: JsonObject? = null
    private var from = 0L
    private var since = 0L

    private val lines = CopyOnWriteArrayList<SSLSocket>()
    private val door: SSLServerSocket

    init {
        val store = KeyStore.getInstance("PKCS12").apply { certificate.inputStream().use { load(it, PASSWORD) } }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, PASSWORD) }
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        door = context.serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress()) as SSLServerSocket
        thread(isDaemon = true) {
            while (true) {
                val caller = runCatching { door.accept() as SSLSocket }.getOrNull() ?: break
                if (gone) {
                    caller.close()
                    continue
                }
                lines += caller
                thread(isDaemon = true) { runCatching { serve(caller) }; lines -= caller }
            }
        }
    }

    val device = CastDevice("tv-1", "Living room TV", InetAddress.getLoopbackAddress(), door.localPort, tv = true)

    override fun close() {
        door.close()
        lines.forEach { runCatching { it.close() } }
    }

    val title: String? @Synchronized get() = song?.title
    val nextTitle: String? @Synchronized get() = next?.title

    @Synchronized fun positionMs(): Long = if (state == "PLAYING") from + clock() - since else from

    /** Whether it has come to the end of the song by now, and what then. */
    @Synchronized fun tick() {
        val now = song ?: return
        if (state != "PLAYING" || positionMs() < now.lengthMs) return
        val following = next
        if (following == null) {
            stopWith("FINISHED")
        } else {
            if (saysWhenDone || forgetsNext) {
                stopWith("FINISHED")
                tell()
            }
            next = null
            if (forgetsNext) return
            if (fetchesNext) sayFetching(following.media)
            media++
            song = following
            start(0, true)
        }
        tell()
    }

    // Somebody with the remote in hand.

    @Synchronized fun pause() { hold(); state = "PAUSED"; tell() }
    @Synchronized fun play() { start(from, true); tell() }
    @Synchronized fun seek(to: Long) { start(to, state == "PLAYING"); tell() }
    @Synchronized fun turnTo(level: Double) { volume = level; lines.forEach { say(it, CastRemote.PLATFORM, CastRemote.RECEIVER, receiverStatus(0)) } }

    @Synchronized fun quit() {
        running = false
        song = null
        state = "IDLE"
        lines.forEach { say(it, player, CastRemote.CONNECTION, """{"type":"CLOSE"}""") }
        lines.forEach { say(it, CastRemote.PLATFORM, CastRemote.RECEIVER, receiverStatus(0)) }
    }

    // Its insides.

    private val player get() = "web-$session"

    private fun hold() { from = positionMs(); since = clock() }
    private fun start(at: Long, plays: Boolean) { from = at; since = clock(); state = if (plays) "PLAYING" else "PAUSED"; idle = null }
    private fun stopWith(why: String) { hold(); state = "IDLE"; idle = why }

    /** Idle, for no reason it gives: a real one does so until it has the beginning of a song. */
    private fun sayFetching(what: JsonObject) {
        hold()
        state = "IDLE"
        idle = null
        fetching = what
        tell()
        fetching = null
    }

    private fun tell(id: Int = 0) = lines.forEach { say(it, player, CastRemote.MEDIA, mediaStatus(id)) }

    private fun say(to: SSLSocket, from: String, subject: String, text: String) {
        runCatching { synchronized(to) { CastWire.write(to.outputStream, CastMessage(from, "*", subject, text)) } }
    }

    private fun mediaStatus(id: Int): String = buildJsonObject {
        put("type", "MEDIA_STATUS")
        put("requestId", id)
        put("status", buildJsonArray {
            val now = song ?: return@buildJsonArray
            add(buildJsonObject {
                put("mediaSessionId", media)
                put("playerState", state)
                idle?.let { put("idleReason", it) }
                fetching?.let { put("extendedStatus", buildJsonObject { put("playerState", "LOADING"); put("media", it); put("mediaSessionId", media) }) }
                put("currentTime", positionMs() / 1000.0)
                put("playbackRate", 1)
                put("currentItemId", now.item)
                if (state != "IDLE") {
                    put("media", now.media)
                    put("items", buildJsonArray {
                        listOfNotNull(now, next).forEach { add(buildJsonObject { put("itemId", it.item); put("media", it.media) }) }
                    })
                }
            })
        })
    }.toString()

    private fun receiverStatus(id: Int): String = buildJsonObject {
        put("type", "RECEIVER_STATUS")
        put("requestId", id)
        put("status", buildJsonObject {
            put("volume", buildJsonObject { put("level", volume); put("muted", false); put("controlType", "attenuation") })
            if (running) {
                put("applications", buildJsonArray {
                    add(buildJsonObject { put("appId", CastRemote.PLAYER); put("sessionId", "session-$session"); put("transportId", player) })
                })
            }
        })
    }.toString()

    private fun serve(line: SSLSocket) {
        val connected = HashSet<String>()
        while (true) {
            val message = CastWire.read(line.inputStream) ?: return
            val said = Json.parseToJsonElement(message.text).jsonObject
            val type = said["type"]!!.jsonPrimitive.content
            if (message.subject == CastRemote.BEAT) {
                if (type == "PING" && !gone) say(line, message.to, CastRemote.BEAT, """{"type":"PONG"}""")
                continue
            }
            if (message.subject == CastRemote.CONNECTION) {
                connected += message.to
                continue
            }
            // A real one hangs up on whoever talks to somebody they have not greeted.
            if (message.to !in connected) return line.close()
            val id = said["requestId"]!!.jsonPrimitive.int
            if (type != "GET_STATUS") asked += type
            if (message.subject == CastRemote.RECEIVER) receiver(line, type, id, said) else media(line, type, id, said)
        }
    }

    @Synchronized private fun receiver(line: SSLSocket, type: String, id: Int, said: JsonObject) {
        when (type) {
            "LAUNCH" -> { running = true; session++; song = null; next = null; state = "IDLE"; idle = null }
            "STOP" -> { running = false; song = null; next = null; state = "IDLE" }
            "SET_VOLUME" -> said["volume"]!!.jsonObject["level"]?.let { volume = it.jsonPrimitive.double }
        }
        say(line, CastRemote.PLATFORM, CastRemote.RECEIVER, receiverStatus(id))
    }

    private fun media(line: SSLSocket, type: String, id: Int, said: JsonObject) {
        // Fetched before anything is locked, as the network takes its time.
        val fetched = when (type) {
            "LOAD" -> fetch(said["media"]!!.jsonObject, said["autoplay"]!!.jsonPrimitive.boolean)
            "QUEUE_INSERT" -> fetch(said["items"]!!.jsonArray[0].jsonObject["media"]!!.jsonObject, true)
            else -> null
        }
        synchronized(this) {
            if (type != "LOAD" && type != "GET_STATUS" && said["mediaSessionId"]?.jsonPrimitive?.int != media) {
                return say(line, player, CastRemote.MEDIA, """{"type":"INVALID_REQUEST","requestId":$id}""")
            }
            when (type) {
                "LOAD" -> {
                    if (fetched == null || refusesSongs) return say(line, player, CastRemote.MEDIA, """{"type":"LOAD_FAILED","requestId":$id}""")
                    media++
                    song = fetched
                    next = null
                    start((said["currentTime"]!!.jsonPrimitive.double * 1000).toLong(), fetched.plays)
                }
                "QUEUE_INSERT" -> next = fetched
                "QUEUE_REMOVE" -> if ((said["itemIds"] as JsonArray).any { it.jsonPrimitive.int == next?.item }) next = null
                "PLAY" -> start(positionMs(), true)
                "PAUSE" -> { hold(); state = "PAUSED" }
                "SEEK" -> start((said["currentTime"]!!.jsonPrimitive.double * 1000).toLong(), state == "PLAYING")
                "STOP" -> stopWith("CANCELLED")
            }
            tell(id)
        }
    }

    /** Fetches the song as a real one does: a look at the beginning, then a piece from the middle. */
    private fun fetch(media: JsonObject, plays: Boolean): Song? = runCatching {
        val url = URL(media["contentId"]!!.jsonPrimitive.content)
        check((media["contentType"] as JsonPrimitive).contentOrNull == "audio/wav")
        val whole = (url.openConnection() as HttpURLConnection).run {
            check(responseCode == 200 && contentType == "audio/wav" && getHeaderField("Access-Control-Allow-Origin") == "*")
            inputStream.use { it.readNBytes(44) }.also { check(String(it, 0, 4) == "RIFF") }
            contentLengthLong
        }
        (url.openConnection() as HttpURLConnection).run {
            setRequestProperty("Range", "bytes=1000-1999")
            check(responseCode == 206 && getHeaderField("Content-Range") == "bytes 1000-1999/$whole")
            check(inputStream.use { it.readBytes() }.size == 1000)
        }
        Song(++items, media, (whole - 44) * 1000 / BYTES_PER_SECOND, plays)
    }.onFailure { asked += "FAILED: $it" }.getOrNull()

    companion object {
        const val BYTES_PER_SECOND = 44_100 * 4
        private val PASSWORD = "only for this test".toCharArray()

        /** Signed by itself and made here, as a TV makes its own. */
        private val certificate: File by lazy {
            val file = File.createTempFile("fake-tv", ".p12").apply { delete(); deleteOnExit() }
            val tool = File(System.getProperty("java.home"), "bin/keytool").path
            val made = ProcessBuilder(
                tool, "-genkeypair", "-alias", "tv", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=fake-tv",
                "-storetype", "PKCS12", "-keystore", file.path, "-storepass", String(PASSWORD),
            ).redirectErrorStream(true).start()
            check(made.waitFor(120, TimeUnit.SECONDS) && made.exitValue() == 0) { made.inputStream.bufferedReader().readText() }
            file
        }
    }
}
