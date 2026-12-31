package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.parse.findArray
import com.fahadali.onemusic.engine.lyrics.parse.objectsNamed
import com.fahadali.onemusic.engine.lyrics.parse.youtubeStrings
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.youtube.innertube.Innertube
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The lyrics YouTube Music shows in its own Lyrics tab, for the exact video playing (so never the wrong edit). Asked through the
 * engine's own client ([Innertube]); needs only the video id, so it starts at once.
 *
 * The watch page (`next`) names the Lyrics tab's page. That page asked as the Android Music client ([Innertube.browseMobile]) carries
 * timed lines (`timedLyricsModel`) where YouTube has them; asked as the web client it carries only the plain words. So the phone's
 * answer is read first, for timed lines and then for plain ones, and the web page is the last resort.
 */
class YouTubeMusicSource(private val api: Api = InnertubeApi) : LyricsSourceClient {

    /** The three YouTube Music calls this needs; [InnertubeApi] in the app, a stand-in in tests. */
    interface Api {
        suspend fun next(videoId: String): JsonObject

        suspend fun browseMobile(browseId: String, params: String?): JsonObject

        suspend fun browse(browseId: String, params: String?): JsonObject
    }

    /** The engine's own Innertube client. */
    object InnertubeApi : Api {
        override suspend fun next(videoId: String) = Innertube.next(videoId)

        override suspend fun browseMobile(browseId: String, params: String?) = Innertube.browseMobile(browseId, params)

        override suspend fun browse(browseId: String, params: String?) = Innertube.browse(browseId, params)
    }

    override val source = LyricsSource.YOUTUBE_MUSIC

    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
        val videoId = track.videoId?.takeIf(YouTubeUris::isVideoId) ?: return null
        val next = api.next(videoId)
        val tabs = next.objectsNamed("tabRenderer").toList()
        val endpoint = tabs.firstOrNull { tab -> tab.youtubeStrings().any { it.equals("Lyrics", ignoreCase = true) } }
            ?.objectsNamed("browseEndpoint")?.firstOrNull()
            // The tabs are Up next, Lyrics, Related: the second one when its title is not in English.
            ?: tabs.drop(1).firstNotNullOfOrNull { it.objectsNamed("browseEndpoint").firstOrNull() }
            ?: return null
        val browseId = (endpoint["browseId"] as? JsonPrimitive)?.contentOrNull ?: return null
        // A watch page with no lyrics names no lyrics page (`MPLYt…` is the Lyrics tab's own kind).
        if (!browseId.startsWith(LYRICS_BROWSE_PREFIX)) return null
        val params = (endpoint["params"] as? JsonPrimitive)?.contentOrNull

        // The phone's page failing is not the end: the web page still has the plain words.
        val mobile = try {
            api.browseMobile(browseId, params)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        mobile?.let(::timedLyrics)?.let { return it }
        mobile?.let(::plainLyrics)?.let { return it }
        return plainLyrics(api.browse(browseId, params))
    }

    companion object {
        private const val LYRICS_BROWSE_PREFIX = "MPLY"

        /** YouTube Music's timed lyrics, where the page has them. */
        fun timedLyrics(page: JsonObject): List<LyricLine>? {
            val data = findArray(page, "timedLyricsData") ?: return null
            return data.mapNotNull { element ->
                val line = element as? JsonObject ?: return@mapNotNull null
                val text = (line["lyricLine"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (text.isEmpty()) return@mapNotNull null
                val cue = line["cueRange"] as? JsonObject
                val start = (cue?.get("startTimeMilliseconds") as? JsonPrimitive)
                    ?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                val end = (cue?.get("endTimeMilliseconds") as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                LyricLine(start, text, sungUntilMs = end)
            }.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
        }

        /** The untimed description shelf the web client gets. */
        fun plainLyrics(page: JsonObject): List<LyricLine>? {
            val shelf = page.objectsNamed("musicDescriptionShelfRenderer").firstOrNull() ?: return null
            val text = shelf["description"]?.youtubeStrings()?.joinToString("").orEmpty().trim()
            return text.lineSequence().map(String::trim).filter(String::isNotEmpty)
                .map { LyricLine(0L, it) }.toList().takeIf { it.isNotEmpty() }
        }
    }
}
