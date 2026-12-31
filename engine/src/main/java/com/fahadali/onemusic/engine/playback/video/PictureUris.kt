package com.fahadali.onemusic.engine.playback.video

import android.net.Uri
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris

/**
 * The addresses of a music video's picture, beside OneMusic's own track address ([YouTubeUris]).
 *
 *  - A queue row playing with its picture keeps its track address and gains a `picture` parameter, the tallest picture to ask
 *    for: `onemusic-src://watch?v=<id>&picture=720`. Everything that reads the track address (the song cache, read-ahead, the
 *    stream status) reads `v` alone and is not affected; the player's media source sees the parameter and merges the picture in
 *    ([VideoMediaSources]).
 *  - The picture itself is `onemusic-src://picture?v=<id>&h=720`. Its host is not the track's, so the song cache, which keys on
 *    track addresses only, never takes its bytes in, and the audio stream source does not answer for it.
 */
object PictureUris {

    /** The host of a picture's own address. */
    const val PICTURE = "picture"

    private const val FLAG = "picture"
    private const val HEIGHT = "h"
    private const val VIDEO_ID = "v"

    /** [trackUri] (a track address) with its picture asked for, at most [maxHeight] tall. */
    fun withPicture(trackUri: String, maxHeight: Int): String = without(trackUri) + "&$FLAG=$maxHeight"

    /** [trackUri] without the picture parameter: the plain track address. */
    fun without(trackUri: String): String {
        val hash = trackUri.indexOf('#').let { if (it < 0) trackUri.length else it }
        val query = trackUri.substring(0, hash)
        val start = query.indexOf('?')
        if (start < 0) return trackUri
        val kept = query.substring(start + 1).split('&').filter { it.isNotEmpty() && !it.startsWith("$FLAG=") }
        return query.substring(0, start + 1) + kept.joinToString("&") + trackUri.substring(hash)
    }

    /** The tallest picture [trackUri] asks for, or null when it is not a track address with its picture. */
    fun pictureHeightOf(trackUri: String?): Int? {
        if (YouTubeUris.videoIdOf(trackUri) == null) return null
        val query = trackUri!!.substringAfter('?', "").substringBefore('#')
        return query.split('&').firstOrNull { it.startsWith("$FLAG=") }?.substringAfter('=')?.toIntOrNull()?.takeIf { it > 0 }
    }

    /** The picture of [videoId], at most [maxHeight] tall. */
    fun picture(videoId: String, maxHeight: Int): String {
        require(YouTubeUris.isVideoId(videoId)) { "not a video id" }
        return "${YouTubeUris.SCHEME}://$PICTURE?$VIDEO_ID=$videoId&$HEIGHT=$maxHeight"
    }

    /** The video id and height a picture address names, or null when [uri] is not one. */
    fun pictureOf(uri: Uri?): Pair<String, Int>? {
        if (uri == null || uri.scheme != YouTubeUris.SCHEME || uri.host != PICTURE) return null
        val id = uri.getQueryParameter(VIDEO_ID)?.takeIf(YouTubeUris::isVideoId) ?: return null
        val height = uri.getQueryParameter(HEIGHT)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return id to height
    }
}
