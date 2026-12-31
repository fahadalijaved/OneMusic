package com.fahadali.onemusic.engine.playback.stream

import android.net.Uri

/**
 * The one place OneMusic's own address for a YouTube track is written and read: `onemusic-src://watch?v=<id>`.
 *
 * A queue item for a YouTube track carries this address, never a stream URL: stream URLs expire within hours, and a queue saved
 * today is played tomorrow. The data source chain asks a [StreamSource] for the real stream the moment bytes are needed (and only
 * then: a track the song cache holds in full is never resolved at all). The cache keys an entry by the `v` parameter alone.
 */
object YouTubeUris {

    /** The scheme of every address built here. Nothing else in the app writes it. */
    const val SCHEME = "onemusic-src"

    /** The host of a track's address. */
    const val WATCH = "watch"

    private const val VIDEO_ID = "v"
    private const val PREFIX = "$SCHEME://$WATCH?"
    private val ID = Regex("[A-Za-z0-9_-]{11}")

    /** Whether [id] looks like a YouTube video id (eleven characters of A-Z, a-z, 0-9, `-` and `_`). */
    fun isVideoId(id: String?): Boolean = id != null && ID.matches(id)

    /** The address of [videoId], as text. */
    fun watchString(videoId: String): String {
        require(isVideoId(videoId)) { "not a video id" }
        return PREFIX + VIDEO_ID + "=" + videoId
    }

    /** The address of [videoId]. */
    fun watch(videoId: String): Uri = Uri.parse(watchString(videoId))

    /** The video id [uri] names, or null when it is not one of these addresses (or names no valid id). */
    fun videoIdOf(uri: Uri?): String? {
        if (uri == null || uri.scheme != SCHEME || uri.host != WATCH) return null
        return uri.getQueryParameter(VIDEO_ID)?.takeIf(::isVideoId)
    }

    /** As [videoIdOf], for the address as text (read without Android's Uri, so plain JVM code and tests can use it). */
    fun videoIdOf(uri: String?): String? {
        if (uri == null || !uri.startsWith(PREFIX)) return null
        val query = uri.substring(PREFIX.length).substringBefore('#')
        return query.split('&')
            .firstOrNull { it.startsWith("$VIDEO_ID=") }
            ?.substringAfter('=')
            ?.takeIf(::isVideoId)
    }
}
