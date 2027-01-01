package com.fahadali.onemusic.engine.spotify

import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** Only public playlist metadata. Never load embedded scripts, streams, cookies or player credentials. */
data class SpotifyPlaylist(
    val id: String,
    val title: String,
    val tracks: List<TrackMatcher.Target>,
    val possiblyPartial: Boolean,
    val skipped: Int,
)

object SpotifyLinks {
    private val id = Regex("[a-zA-Z0-9]{22}")
    private val link = Regex("""https://[^\s<>"]+|spotify:playlist:[a-zA-Z0-9]+""", RegexOption.IGNORE_CASE)
    private val playlist = Regex("""/(?:intl-[a-zA-Z-]+/)?(?:embed/)?playlist/([a-zA-Z0-9]{22})/?""")
    private val short = Regex("""/[a-zA-Z0-9_-]{1,100}/?""")

    fun publicUrl(key: String): String {
        require(id.matches(key))
        return "https://open.spotify.com/playlist/$key"
    }

    /** Keep only the validated playlist ID or a Spotify short code. Drop all share tracking fields. */
    fun extract(text: String): String? = link.findAll(text.take(8192)).firstNotNullOfOrNull { match ->
        val raw = match.value.trimEnd('.', ',', ')', ']', '!', ';')
        if (raw.startsWith("spotify:playlist:")) {
            return@firstNotNullOfOrNull raw.substringAfterLast(':').takeIf(id::matches)?.let(::publicUrl)
        }
        val url = raw.toHttpUrlOrNull() ?: return@firstNotNullOfOrNull null
        if (url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return@firstNotNullOfOrNull null
        when (url.host) {
            "open.spotify.com" -> playlist.matchEntire(url.encodedPath)?.groupValues?.get(1)?.let(::publicUrl)
            "spotify.link" -> if (short.matches(url.encodedPath)) "https://spotify.link" + url.encodedPath else null
            else -> null
        }
    }
}

object SpotifyEmbed {
    private const val MAX_BYTES = 4L * 1024 * 1024
    private const val MAX_TRACKS = 100
    private val client by lazy {
        Http.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .callTimeout(25, TimeUnit.SECONDS).build()
    }

    suspend fun read(link: String): SpotifyPlaylist = withContext(Dispatchers.IO) {
        val url = requireNotNull(SpotifyLinks.extract(link)?.toHttpUrlOrNull())
        val key = if (url.host == "spotify.link") resolve(url) else url.pathSegments.last()
        val request = Request.Builder().url("https://open.spotify.com/embed/playlist/$key").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Playlist unavailable")
            val source = requireNotNull(response.body).source()
            if (source.request(MAX_BYTES + 1)) throw IOException("Playlist page too large")
            parse(key, source.readUtf8())
        }
    }

    // Short links are allowed to point only to a canonical public Spotify playlist.
    private fun resolve(url: HttpUrl): String {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            val target = response.header("Location")?.toHttpUrlOrNull()
            if (response.isRedirect && target?.host == "open.spotify.com" && target.isHttps) {
                SpotifyLinks.extract(target.toString())?.let { return it.substringAfterLast('/') }
            }
            throw IOException("Use a full Spotify playlist link")
        }
    }

    private val script = Regex("""<script\b[^>]*\bid\s*=\s*["']__NEXT_DATA__["'][^>]*>""", RegexOption.IGNORE_CASE)
    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.intOrNull

    internal fun parse(id: String, html: String): SpotifyPlaylist {
        val start = requireNotNull(script.find(html)).range.last + 1
        val end = html.indexOf("</script>", start, ignoreCase = true)
        require(end > start)
        val root = Json.parseToJsonElement(html.substring(start, end)) as JsonObject
        val props = (root["props"] as JsonObject)["pageProps"] as JsonObject
        val data = (props["state"] as? JsonObject)?.get("data") as? JsonObject
        val entity = (data?.get("entity") ?: props["entity"]) as JsonObject
        require(entity.text("uri")?.let { it == "spotify:playlist:$id" } != false)
        val title = requireNotNull(entity.text("name") ?: entity.text("title")).take(240)
        val rows = (entity["trackList"] ?: entity["tracks"]) as JsonArray
        val tracks = rows.take(MAX_TRACKS).mapNotNull { row ->
            val track = row as? JsonObject ?: return@mapNotNull null
            if (track.text("uri")?.startsWith("spotify:track:") == false) return@mapNotNull null
            val name = track.text("title") ?: track.text("name") ?: return@mapNotNull null
            val artists = track.text("subtitle") ?: (track["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.text("name") }?.joinToString(", ")
            if (artists.isNullOrBlank() || name.length > 300 || artists.length > 500) return@mapNotNull null
            val ms = track.number("duration_ms") ?: track.number("duration")
            TrackMatcher.Target(name, artists, ms?.takeIf { it >= 1000 }?.div(1000))
        }
        require(tracks.isNotEmpty())
        val total = entity.number("totalTracks") ?: entity.number("trackCount") ?: rows.size
        return SpotifyPlaylist(id, title, tracks, rows.size >= MAX_TRACKS || total > rows.size,
            rows.size.coerceAtMost(MAX_TRACKS) - tracks.size)
    }
}
