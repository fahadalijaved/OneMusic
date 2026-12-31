package com.fahadali.onemusic.engine.playback.stream

import java.util.concurrent.ConcurrentHashMap

/**
 * What each track was last actually served from, keyed by media id.
 *
 * The resolving data source is the only place that knows: everything above it sees `onemusic-src://` addresses and everything below
 * it sees bytes. Recorded on every resolve, so the entry is never a stale claim about a track that has since moved to another stream:
 * the last write is what is playing.
 */
object StreamContainer {

    private val serving = ConcurrentHashMap<String, String>()

    /** Records that [mediaId] is being served from [url]. */
    fun served(mediaId: String, url: String) {
        // Bounded rather than pruned: nothing here is a promise, so the cheap eviction is the right one.
        if (serving.size >= MAX_REMEMBERED && !serving.containsKey(mediaId)) serving.clear()
        serving[mediaId] = url
    }

    /** The URL [mediaId] was last served from, if it was this run. */
    fun servedUrl(mediaId: String): String? = serving[mediaId]

    /** Forgets everything (tests, or a cache clear). */
    fun clear() = serving.clear()

    const val MAX_REMEMBERED = 64
}

/** How many leading bytes [cachedContainerOf] needs to tell the containers apart. */
const val CONTAINER_MAGIC_BYTES = 12

/**
 * The file extension and MIME type of a cached stream, from its first [CONTAINER_MAGIC_BYTES]: WebM, MP4 (filed as m4a) or FLAC.
 * Null for anything else (a manifest, an unknown container, too few bytes), which is refused rather than misnamed.
 */
fun cachedContainerOf(magic: ByteArray): Pair<String, String>? {
    if (magic.size < CONTAINER_MAGIC_BYTES) return null
    fun ascii(from: Int, to: Int) = String(magic, from, to - from, Charsets.US_ASCII)
    return when {
        magic[0] == 0x1A.toByte() && magic[1] == 0x45.toByte() &&
            magic[2] == 0xDF.toByte() && magic[3] == 0xA3.toByte() -> "webm" to "audio/webm"
        ascii(4, 8) == "ftyp" -> "m4a" to "audio/mp4"
        ascii(0, 4) == "fLaC" -> "flac" to "audio/flac"
        else -> null
    }
}
