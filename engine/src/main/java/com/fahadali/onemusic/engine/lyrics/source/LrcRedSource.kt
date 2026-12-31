package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.artistForLyricsSearch
import com.fahadali.onemusic.engine.lyrics.forLyricsSearch
import com.fahadali.onemusic.engine.lyrics.parse.Ttml
import com.fahadali.onemusic.engine.lyrics.parse.lyricsJson
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * lrc.red: word-timed TTML, syllable by syllable, filed by ISRC. The only word-synced source OneMusic asks; off until the listener
 * turns it on.
 *
 * Every document lives at `https://lrc.red/s/{ISRC}.ttml`, so a song whose recording is known (a file's own ISRC tag) costs one
 * request and cannot come back as the wrong edit. Without one, lrc.red's own search (`/search.json?q=`) is asked with the title and
 * artist, and the hits are matched here rather than trusted in order: the search is a free-text one and can rank a remix or a medley
 * above the song itself. See [best].
 *
 * Line-synced entries are TTML too (`lrc:timing="Line"`), which [Ttml] already reads, so one parser covers both. The document's own
 * `<audio lyricOffset>` is ignored: the stamps are written against the release audio, which is what is playing.
 */
class LrcRedSource(
    private val http: LyricsHttp = LyricsHttp(),
    private val baseUrl: String = BASE_URL,
) : LyricsSourceClient {

    override val source = LyricsSource.LRC_RED

    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
        val title = track.title.forLyricsSearch()
        val artist = track.artist.artistForLyricsSearch()
        val known = track.isrc?.let(::documentUrl)
        if (known != null) document(known)?.let { return it }

        // A recording lrc.red doesn't have under the file's own code is still searched for: the same song is often catalogued under
        // a sibling release's code.
        val hit = search(title, artist, track.durationMs) ?: return null
        val found = hit.isrc?.let(::documentUrl)?.takeIf { it != known } ?: return null
        return document(found)
    }

    /** The document for [isrc], when it is a well-formed code (nothing else goes into a path). */
    fun documentUrl(isrc: String): String? =
        isrc.trim().uppercase(Locale.ROOT).takeIf { ISRC.matches(it) }?.let { "${baseUrl}s/$it.ttml" }

    private suspend fun document(url: String): List<LyricLine>? =
        http.get(url, accept = "application/ttml+xml, application/xml, text/xml")
            ?.let(Ttml::parse)?.takeIf { lines -> lines.any { !it.isGap } }

    private suspend fun search(title: String, artist: String, durationMs: Long): Hit? {
        val url = "${baseUrl}search.json".toHttpUrl().newBuilder()
            .addQueryParameter("q", "$title $artist".trim())
            .build()
        val body = http.get(url.toString()) ?: return null
        val hits = runCatching { lyricsJson.decodeFromString<Response>(body) }.getOrNull()?.hits ?: return null
        return best(hits, title, artist, durationMs)
    }

    @Serializable
    data class Response(
        val hits: List<Hit>? = null,
        /** Paging cursor. The first page is all a match is looked for in. */
        val next: String? = null,
    )

    @Serializable
    data class Hit(
        val isrc: String? = null,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val year: Int? = null,
        /** Seconds, fractional. */
        val duration: Double? = null,
    )

    companion object {
        const val BASE_URL = "https://lrc.red/"

        /**
         * How far a hit's length may be from the playing track's. YouTube reports whole seconds, and two cuts of one song (a studio
         * take and a live one) can be within a few seconds of each other: the version words in [best] do most of the work, not this.
         */
        private const val DURATION_TOLERANCE_SECONDS = 3.0

        /** `CC-XXX-YY-NNNNN` without the dashes. */
        private val ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")

        /**
         * The hit that is this recording, or null if none of them is sure to be.
         *
         * A miss here is recoverable (the sources behind this one get their turn) and the wrong words scrolling in time with the
         * right song is not, so every test is a requirement rather than a score:
         *
         *  - the title, outside its brackets and any " - " suffix, is the same;
         *  - the words in those brackets that name a different recording ([VERSION_WORDS]: live, remix, acoustic…) are the same on
         *    both sides; "Remastered" and a soundtrack credit don't count;
         *  - at least one credited artist is shared;
         *  - the length is within [DURATION_TOLERANCE_SECONDS], when both are known.
         *
         * Of the hits that pass, the closest in length wins, and the search's own rank breaks a tie.
         */
        fun best(hits: List<Hit>, title: String, artist: String, durationMs: Long): Hit? {
            val wantedTitle = coreOf(title)
            val wantedVersion = versionOf(title)
            val wantedArtists = artistsOf(artist)
            val seconds = durationMs / 1000.0

            fun distance(hit: Hit): Double =
                if (durationMs > 0 && hit.duration != null) abs(hit.duration - seconds) else 0.0

            return hits
                .filter { hit ->
                    val name = hit.title ?: return@filter false
                    hit.isrc?.trim()?.uppercase(Locale.ROOT)?.let(ISRC::matches) == true &&
                        coreOf(name) == wantedTitle &&
                        versionOf(name) == wantedVersion &&
                        (wantedArtists.isEmpty() || artistsOf(hit.artist.orEmpty()).any { it in wantedArtists }) &&
                        distance(hit) <= DURATION_TOLERANCE_SECONDS
                }
                .minByOrNull(::distance)
        }

        /** "Song (Live) - 2011 Remaster" → "song". */
        private fun coreOf(title: String): String =
            normalized(title.replace(BRACKETED, " ").substringBefore(" - "))
                .ifEmpty { normalized(title) }

        /** The version words in the parts [coreOf] throws away. */
        private fun versionOf(title: String): Set<String> {
            val extras = BRACKETED.findAll(title).joinToString(" ") { it.value } +
                " " + title.substringAfter(" - ", "")
            return normalized(extras).split(' ').filter { it in VERSION_WORDS }.toSet()
        }

        private fun artistsOf(artist: String): Set<String> =
            artist.split(ARTIST_SEPARATORS).map(::normalized).filter { it.isNotEmpty() }.toSet()

        /** Lower case, accents off ("É" is "e"), and only letters and digits. */
        private fun normalized(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFD)
                .replace(COMBINING_MARKS, "")
                .lowercase(Locale.ROOT)
                .map { if (it.isLetterOrDigit()) it else ' ' }
                .joinToString("")
                .replace(WHITESPACE, " ")
                .trim()

        private val BRACKETED = Regex("""[(\[][^)\]]*[)\]]""")
        private val COMBINING_MARKS = Regex("""\p{Mn}+""")
        private val WHITESPACE = Regex("""\s+""")
        private val ARTIST_SEPARATORS = Regex(
            """\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""",
            RegexOption.IGNORE_CASE,
        )

        /** Bracket words that make it a different recording, not a different label. */
        private val VERSION_WORDS = setOf(
            "live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental",
            "karaoke", "cappella", "acapella", "demo", "edit", "version", "cover",
            "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended",
        )
    }
}
