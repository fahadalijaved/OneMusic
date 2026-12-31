package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.artistForLyricsSearch
import com.fahadali.onemusic.engine.lyrics.forLyricsSearch
import com.fahadali.onemusic.engine.lyrics.parse.Lrc
import com.fahadali.onemusic.engine.lyrics.parse.lyricsJson
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Base64
import kotlin.math.abs
import kotlin.math.min

/**
 * Line-synced lyrics from KuGou's public mobile and lyrics endpoints: a Chinese catalogue, but one that also carries a great many
 * English and Hindi tracks the other sources don't have. Off until the listener turns it on.
 *
 * Three unauthenticated calls, chained: search the song to get its audio fingerprint (`hash`), search lyrics candidates against that
 * hash, then download the winning candidate. A search by keyword alone (skipping the hash) is kept as the fallback that catches
 * everything the first two miss.
 */
class KuGouSource(
    private val http: LyricsHttp = LyricsHttp(),
    private val searchBase: String = SEARCH_BASE,
    private val lyricsBase: String = LYRICS_BASE,
) : LyricsSourceClient {

    override val source = LyricsSource.KUGOU

    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
        val keyword = keyword(track.title.forLyricsSearch(), track.artist.artistForLyricsSearch(), track.album)
        val seconds = (track.durationMs / 1000).toInt()

        val candidate = searchSongs(keyword, seconds).firstNotNullOfOrNull { hash ->
            searchLyrics(hash = hash)?.firstOrNull()
        } ?: searchLyrics(keyword = keyword, seconds = seconds)?.firstOrNull()
            ?: return null

        val lrc = download(candidate.id, candidate.accesskey) ?: return null
        return Lrc.parse(lrc).takeIf { lines -> lines.any { !it.isGap } }
    }

    /**
     * Song hashes worth trying, restricted to cuts within [DURATION_TOLERANCE_SECONDS] of the track being played (otherwise the first
     * result for a common title is as likely to be a cover or a remix as the right recording), closest first.
     */
    private suspend fun searchSongs(keyword: String, seconds: Int): List<String> {
        val url = "$searchBase/api/v3/search/song".toHttpUrl().newBuilder()
            .addQueryParameter("version", "9108")
            .addQueryParameter("plat", "0")
            .addQueryParameter("pagesize", "8")
            .addQueryParameter("showtype", "0")
            .addQueryParameter("keyword", keyword)
            .build()
        val body = http.get(url.toString()) ?: return emptyList()
        val response = runCatching { lyricsJson.decodeFromString<SearchSongResponse>(body) }.getOrNull()
        return response?.data?.info.orEmpty()
            .filter { seconds <= 0 || abs(it.duration - seconds) <= DURATION_TOLERANCE_SECONDS }
            .sortedBy { abs(it.duration - seconds) }
            .map { it.hash }
    }

    private suspend fun searchLyrics(hash: String? = null, keyword: String? = null, seconds: Int = -1): List<Candidate>? {
        val builder = "$lyricsBase/search".toHttpUrl().newBuilder()
            .addQueryParameter("ver", "1")
            .addQueryParameter("man", "yes")
            .addQueryParameter("client", "pc")
        when {
            hash != null -> builder.addQueryParameter("hash", hash)
            keyword != null -> {
                builder.addQueryParameter("keyword", keyword)
                if (seconds > 0) builder.addQueryParameter("duration", (seconds * 1000).toString())
            }
            else -> return null
        }
        val body = http.get(builder.build().toString()) ?: return null
        return runCatching { lyricsJson.decodeFromString<SearchLyricsResponse>(body) }.getOrNull()?.candidates
    }

    private suspend fun download(id: String, accessKey: String): String? {
        val url = "$lyricsBase/download".toHttpUrl().newBuilder()
            .addQueryParameter("fmt", "lrc")
            .addQueryParameter("charset", "utf8")
            .addQueryParameter("client", "pc")
            .addQueryParameter("ver", "1")
            .addQueryParameter("id", id)
            .addQueryParameter("accesskey", accessKey)
            .build()
        val body = http.get(url.toString()) ?: return null
        val response = runCatching { lyricsJson.decodeFromString<DownloadResponse>(body) }.getOrNull() ?: return null
        val decoded = runCatching { Base64.getDecoder().decode(response.content).toString(Charsets.UTF_8) }.getOrNull()
            ?: return null
        return stripCredits(decoded).takeUnless { isInstrumentalNotice(it) }
    }

    private fun keyword(title: String, artist: String, album: String?) = buildString {
        append(title.stripParenthetical())
        append(" - ")
        append(artist.stripParenthetical())
        if (!album.isNullOrBlank()) {
            append(' ')
            append(album)
        }
    }

    private fun String.stripParenthetical(): String =
        replace(Regex("""[(（].*?[)）]"""), "").trim().ifBlank { this }

    companion object {
        const val SEARCH_BASE = "https://mobileservice.kugou.com"
        const val LYRICS_BASE = "https://lyrics.kugou.com"

        private const val DURATION_TOLERANCE_SECONDS = 8

        /**
         * KuGou's lyric files open and close with uncredited lines (songwriter, composer, arranger) that carry a real timestamp and
         * would otherwise be sung as the first and last lines of the song. Cut from either end, up to the first/last line matching
         * "label: value", and only within the first and last 30 lines, so a real lyric that happens to hold a colon deep in the song
         * is left alone. Lines without a stamp (the `[ti:]` header) go too.
         */
        fun stripCredits(text: String): String {
            val lines = text.lineSequence().filter { STAMPED.matches(it) }.toList()
            if (lines.isEmpty()) return ""
            val headLimit = min(30, lines.lastIndex)
            val headCut = (headLimit downTo 0).firstOrNull { CREDIT.matches(lines[it]) }?.let { it + 1 } ?: 0
            val body = lines.drop(headCut)
            val tailLimit = min(30, body.lastIndex)
            val tailCut = (0..tailLimit).firstOrNull { CREDIT.matches(body[body.lastIndex - it]) }?.let { it + 1 } ?: 0
            return body.dropLast(tailCut).joinToString("\n")
        }

        /**
         * For a song it has no words for, KuGou still hands back a "lyric": a single stamped "纯音乐，请欣赏" ("pure music, please
         * enjoy") or a longer variant of it. A file made of nothing but that notice is no lyrics at all, so the next source gets a
         * turn instead of the notice being sung.
         */
        fun isInstrumentalNotice(text: String): Boolean {
            val lines = text.lineSequence().map { it.replace(STAMP, "").trim() }.filter { it.isNotEmpty() }.toList()
            return lines.isNotEmpty() && lines.all { INSTRUMENTAL.containsMatchIn(it) }
        }

        /** The same notice once parsed, from whichever source relays it: the repository asks this of every answer. */
        fun isInstrumentalNotice(lines: List<LyricLine>): Boolean {
            val sung = lines.map { it.text.trim() }.filter { it.isNotEmpty() }
            return sung.isNotEmpty() && sung.all { INSTRUMENTAL.containsMatchIn(it) }
        }

        private val STAMP = Regex("""\[\d{2}:\d{2}\.\d{2,3}]""")
        private val INSTRUMENTAL = Regex("""纯音乐.*欣赏""")
        private val STAMPED = Regex("""\[\d{2}:\d{2}\.\d{2,3}].*""")
        private val CREDIT = Regex(""".+][^\[]+[:：].+""")
    }

    @Serializable
    private data class SearchSongResponse(val data: Data? = null) {
        @Serializable
        data class Data(val info: List<Info> = emptyList())

        @Serializable
        data class Info(val hash: String, val duration: Int = -1)
    }

    @Serializable
    private data class SearchLyricsResponse(val candidates: List<Candidate> = emptyList())

    @Serializable
    private data class Candidate(val id: String, val accesskey: String)

    @Serializable
    private data class DownloadResponse(val content: String = "")
}
