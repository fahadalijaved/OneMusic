package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.artistForLyricsSearch
import com.fahadali.onemusic.engine.lyrics.forLyricsSearch
import com.fahadali.onemusic.engine.lyrics.parse.Lrc
import com.fahadali.onemusic.engine.lyrics.parse.Yrc
import com.fahadali.onemusic.engine.lyrics.parse.lyricsJson
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import java.io.IOException
import kotlin.math.abs

/** Opt-in NetEase Cloud Music lookup. Request only song metadata and lyrics, without account credentials. */
class NetEaseSource(
    private val http: LyricsHttp = LyricsHttp(),
    private val searchUrl: String = "https://music.163.com/api/cloudsearch/pc",
    private val lyricsUrl: String = "https://interface3.music.163.com/api/song/lyric",
) : LyricsSourceClient {
    override val source = LyricsSource.NETEASE

    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
        val title = track.title.forLyricsSearch()
        val artist = track.artist.artistForLyricsSearch()
        if (title.isBlank() || artist.isBlank()) return null
        val search = FormBody.Builder().add("s", "$title $artist").add("type", "1")
            .add("limit", "10").add("offset", "0").build()
        val hits = request(searchUrl, search)?.result?.songs ?: return null
        val song = hits.filter { hit ->
            hit.name?.trim()?.equals(title, ignoreCase = true) == true &&
                hit.ar.orEmpty().any { it.name?.trim()?.equals(artist, ignoreCase = true) == true } &&
                hit.id > 0 && (track.durationMs <= 0 || (hit.dt > 0 && abs(hit.dt - track.durationMs) <= 3_000))
        }.minByOrNull { if (track.durationMs > 0) abs(it.dt - track.durationMs) else 0L } ?: return null
        val lyrics = FormBody.Builder().add("id", song.id.toString()).add("cp", "false")
            .add("lv", "0").add("yv", "0").add("tv", "0").add("rv", "0").add("kv", "0")
            .add("ytv", "0").add("yrv", "0").build()
        val response = request(lyricsUrl, lyrics) ?: return null
        if (response.nolyric || response.uncollected) return null
        val timed = response.yrc?.lyric?.let(Yrc::parse)
        if (!timed.isNullOrEmpty()) return timed
        return response.lrc?.lyric?.let(Lrc::parse)?.takeIf { lines -> lines.any { !it.isGap } }
    }

    private suspend fun request(url: String, form: FormBody): Response? {
        val raw = http.post(url, form, "https://music.163.com/") ?: return null
        val response = lyricsJson.decodeFromString<Response>(raw)
        if (response.code != 200) throw IOException("NetEase response ${response.code}")
        return response
    }

    @Serializable
    private data class Response(
        val code: Int,
        val result: Results? = null,
        val yrc: Text? = null,
        val lrc: Text? = null,
        val nolyric: Boolean = false,
        val uncollected: Boolean = false,
    )

    @Serializable private data class Results(val songs: List<Song>? = null)
    @Serializable private data class Song(val id: Long, val name: String? = null, val ar: List<Artist>? = null, val dt: Long = 0L)
    @Serializable private data class Artist(val name: String? = null)
    @Serializable private data class Text(val lyric: String? = null)
}
