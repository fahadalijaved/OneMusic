package com.fahadali.onemusic.engine.playback.stream.status

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.playback.stream.StreamEvents
import com.fahadali.onemusic.engine.playback.stream.StreamInfo

/**
 * What the network did for each YouTube track: the bytes read and the time a read was open, the search for its stream (how long the
 * player waited, the resolver's steps) and what the stream turned out to be. The status producer reads it ([read]) for the current
 * song; the data source chain and the resolver write it, on their own threads.
 *
 * Every request for a track's stream carries a [Tag] (its DataSpec's customData, put on where the address is resolved), so the
 * reads of the song playing are told apart from read-ahead's reads of the next one, which go through the same client.
 */
@OptIn(UnstableApi::class)
class StreamTraffic(private val clock: () -> Long) : TransferListener, StreamEvents.Listener {

    /** The mark on a track's requests. */
    class Tag(val videoId: String)

    private class Track {
        var bytes = 0L
        var open = 0
        var activeSince = 0L
        var activeTotal = 0L
        var firstByteAt = -1L

        var resolving = 0
        var askedAt = 0L
        var stepsThisAsk = false
        var resolveMs = -1L
        var remembered = false
        val steps = ArrayList<ResolveStep>(3)
        var askMs = 0L
        var checkMs = 0L
        var extractMs = 0L

        var itag = 0
        var client: String? = null
        var sizeBytes = 0L
        var kbps = 0
        var mime: String? = null
        var via: String? = null

        val idle: Boolean get() = open == 0 && resolving == 0
    }

