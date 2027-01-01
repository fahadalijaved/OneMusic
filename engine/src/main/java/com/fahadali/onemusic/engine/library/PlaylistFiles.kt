package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A playlist as another player's file keeps it: a name and a list of songs named by file, by title and artist, or by both.
 *
 * [favourites]: the file is that player's own copy of its favourites, not a playlist somebody named.
 */
data class PlaylistFile(val name: String, val entries: List<Entry>, val favourites: Boolean = false) {

    /** [videoId]: a YouTube Music track, which needs no file. */
    data class Entry(
        val path: String? = null,
        val title: String? = null,
        val artist: String? = null,
        val durationMs: Long? = null,
        val videoId: String? = null,
    )
}

/**
 * Playlists from and for other players:
 * - M3U and M3U8 (read and written): a file or address on each line, the length, artist and title in `#EXTINF` before it.
 * - SMPL (read): the JSON One UI's own music player saves a playlist in, `members` naming files by path (`info`) with their title and
 *   artist.
 *
 * The phone's songs are found again by path, then by title and artist, then by file name ([find]): a playlist from another phone
 * names folders this one may not have.
 */
object PlaylistFiles {

    const val M3U_TYPE = "audio/x-mpegurl"

    /** The largest file read: far beyond any real playlist. */
    const val MAX_BYTES = 8 * 1024 * 1024

    /** What [bytes], from a file called [fileName], hold; null when it is no playlist, or an empty one. */
    fun read(fileName: String, bytes: ByteArray): PlaylistFile? {
        val text = decode(bytes).trimStart('\uFEFF')
        val base = fileName.substringAfterLast('/').substringBeforeLast('.').trim()
        val read = if (text.trimStart().startsWith("{")) readSmpl(text, base) else readM3u(text, base)
        return read?.takeIf { it.entries.isNotEmpty() }
    }

