package com.fahadali.onemusic.engine.cast

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Where a TV fetches the songs it is told to play: a small web server on this phone, there only while something is played on a TV. It
 * answers that TV alone ([allowed]), and only for what was handed to it ([song], [picture]), each at an address nobody can guess.
 *
 * Songs are read the way the player reads them ([sources]), so a download is taken from its file, a song in the cache from there, and one
 * from YouTube Music from wherever its stream is at the moment.
 */
@OptIn(UnstableApi::class)
class CastServer(
    private val sources: DataSource.Factory,
    /** The covers of songs on the phone. */
    private val pictures: (Uri) -> InputStream?,
) : Closeable {

    private sealed interface Thing
    private class SongFile(val uri: Uri, val type: String) : Thing
    private class Picture(val uri: Uri) : Thing

    /** What a file is: its first bytes, and its length when that is known. */
    class Look(val head: ByteArray, val length: Long?)

    private val things = ConcurrentHashMap<String, Thing>()
    private val random = SecureRandom()
    private var door: ServerSocket? = null
    private var at = ""
    @Volatile private var allowed: InetAddress? = null

    /** A few at a time are plenty for one TV; the rest are turned away at the door. */
    private val rooms = ThreadPoolExecutor(0, ROOMS, 10, TimeUnit.SECONDS, SynchronousQueue()) { work -> Thread(work, "cast-server").apply { isDaemon = true } }

    /** Opens on [here], the phone's address on the TV's network, for [there], the TV. Open already, it stays where it is. */
    fun open(here: InetAddress, there: InetAddress): Boolean {
        allowed = there
        door?.let { if (!it.isClosed && it.inetAddress == here) return true }
        shut()
        val door = runCatching { ServerSocket(0, 8, here) }.getOrNull() ?: return false
        this.door = door
        val name = here.hostAddress.orEmpty().substringBefore('%')
        at = "http://${if (':' in name) "[$name]" else name}:${door.localPort}/"
        thread(isDaemon = true, name = "cast-door") {
            while (true) {
                val caller = try {
                    door.accept()
                } catch (_: IOException) {
                    break
                }
                runCatching { rooms.execute { caller.use(::serve) } }.onFailure { caller.close() }
            }
        }
        return true
    }

    private fun shut() {
        runCatching { door?.close() }
        door = null
    }

    /** Shut for now: [open] opens it again. */
    override fun close() {
        shut()
        things.clear()
    }

    private fun put(thing: Thing): String {
        val name = ByteArray(18).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        things[name] = thing
        return at + name
    }

    /** The address of the song at [uri], a file of [type], from now on. */
    fun song(uri: Uri, type: String): String = put(SongFile(uri, type))

    fun picture(uri: Uri): String = put(Picture(uri))

    /** Whether [address] was given out here, for a song that may be forgotten by now. */
    fun isOurs(address: String): Boolean = at.isNotEmpty() && address.startsWith(at)

    /** Forgets everything but what is at [addresses]. */
    fun keep(addresses: Set<String>) {
        val names = addresses.mapTo(HashSet()) { it.substringAfterLast('/') }
        things.keys.retainAll(names)
    }

    /** What the song at [uri] is. Reads its beginning, so not on the main thread; null when it cannot be read. */
    fun look(uri: Uri): Look? {
        val source = sources.createDataSource()
        return try {
            val length = source.open(DataSpec(uri))
            val head = ByteArray(CastFormats.HEAD_BYTES)
            var read = 0
            while (read < head.size) {
                val n = source.read(head, read, head.size - read)
                if (n == C.RESULT_END_OF_INPUT) break
                read += n
            }
            Look(head.copyOf(read), length.takeIf { it != C.LENGTH_UNSET.toLong() })
        } catch (_: Exception) {
            null
        } finally {
            runCatching { source.close() }
        }
    }

    // One caller.

    private fun serve(caller: Socket) {
        if (caller.inetAddress != allowed) return
        caller.soTimeout = PATIENCE_MS
        try {
            val lines = head(BufferedInputStream(caller.getInputStream())) ?: return
            val out = caller.getOutputStream()
            val (method, path) = lines.first().split(' ').let { it[0] to it.getOrElse(1) { "" } }
            val thing = things[path.substringBefore('?').removePrefix("/")]
            when {
                method == "OPTIONS" -> say(out, "204 No Content", "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS", "Access-Control-Allow-Headers" to "Range, Accept-Encoding")
                method != "GET" && method != "HEAD" -> say(out, "405 Method Not Allowed", "Allow" to "GET, HEAD, OPTIONS")
                thing is SongFile -> send(out, thing, lines.firstNotNullOfOrNull(::rangeIn), method == "HEAD")
                thing is Picture -> send(out, thing, method == "HEAD")
                else -> say(out, "404 Not Found")
            }
        } catch (_: Exception) {
            // The TV has hung up (it does as soon as it has enough), or the song cannot be read any further: it asks again.
        }
    }

    /** The lines of a request, without its body; null for something else. */
    private fun head(input: InputStream): List<String>? {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) {
            val c = input.read()
            if (c < 0 || text.length > MAX_HEAD) return null
            text.append(c.toChar())
        }
        return text.trim().lines().map { it.trimEnd('\r') }.takeIf { it.first().endsWith("HTTP/1.1") || it.first().endsWith("HTTP/1.0") }
    }

    private fun say(out: OutputStream, status: String, vararg headers: Pair<String, String>, empty: Boolean = true) {
        val text = StringBuilder("HTTP/1.1 ").append(status).append("\r\n")
        // The player on a TV is a web page of another address: without this it may not read what it fetches.
        text.append("Access-Control-Allow-Origin: *\r\nAccess-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        text.append("Cache-Control: no-store\r\nConnection: close\r\n")
        if (empty) text.append("Content-Length: 0\r\n")
        for ((name, value) in headers) text.append(name).append(": ").append(value).append("\r\n")
        out.write(text.append("\r\n").toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun send(out: OutputStream, song: SongFile, asked: LongRange?, headOnly: Boolean) {
        var range = asked
        var from = range?.first ?: 0L
        val source = sources.createDataSource()
        try {
            fun open() = source.open(DataSpec.Builder().setUri(song.uri).setPosition(from).build())
            val left = try {
                open().let {
                    if (it != C.LENGTH_UNSET.toLong() || range == null) return@let it
                    // How long it is nobody knows, so a part of it cannot be called one: the TV gets the whole.
                    range = null
                    if (from == 0L) return@let it
                    from = 0
                    source.close()
                    open()
                }
            } catch (error: IOException) {
                val past = generateSequence<Throwable>(error) { it.cause }.take(8).any { (it as? androidx.media3.datasource.DataSourceException)?.reason == androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE }
                return say(out, if (past) "416 Range Not Satisfiable" else "503 Service Unavailable")
            }
            val known = left != C.LENGTH_UNSET.toLong()
            if (known && left <= 0 && from > 0) return say(out, "416 Range Not Satisfiable")
            val asksFor = range?.last?.takeIf { it != Long.MAX_VALUE }?.let { it - from + 1 }
            var toSend = if (known) minOf(left, asksFor ?: left) else Long.MAX_VALUE
            val headers = mutableListOf("Content-Type" to song.type, "Accept-Ranges" to if (known) "bytes" else "none")
            if (known) headers += "Content-Length" to "$toSend"
            if (range != null) headers += "Content-Range" to "bytes $from-${from + toSend - 1}/${from + left}"
            say(out, if (range != null) "206 Partial Content" else "200 OK", *headers.toTypedArray(), empty = false)
            if (headOnly) return
            val buffer = ByteArray(BUFFER)
            while (toSend > 0) {
                val n = source.read(buffer, 0, minOf(buffer.size.toLong(), toSend).toInt())
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buffer, 0, n)
                toSend -= n
            }
            out.flush()
        } finally {
            runCatching { source.close() }
        }
    }

    private fun send(out: OutputStream, picture: Picture, headOnly: Boolean) {
        val bytes = runCatching { pictures(picture.uri)?.use(InputStream::readBytes) }.getOrNull() ?: return say(out, "404 Not Found")
        val png = bytes.size > 4 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()
        say(out, "200 OK", "Content-Type" to if (png) "image/png" else "image/jpeg", "Content-Length" to "${bytes.size}", empty = false)
        if (!headOnly) out.write(bytes)
        out.flush()
    }

    companion object {
        private const val ROOMS = 12
        private const val PATIENCE_MS = 30_000
        private const val MAX_HEAD = 16_384
        private const val BUFFER = 64 * 1024

        /** The part of a file a request's [line] asks for, to its end unless it says where to stop; null for any other line. */
        internal fun rangeIn(line: String): LongRange? {
            if (!line.startsWith("Range:", ignoreCase = true)) return null
            val (from, to) = RANGE.matchEntire(line.substringAfter(':').trim())?.destructured ?: return null
            val first = from.toLongOrNull() ?: return null
            val last = if (to.isEmpty()) Long.MAX_VALUE else to.toLongOrNull() ?: return null
            return if (last >= first) first..last else null
        }

        private val RANGE = Regex("bytes=(\\d+)-(\\d*)")
    }
}