    private val lock = Any()
    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>): Boolean = size > KEPT && eldest.value.idle
    }

    private fun track(videoId: String): Track = tracks.getOrPut(videoId) { Track() }

    // The address being resolved (StreamingMediaSources).

    /** The player asked for [videoId]'s stream. */
    fun resolveStarted(videoId: String) {
        synchronized(lock) {
            val t = track(videoId)
            if (t.resolving++ == 0) {
                t.askedAt = clock()
                t.stepsThisAsk = false
            }
        }
    }

    /** The ask for [videoId]'s stream ended, with [url] when it found one. */
    fun resolveFinished(videoId: String, url: String?) {
        synchronized(lock) {
            val t = track(videoId)
            t.resolving = (t.resolving - 1).coerceAtLeast(0)
            if (t.resolving > 0) return
            val took = clock() - t.askedAt
            val remembered = !t.stepsThisAsk && took < REMEMBERED_MS
            // A remembered address after a real search keeps that search's figures: they are the ones worth showing.
            if (!remembered || t.resolveMs < 0) {
                t.resolveMs = took
                t.remembered = remembered
            }
            t.steps.clear()
            if (url != null) {
                queryParam(url, "itag")?.toIntOrNull()?.let { t.itag = it }
                queryParam(url, "clen")?.toLongOrNull()?.let { t.sizeBytes = it }
                queryParam(url, "c")?.let { t.client = it }
                queryParam(url, "mime")?.let { t.mime = it }
            }
        }
    }

    // The resolver's steps and picks (StreamEvents).

    override fun stepStarted(videoId: String, step: ResolveStep) {
        synchronized(lock) {
            val t = track(videoId)
            if (!t.stepsThisAsk && t.resolving > 0) {
                // The first step of a new search: the last one's breakdown goes.
                t.askMs = 0
                t.checkMs = 0
                t.extractMs = 0
            }
            if (t.resolving > 0) t.stepsThisAsk = true
            t.steps.add(step)
        }
    }

    override fun stepFinished(videoId: String, step: ResolveStep, tookMs: Long) {
        synchronized(lock) {
            val t = track(videoId)
            val i = t.steps.lastIndexOf(step)
            if (i >= 0) t.steps.removeAt(i)
            when (step) {
                ResolveStep.ASKING -> t.askMs += tookMs
                ResolveStep.CHECKING -> t.checkMs += tookMs
                ResolveStep.EXTRACTING -> t.extractMs += tookMs
            }
        }
    }

    override fun picked(info: StreamInfo) {
        synchronized(lock) {
            val t = track(info.videoId)
            if (info.kbps > 0) t.kbps = info.kbps
            t.mime = info.mimeType.substringBefore(';').trim().ifEmpty { t.mime }
            t.via = info.via
        }
    }

    // Reads (the HTTP client's transfer listener).

    private fun videoIdOf(spec: DataSpec): String? = (spec.customData as? Tag)?.videoId

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        val id = videoIdOf(dataSpec) ?: return
        synchronized(lock) {
            val t = track(id)
            if (t.open++ == 0) t.activeSince = clock()
        }
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        val id = videoIdOf(dataSpec) ?: return
        synchronized(lock) {
            val t = track(id)
            t.bytes += bytesTransferred
            if (t.firstByteAt < 0) t.firstByteAt = clock()
        }
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        val id = videoIdOf(dataSpec) ?: return
        synchronized(lock) {
            val t = track(id)
            if (t.open == 0) return
            if (--t.open == 0) t.activeTotal += clock() - t.activeSince
        }
    }

    /** What is known about [videoId] now, into [out] (reused, so reading it allocates nothing). */
    fun read(videoId: String, out: TrafficReading) {
        synchronized(lock) {
            val t = tracks[videoId]
            if (t == null) {
                out.clear()
                return
            }
            val now = clock()
            out.bytes = t.bytes
            out.activeMs = t.activeTotal + if (t.open > 0) now - t.activeSince else 0L
            out.transferring = t.open > 0
            out.firstByteAtMs = t.firstByteAt
            out.resolving = t.resolving > 0
            out.resolvingForMs = if (t.resolving > 0) now - t.askedAt else 0L
            out.step = t.steps.lastOrNull()
            out.resolveMs = t.resolveMs
            out.remembered = t.remembered
            out.askMs = t.askMs
            out.checkMs = t.checkMs
            out.extractMs = t.extractMs
            out.itag = t.itag
            out.client = t.client
            out.sizeBytes = t.sizeBytes
            out.kbps = t.kbps
            out.mime = t.mime
            out.via = t.via
        }
    }

    /** A new play of [videoId] starts: the first-byte mark is cleared (its bytes and searches stay, for the data used). */
    fun startPlay(videoId: String) {
        synchronized(lock) {
            track(videoId).firstByteAt = -1L
        }
    }

    companion object {
        /** Tracks kept: the current one, the next, and a few played. */
        private const val KEPT = 12

        /** An ask answered faster than this with no step of its own came from the resolver's memory. */
        const val REMEMBERED_MS = 50L

        /** [name]'s value in [url]'s query, decoded; null when absent. Plain parsing, so it runs anywhere. */
        fun queryParam(url: String, name: String): String? {
            val q = url.indexOf('?').takeIf { it >= 0 } ?: return null
            var i = q + 1
            while (i < url.length) {
                val end = url.indexOf('&', i).let { if (it < 0) url.length else it }
                val eq = url.indexOf('=', i)
                if (eq in i until end && url.regionMatches(i, name, 0, name.length) && eq - i == name.length) {
                    return runCatching { java.net.URLDecoder.decode(url.substring(eq + 1, end), "UTF-8") }.getOrNull()
                }
                i = end + 1
            }
            return null
        }
    }
}

/** One reading of [StreamTraffic] for a track; reused between readings. */
class TrafficReading {
    var bytes = 0L
    var activeMs = 0L
    var transferring = false
    var firstByteAtMs = -1L
    var resolving = false
    var resolvingForMs = 0L
    var step: ResolveStep? = null
    var resolveMs = -1L
    var remembered = false
    var askMs = 0L
    var checkMs = 0L
    var extractMs = 0L
    var itag = 0
    var client: String? = null
    var sizeBytes = 0L
    var kbps = 0
    var mime: String? = null
    var via: String? = null

    fun clear() {
        bytes = 0
        activeMs = 0
        transferring = false
        firstByteAtMs = -1
        resolving = false
        resolvingForMs = 0
        step = null
        resolveMs = -1
        remembered = false
        askMs = 0
        checkMs = 0
        extractMs = 0
        itag = 0
        client = null
        sizeBytes = 0
        kbps = 0
        mime = null
        via = null
    }
}
