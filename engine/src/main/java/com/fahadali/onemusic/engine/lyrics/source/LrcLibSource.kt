package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.artistForLyricsSearch
import com.fahadali.onemusic.engine.lyrics.forLyricsSearch
import com.fahadali.onemusic.engine.lyrics.parse.Lrc
import com.fahadali.onemusic.engine.lyrics.parse.lyricsJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.math.abs

/**
 * Lyrics from LRCLIB (lrclib.net): a free, key-less, community lyrics database.
 *
 * Two calls: an exact `get` keyed on artist + title + duration, and a fuzzy `search` when that misses (YouTube Music titles carry
 * "(From ...)" and "| Official Video" noise that the exact endpoint won't match). Answers are line-synced `[mm:ss.xx]` LRC; LRCLIB has
 * no word-level timing, so a line lights up whole.
 *
 * Where LRCLIB has only the plain words of a song (`plainLyrics`, no `syncedLyrics`), those are the answer: plain lines, which a timed
 * answer from another source still beats.
 */
class LrcLibSource(
    private val http: LyricsHttp = LyricsHttp(),
    private val baseUrl: String = BASE_URL,
) : LyricsSourceClient {

    override val source = LyricsSource.LRCLIB

    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
        val title = track.title.forLyricsSearch().clean()
        val artist = track.artist.artistForLyricsSearch().clean()
        if (title.isBlank()) return null
        val seconds = (track.durationMs / 1000).toInt()

        // The exact lookup needs the length; without it only the search can match.
        val exact = if (seconds > 0) exactMatch(title, artist, seconds) else null
        if (exact?.isInstrumental() == true) return null
        exact?.text("syncedLyrics")?.let(::synced)?.let { return it }

        val hits = search(title, artist).filterNot { it.isInstrumental() }
        closest(hits.filter { it.text("syncedLyrics") != null }, seconds)
            ?.text("syncedLyrics")?.let(::synced)?.let { return it }

        val plain = exact?.text("plainLyrics") ?: closest(hits.filter { it.text("plainLyrics") != null }, seconds)?.text("plainLyrics")
        return plain?.let(::plainLines)
    }

    private suspend fun exactMatch(title: String, artist: String, seconds: Int): JsonObject? {
        val url = "$baseUrl/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .addQueryParameter("duration", seconds.toString())
            .build()
        val body = http.get(url.toString()) ?: return null
        return runCatching { lyricsJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
    }

    private suspend fun search(title: String, artist: String): List<JsonObject> {
        val url = "$baseUrl/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .build()
        val body = http.get(url.toString()) ?: return emptyList()
        val hits = runCatching { lyricsJson.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return emptyList()
        return hits.mapNotNull { it as? JsonObject }
    }

    /**
     * The hit closest in length to what is playing: the same song in a different edit would drift otherwise. With the length known, a
     * hit more than [DURATION_TOLERANCE_SECONDS] away is another recording and is not taken.
     */
    private fun closest(hits: List<JsonObject>, seconds: Int): JsonObject? {
        if (seconds <= 0) return hits.firstOrNull()
        return hits
            .map { it to abs((it.number("duration") ?: Double.MAX_VALUE) - seconds) }
            .filter { (_, distance) -> distance <= DURATION_TOLERANCE_SECONDS }
            .minByOrNull { (_, distance) -> distance }
            ?.first
    }

    private fun synced(lrc: String): List<LyricLine>? = Lrc.parse(lrc).takeIf { lines -> lines.any { !it.isGap } }

    private fun plainLines(text: String): List<LyricLine>? =
        text.lineSequence().map(String::trim).filter(String::isNotEmpty).map { LyricLine(0L, it) }.toList().ifEmpty { null }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.isInstrumental(): Boolean = (this["instrumental"] as? JsonPrimitive)?.booleanOrNull == true

    /**
     * YouTube Music titles are noisy — "(From "A Film")", "| Official Video", "(Lyrical)" — and LRCLIB matches on the plain song
     * name.
     */
    private fun String.clean(): String = this
        .replace(NOISE, " ")
        .substringBefore(" | ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { this }

    companion object {
        const val BASE_URL = "https://lrclib.net/api"

        /** How far a search hit's length may be from the playing song's. */
        const val DURATION_TOLERANCE_SECONDS = 15.0

        private val NOISE = Regex(
            """\((?:from|feat\.?|official|lyrical|video|audio|remix)[^)]*\)|\[[^]]*]|""" +
                """\b(?:official (?:video|audio|music video)|lyrical|full song|4k video)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
