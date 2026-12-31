package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.youtube.innertube.PlayerClient
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/**
 * Pulls a resolved stream onto disk, carrying on from where an earlier transfer stopped.
 *
 * Two things here are not obvious and both are load-bearing:
 *
 *  - **Bounded ranges, not one long GET.** googlevideo paces a continuous response down to roughly playback speed, against line rate
 *    for the same bytes asked for as ranges: a four-minute song saves in a second instead of four minutes. The same finding the
 *    player's chunked data source exists for.
 *  - **The client's own headers.** googlevideo bakes the identity that minted a URL into it and compares that against the headers of
 *    the request that comes back for the bytes; fetching with anything else is a 403. So each range is dressed as whatever the URL
 *    says made it ([headersFor]).
 *
 * Resuming is a range that starts at the partial's length (`Range: bytes=N-…`): the caller checks that the stream is the same one
 * (same itag and length) before asking for it, and never appends one stream to another.
 *
 * Sequential rather than parallel: ranges are served at line rate, and a typical AAC song is four megabytes.
 */
class Downloader(
    private val client: () -> OkHttpClient = { Http.client },
    private val headersFor: (String) -> Map<String, String> = { StreamResolver.mediaHeadersFor(it) },
    private val rangeBytesFor: (String) -> Long = { PlayerClient.rangeBytesFor(it) },
    private val onRefused: (url: String, code: Int) -> Unit = { url, code -> StreamResolver.onPlaybackRefused(url, code) },
    private val chunkBytes: Long = CHUNK_BYTES,
) {

    /**
     * Fetches [url] from byte [from] to its end ([total] bytes in all) into [sink], which already holds the first [from] bytes.
     *
     * @param reresolve asks for a fresh URL of the same stream after a refusal; called at most once. Its length must still be
     *   [total], or the transfer fails rather than splicing two streams together.
     * @param beforeChunk runs before every range (at most [CHUNK_BYTES] apart): the space check and the yield to playback.
     * @param onProgress the bytes on disk and the total, at most every [PROGRESS_STEP] bytes and once at the end. Cheap callers only.
     * @return the bytes on disk at the end, which is [total].
     */
    suspend fun fetch(
        url: String,
        total: Long,
        from: Long,
        sink: OutputStream,
        reresolve: suspend () -> String,
        beforeChunk: suspend (position: Long) -> Unit = {},
        onProgress: (written: Long, total: Long) -> Unit = { _, _ -> },
    ): Long = coroutineScope {
        require(total > 0) { "no length to fetch" }
        // A blocked read does not see a cancellation: the call in flight is cancelled from beside it, which ends the read at once.
        val inFlight = AtomicReference<Call?>()
        val guard = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                inFlight.get()?.cancel()
            }
        }
        try {
            fetchRanges(url, total, from, sink, reresolve, beforeChunk, onProgress, inFlight)
        } catch (e: IOException) {
            // A read ended by the guard is a cancellation, not a network failure.
            ensureActive()
            throw e
        } finally {
            guard.cancel()
        }
    }

    private suspend fun fetchRanges(
        url: String,
        total: Long,
        from: Long,
        sink: OutputStream,
        reresolve: suspend () -> String,
        beforeChunk: suspend (position: Long) -> Unit,
        onProgress: (written: Long, total: Long) -> Unit,
        inFlight: AtomicReference<Call?>,
    ): Long {
        var current = url
        var position = from.coerceIn(0, total)
        var reresolved = false
        var reported = position
        val buffer = ByteArray(BUFFER_BYTES)
        val context = coroutineContext

        while (position < total) {
            coroutineContext.ensureActive()
            beforeChunk(position)
            val length = minOf(chunkBytes, rangeBytesFor(current).coerceAtLeast(1L), total - position)
            val response = open(current, position, length, inFlight) { context.isActive }

            // A URL that served before and now refuses means the identity behind it was stood down, not that the song is gone:
            // resolve once more and carry on from the same byte.
            if (response.code in REFUSAL_CODES) {
                response.close()
                onRefused(current, response.code)
                if (reresolved) throw IOException("Download refused after ${position}B (HTTP ${response.code})")
                reresolved = true
                TrackLog.w(TAG, "resolving again after HTTP ${response.code} at $position")
                current = reresolve()
                val again = contentLength(current)
                if (again != total) throw IOException("The stream changed mid-download")
                continue
            }

            response.use {
                if (it.code !in 200..299) throw IOException("Download failed (HTTP ${it.code})")
                // A 200 to a range from a server that ignored it would write the file's start into its middle.
                if (it.code == 200 && position > 0) throw IOException("The server ignored the range")
                val source = it.body.byteStream()
                var readForChunk = 0L
                while (readForChunk < length) {
                    coroutineContext.ensureActive()
                    val wanted = minOf(buffer.size.toLong(), length - readForChunk).toInt()
                    val read = source.read(buffer, 0, wanted)
                    if (read == -1) break
                    sink.write(buffer, 0, read)
                    readForChunk += read
                    position += read
                    if (position - reported >= PROGRESS_STEP) {
                        reported = position
                        onProgress(position, total)
                    }
                }
                // A range that stops short is asked again for what is left; one that yields nothing would loop for ever.
                if (readForChunk == 0L) throw IOException("Download stalled at ${position}B")
            }
        }
        sink.flush()
        onProgress(position, total)
        return position
    }

    /**
     * How many bytes the whole stream is: `clen` on every progressive googlevideo URL (no request at all), else the total of a
     * one-byte range's `Content-Range`. Null when neither says. IO thread.
     */
    fun contentLength(url: String): Long? {
        url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
        return runCatching {
            open(url, 0, 1).use { response ->
                response.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()?.takeIf { it > 0 }
            }
        }.onFailure {
            if (it is CancellationException) throw it
            TrackLog.w(TAG, "could not measure the stream: ${it.message}")
        }.getOrNull()
    }

    private fun open(
        url: String,
        position: Long,
        length: Long,
        inFlight: AtomicReference<Call?>? = null,
        active: () -> Boolean = { true },
    ): Response {
        val call = client().newCall(
            Request.Builder()
                .url(url)
                .header("Range", "bytes=$position-${position + length - 1}")
                .apply { headersFor(url).forEach { (name, value) -> header(name, value) } }
                .build(),
        )
        inFlight?.set(call)
        // Cancelled between the check and the call: the guard has run already, so the call is cancelled here.
        if (!active()) call.cancel()
        return call.execute()
    }

    /** A container a file can be kept in, named for what its opening bytes are rather than for what the source called it. */
    enum class Container(val extension: String, val mimeType: String) {
        FLAC("flac", "audio/flac"),
        WAV("wav", "audio/x-wav"),
        MP4("m4a", "audio/mp4"),
        MP3("mp3", "audio/mpeg"),
        ADTS("aac", "audio/aac"),
        OGG("ogg", "audio/ogg"),
        WEBM("webm", "audio/webm"),
    }

    /** What the opening bytes of a file say it is. */
    sealed interface Probe {
        /** Audio, in [container], [totalBytes] long when known. */
        data class File(val container: Container, val totalBytes: Long?) : Probe

        /** An index of the audio rather than the audio: HLS, or DASH when [dash]. */
        data class Manifest(val dash: Boolean) : Probe
    }

    companion object {
        private const val TAG = "OM/Download"

        /** The range size read-ahead settled on: large enough to amortise, small enough to stop promptly. */
        const val CHUNK_BYTES = 2L * 1024 * 1024

        /** Progress is reported at most this often, in bytes. */
        const val PROGRESS_STEP = 256L * 1024

        private const val BUFFER_BYTES = 64 * 1024

        private val REFUSAL_CODES = setOf(403, 404, 410, 416)

        /** The itag a googlevideo URL names, or 0. */
        fun itagOf(url: String): Int = url.toHttpUrlOrNull()?.queryParameter("itag")?.toIntOrNull() ?: 0

        /**
         * What [head] (a file's first bytes) is, by its magic numbers; [contentType] and [statedCodec] break ties only where the bytes
         * cannot. Null when it is no audio container anything here can keep.
         */
        fun sniff(head: ByteArray, contentType: String, statedCodec: String?, totalBytes: Long?): Probe? {
            val type = contentType.lowercase()
            // Read byte for byte, so a UTF-8 byte-order mark arrives as its three Latin-1 characters.
            val text = String(head, Charsets.ISO_8859_1).removePrefix("ï»¿").trimStart()
            if ("mpegurl" in type || text.startsWith("#EXTM3U")) return Probe.Manifest(dash = false)
            if ("dash+xml" in type || "<MPD" in text) return Probe.Manifest(dash = true)
            return containerOf(head, statedCodec)?.let { Probe.File(it, totalBytes) }
        }

        private fun containerOf(head: ByteArray, statedCodec: String?): Container? {
            fun at(offset: Int, ascii: String) = head.size >= offset + ascii.length &&
                ascii.indices.all { head[offset + it] == ascii[it].code.toByte() }
            return when {
                at(0, "fLaC") -> Container.FLAC
                at(0, "RIFF") && at(8, "WAVE") -> Container.WAV
                at(4, "ftyp") -> Container.MP4
                at(0, "OggS") -> Container.OGG
                head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
                    head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte() -> Container.WEBM
                // An ID3 tag can run to megabytes of artwork: MP3 is what nearly always sits behind one.
                at(0, "ID3") -> if (statedCodec.equals("aac", ignoreCase = true)) Container.ADTS else Container.MP3
                head.size >= 2 && head[0] == 0xFF.toByte() -> {
                    val second = head[1].toInt() and 0xFF
                    when {
                        second and 0xF6 == 0xF0 -> Container.ADTS
                        second and 0xE0 == 0xE0 && second and 0x06 != 0 -> Container.MP3
                        else -> null
                    }
                }
                else -> null
            }
        }
    }
}