    /** UTF-8, or the Western Windows encoding older M3U files are in. */
    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, charset("windows-1252"))
    }

    private fun readSmpl(text: String, base: String): PlaylistFile? {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        val members = root["members"] as? JsonArray ?: return null
        val entries = members.mapNotNull { it as? JsonObject }
            .withIndex()
            .sortedWith(compareBy({ it.value["order"].number() ?: it.index }, { it.index }))
            .mapNotNull { (_, member) ->
                val path = member["info"].text()?.takeIf { '/' in it }
                val title = member["title"].text()
                if (path == null && title == null) null else PlaylistFile.Entry(path = path, title = title, artist = member["artist"].text())
            }
        val name = root["name"].text() ?: base
        return PlaylistFile(displayName(name, base), entries, favourites = isFavourites(name) || isFavourites(base))
    }

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonElement?.number(): Int? = (this as? JsonPrimitive)?.intOrNull

    private fun readM3u(text: String, base: String): PlaylistFile? {
        val entries = ArrayList<PlaylistFile.Entry>()
        var name = base
        var about: PlaylistFile.Entry? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF:", ignoreCase = true) -> about = extInf(line.substring("#EXTINF:".length))
                line.startsWith("#PLAYLIST:", ignoreCase = true) -> line.substring("#PLAYLIST:".length).trim().takeIf { it.isNotEmpty() }?.let { name = it }
                line.startsWith("#") -> Unit
                else -> {
                    entryOf(line, about)?.let { entries += it }
                    about = null
                }
            }
        }
        // Any text file has lines: without M3U's marks, only lines that name audio files count.
        val marked = text.contains("#EXT", ignoreCase = true) || base.isNotEmpty() && entries.all { it.videoId != null || it.path.hasAudioName() }
        return if (marked) PlaylistFile(displayName(name, base), entries, favourites = isFavourites(name) || isFavourites(base)) else null
    }

    /** `123,Artist - Title`, with attributes some players put before the comma. */
    private fun extInf(text: String): PlaylistFile.Entry {
        val comma = text.indexOf(',')
        val head = if (comma < 0) text else text.substring(0, comma)
        val label = if (comma < 0) "" else text.substring(comma + 1).trim()
        val seconds = head.trim().substringBefore(' ').toDoubleOrNull()?.takeIf { it > 0 }
        val dash = label.indexOf(" - ")
        return PlaylistFile.Entry(
            title = (if (dash > 0) label.substring(dash + 3) else label).trim().takeIf { it.isNotEmpty() },
            artist = if (dash > 0) label.substring(0, dash).trim().takeIf { it.isNotEmpty() } else null,
            durationMs = seconds?.let { (it * 1000).toLong() },
        )
    }

    private fun entryOf(line: String, about: PlaylistFile.Entry?): PlaylistFile.Entry? {
        val known = about ?: PlaylistFile.Entry()
        videoIdIn(line)?.let { return known.copy(videoId = it) }
        val path = when {
            line.startsWith("file:", ignoreCase = true) ->
                "/" + runCatching { URLDecoder.decode(line.substring(5).replace("+", "%2B"), "UTF-8") }.getOrDefault(line.substring(5)).trimStart('/')
            // Web radio and other addresses: nothing on this phone.
            "://" in line -> return null
            else -> line
        }
        return known.copy(path = path.replace('\\', '/'))
    }

    private fun videoIdIn(line: String): String? {
        if (!line.startsWith("http", ignoreCase = true)) return null
        val id = WATCH.find(line)?.groupValues?.get(1) ?: return null
        return id.takeIf(YouTubeUris::isVideoId)
    }

    private fun String?.hasAudioName(): Boolean = this != null && substringAfterLast('.', "").lowercase() in AUDIO

    /** The name to list it under: a player's own marks (`!#…#!`) are not a name. */
    private fun displayName(name: String, base: String): String = listOf(name, base).firstOrNull { it.isNotBlank() && !isMarked(it) } ?: ""

    private fun isMarked(name: String): Boolean = name.startsWith("!#") && name.endsWith("#!")

    /** Players keep their favourites in a playlist file of their own, its name marked so nobody takes it for theirs. */
    private fun isFavourites(name: String): Boolean = isMarked(name) && name.contains("favo", ignoreCase = true)

    /**
     * The song [entry] names: on this phone by path, by file name where its folder agrees too, then by title and artist; or a YouTube
     * Music track. A file name on its own decides only when the file gives no title ("Track 01.mp3" is on every phone). Null when
     * nothing fits.
     */
    fun find(entry: PlaylistFile.Entry, library: LibraryState.Ready): Song? {
        entry.videoId?.let { id ->
            return StoredSong(id = id, title = entry.title ?: id, artist = entry.artist, durationMs = entry.durationMs).toSong(unknownArtist = "")
        }
        entry.path?.let(library.byPath::get)?.let { return it }
        val sameFile = entry.path?.let { path ->
            val file = path.substringAfterLast('/').lowercase()
            library.songs.filter { file.isNotEmpty() && it.localPath?.substringAfterLast('/')?.lowercase() == file }
                .maxByOrNull { sharedTail(it.localPath!!, path) }
        }
        if (sameFile != null && sharedTail(sameFile.localPath!!, entry.path) >= 2) return sameFile
        val title = entry.title ?: return sameFile
        val named = StoredSong(id = "", title = title, artist = entry.artist, durationMs = entry.durationMs)
        // The length tells two recordings of a song apart, but many files give a wrong one: then the names alone decide.
        return library.resolve(named) ?: library.resolve(named.copy(durationMs = null))
    }

    /** How many folder and file names two paths have in common from the end. */
    internal fun sharedTail(a: String, b: String): Int {
        val x = a.lowercase().split('/').asReversed()
        val y = b.lowercase().split('/').asReversed()
        return x.zip(y).takeWhile { (p, q) -> p == q }.size
    }

    /** [songs] as an M3U8 file called [name]: files by path, YouTube Music tracks by their address. Songs with neither are left out. */
    fun writeM3u(name: String, songs: List<Song>): String = buildString {
        append("#EXTM3U\n#PLAYLIST:").append(oneLine(name)).append('\n')
        for (song in songs) {
            val place = if (song.isOnline()) WATCH_PREFIX + song.videoId else song.localPath ?: continue
            val seconds = song.durationMillis().takeIf { it > 0 }?.let { (it + 500) / 1000 } ?: -1
            append("#EXTINF:").append(seconds).append(',')
            if (song.artist.isNotBlank()) append(oneLine(song.artist)).append(" - ")
            append(oneLine(song.title)).append('\n').append(place).append('\n')
        }
    }

    private fun oneLine(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    /** [name] as a file name every storage takes. */
    fun fileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifEmpty { "playlist" }.take(MAX_NAME) + ".m3u8"

    private const val MAX_NAME = 80
    private const val WATCH_PREFIX = "https://music.youtube.com/watch?v="
    private val WATCH = Regex("(?:[?&]v=|youtu\\.be/)([A-Za-z0-9_-]{11})")
    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr", "3gp", "mp4", "mka", "aiff", "aif", "ape", "dsf", "dff")
}
