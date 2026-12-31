package com.fahadali.onemusic.engine.playback.stream

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.youtube.innertube.PlayerClient
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import java.io.InterruptedIOException

/**
 * Fetches a stream as a run of bounded ranges instead of one open-ended read.
 *
 * googlevideo paces a continuous response down to roughly playback speed: ask for a whole track in one request and it arrives at
 * about 15 kB/s, barely ahead of the rate it is played at. Ask for the same bytes as bounded ranges and each is served at line rate:
 *
 * ```
 *   GET (unbounded)               15.5 kB/s
 *   Range: bytes=0-2097151         5.7 MB/s
 * ```
 *
 * That is the difference between a player that can build a buffer and one that only just keeps up, and why a stall never recovers
 * into a cushion: there is no spare bandwidth to catch up with.
 *
 * Read-ahead fills the song cache the same way. This puts the player's own reads on the same footing, which matters for the track
 * playing now: read-ahead never touches it (Media3 lets one writer hold a cache entry), so without this it is the one track that
 * always streams throttled.
 *
 * Transparent to everything above it: the cache sees one continuous stream of the length it asked for. Bounded requests are split
 * too, so no caller asks for more than [rangeBytesFor] allows for the URL's client. A refusal of a range goes back to whoever minted
 * the URL ([refused], [StreamResolver.onPlaybackRefused]), which stops handing out a dead URL.
 */
@OptIn(UnstableApi::class)
class ChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long,
    private val rangeBytesFor: (String) -> Long = { PlayerClient.rangeBytesFor(it) },
    private val refused: (url: String, responseCode: Int) -> Unit = StreamResolver::onPlaybackRefused,
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var rangeBytes = chunkBytes

    /** Set when the request can't be improved on, and is simply forwarded. */
    private var passthrough = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    /**
     * The total size has to be known up front, or there is no saying where the last range ends. Every progressive googlevideo URL
     * carries it as `clen`, which costs nothing to read; anything else is forwarded as it is.
     */
    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        position = dataSpec.position

        val total = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()
        if (total == null) {
            passthrough = true
            chunkOpen = true
            try {
                return upstream.open(dataSpec)
            } catch (e: Exception) {
                if (e !is InterruptedIOException) {
                    val who = dataSpec.uri.host ?: "an unreadable address"
                    TrackLog.w(TAG, "$who refused the stream: ${e.message}")
                    report(dataSpec, e)
                }
                throw e
            }
        }

        passthrough = false
        val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) total else minOf(total, position + dataSpec.length)
        bytesRemaining = (end - position).coerceAtLeast(0L)
        rangeBytes = minOf(chunkBytes, rangeBytesFor(dataSpec.uri.toString())).coerceAtLeast(1L)
        if (bytesRemaining > 0) openChunk()
        return bytesRemaining
    }

    private fun openChunk() {
        val length = minOf(rangeBytes, bytesRemaining)
        val spec = requireNotNull(baseSpec).buildUpon()
            .setPosition(position)
            .setLength(length)
            .build()
        try {
            upstream.open(spec)
        } catch (e: Exception) {
            // A cancelled read (a skip, read-ahead stopped) arrives here too and means nothing.
            if (e !is InterruptedIOException) {
                TrackLog.w(TAG, "range $position-${position + length - 1} refused for ${spec.uri.getQueryParameter("c")}: ${e.message}")
                report(spec, e)
            }
            throw e
        }
        chunkRemaining = length
        chunkOpen = true
    }

    /** Hands a refusal back to whoever minted the URL; anything that is not an HTTP refusal costs nothing here. */
    private fun report(spec: DataSpec, e: Exception) {
        if (e is HttpDataSource.InvalidResponseCodeException) refused(spec.uri.toString(), e.responseCode)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (passthrough) return upstream.read(buffer, offset, length)
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        // A range that ends early is re-opened for the part that did not arrive, which is also how the step to the next range
        // happens. The attempt limit stops a server that has decided to send nothing from spinning here for ever.
        repeat(MAX_EMPTY_RANGES) {
            if (chunkRemaining == 0L) {
                closeChunk()
                openChunk()
            }
            val read = upstream.read(buffer, offset, minOf(length.toLong(), chunkRemaining).toInt())
            if (read != C.RESULT_END_OF_INPUT) {
                position += read
                chunkRemaining -= read
                bytesRemaining -= read
                return read
            }
            chunkRemaining = 0L
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun closeChunk() {
        if (chunkOpen) {
            upstream.close()
            chunkOpen = false
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        closeChunk()
        baseSpec = null
        bytesRemaining = 0L
        chunkRemaining = 0L
    }

    companion object {
        private const val TAG = "OM/Stream"

        /** Enough to ride out a truncated range, not enough to hang on a dead one. */
        const val MAX_EMPTY_RANGES = 3

        /** The largest range asked for; [PlayerClient.rangeBytesFor] narrows it per client. */
        const val STREAM_CHUNK_BYTES = 1L * 1024 * 1024
    }

    /** Wraps [upstream]'s sources so everything opened through it is ranged. */
    class Factory(
        private val upstream: DataSource.Factory,
        private val chunkBytes: Long = STREAM_CHUNK_BYTES,
        private val rangeBytesFor: (String) -> Long = { PlayerClient.rangeBytesFor(it) },
        private val refused: (url: String, responseCode: Int) -> Unit = StreamResolver::onPlaybackRefused,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource(), chunkBytes, rangeBytesFor, refused)
    }
}
