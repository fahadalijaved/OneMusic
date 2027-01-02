package com.fahadali.onemusic.engine.library

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import com.fahadali.onemusic.engine.R
import com.fahadali.onemusic.engine.format.formatDuration
import com.fahadali.onemusic.engine.download.DownloadStore
import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

/**
 * The songs on this phone, as MediaStore lists them, read in one query ([load]); [LocalLibrary] keeps them, groups them and follows
 * changes.
 *
 * Only music: MediaStore's alarms, ringtones, notification sounds and podcasts are left out, and so are clips under 30 seconds and
 * files in recorder or voice-note folders ([isEligible]), unless "Hide short audio" is off ([Options.filterShortAudio]), when every
 * file MediaStore calls music comes through. A song's id is its MediaStore content URI.
 *
 * Reading needs the music permission; without it the list is empty.
 */
object LocalTracks {

    private const val TAG = "LocalTracks"

    /** Shorter than this is a sound, not a song (a length of 0 is the scanner not knowing it, and passes). */
    const val MIN_SONG_MS = 30_000L

    /**
     * The extensions a song may have. `mp4` only comes here as audio (MediaStore files a video under Video): the audio-only MP4s some
     * stores sell. `dsf` and `dff` are DSD, and the last row Dolby's own files and Matroska audio (often TrueHD or DTS): the player reads
     * them all. Not `wav`: on a phone that is nearly always a recording.
     */
    private val songExtensions = setOf(
        "mp3", "m4a", "mp4", "flac", "ogg", "opus", "aac", "webm", "dsf", "dff",
        "ac3", "ec3", "eac3", "mka",
    )

    /** Folders that hold sounds and recordings rather than music. */
    private val nonMusicFolders = listOf(
        "/alarms/",
        "/notifications/",
        "/ringtones/",
        "/podcasts/",
        "/audiobooks/",
        "/recordings/",
        "/voice recorder/",
        "/sound_recorder/",
        "/call_rec/",
        "/whatsapp voice notes/",
    )

    /** How a read filters. */
    data class Options(
        /** Leave out clips, sounds and recordings ([isEligible]); off, every file MediaStore marks as music is listed. */
        val filterShortAudio: Boolean = true,
    )

    /** Rows per `_ID IN (...)` query in [present]: well under SQLite's limit on bound arguments. */
    const val PRESENT_CHUNK = 500

    private val PROJECTION = listOfNotNull(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATA,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.TRACK,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.YEAR,
        MediaStore.Audio.Media.COMPOSER,
        MediaStore.Audio.Media.SIZE,
        // Listed by MediaStore from Android 11; asking for them earlier fails the whole query.
        MediaStore.Audio.Media.ALBUM_ARTIST.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.R },
        MediaStore.Audio.Media.GENRE.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.R },
        MediaStore.Audio.Media.DISC_NUMBER.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.R },
    ).toTypedArray()

    /** Every song MediaStore lists, by title (in the phone's language's order). Empty without the permission or on a failed read. */
    suspend fun load(context: Context, options: Options = Options()): List<Song> = withContext(Dispatchers.IO) {
        val unknownArtist = context.getString(R.string.library_unknown_artist)
        val songs = ArrayList<Song>()
        val selection = selection(options)
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                PROJECTION,
                selection,
                if (options.filterShortAudio) arrayOf(MIN_SONG_MS.toString()) else null,
                null,
            )?.use { cursor ->
                val columns = Columns(cursor)
                songs.ensureCapacity(cursor.count)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(columns.displayName).orEmpty()
                    val path = cursor.getString(columns.data)
                    if (options.filterShortAudio && !isEligible(cursor.getLong(columns.duration), name, path)) continue
                    songs += columns.song(cursor, unknownArtist)
                }
            }
        }.onFailure { Log.w(TAG, "Reading the phone's music failed: ${it.message}") }
        sortByTitle(songs, Locale.getDefault())
    }

    /** The query's filter: music only, and with [Options.filterShortAudio] no short clips, alarms, ringtones or podcasts. */
    fun selection(options: Options): String = buildString {
        append("${MediaStore.Audio.Media.IS_MUSIC} != 0")
        if (!options.filterShortAudio) return@buildString
        // A length of 0 or none at all is the scanner failing to read one (fragmented MP4, high-rate DSD), not a short clip: such
        // a file goes on to the extension and folder checks.
        append(
            " AND (${MediaStore.Audio.Media.DURATION} >= ?" +
                " OR ${MediaStore.Audio.Media.DURATION} <= 0" +
                " OR ${MediaStore.Audio.Media.DURATION} IS NULL)",
        )
        append(" AND ${MediaStore.Audio.Media.IS_ALARM} = 0")
        append(" AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0")
        append(" AND ${MediaStore.Audio.Media.IS_RINGTONE} = 0")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) append(" AND ${MediaStore.Audio.Media.IS_PODCAST} = 0")
    }

    /**
     * Which of [ids] (MediaStore row ids) still have a file, asked [PRESENT_CHUNK] at a time. Without the music permission nothing
     * can be told missing, so every id is given back: a song is only called gone when MediaStore was allowed to say so.
     */
    suspend fun present(context: Context, ids: Collection<Long>, hasAccess: Boolean): Set<Long> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptySet()
        if (!hasAccess) return@withContext ids.toSet()
        val found = HashSet<Long>(ids.size)
        for (chunk in chunks(ids)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val read = runCatching {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Audio.Media._ID),
                    "${MediaStore.Audio.Media._ID} IN ($placeholders)",
                    chunk.map(Long::toString).toTypedArray(),
                    null,
                )?.use { cursor -> while (cursor.moveToNext()) found += cursor.getLong(0) }
            }
            // A failed read proves nothing: those ids count as there.
            if (read.isFailure) found += chunk
        }
        found
    }

    /** [ids] without repeats, in runs of at most [size]. */
    fun chunks(ids: Collection<Long>, size: Int = PRESENT_CHUNK): List<List<Long>> = ids.distinct().chunked(size)

    /**
     * Whether the file at [path] sits in one of [hiddenFolders] or anywhere below one (Settings' hidden folders). Folders compare
     * as written, case and all, with a trailing slash set aside.
     */
    fun isHidden(path: String?, hiddenFolders: Collection<String>): Boolean {
        if (path == null || hiddenFolders.isEmpty()) return false
        val directory = normalizedPath(path.replace('\\', '/').substringBeforeLast('/', ""))
        if (directory.isEmpty()) return false
        return hiddenFolders.any { hidden ->
            val folder = normalizedPath(hidden)
            folder.isNotEmpty() && (directory == folder || directory.startsWith("$folder/"))
        }
    }

    /** [path] without trailing slashes ("/" stays "/"). */
    fun normalizedPath(path: String): String = path.trimEnd('/').ifEmpty { if (path.startsWith('/')) "/" else "" }

    /** [songs] by title, then artist, in [locale]'s alphabetical order, case and accents set aside. */
    fun sortByTitle(songs: List<Song>, locale: Locale): List<Song> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
        return songs.sortedWith { a, b ->
            collator.compare(a.title, b.title).takeIf { it != 0 } ?: collator.compare(a.artist, b.artist)
        }
    }

    /** Whether a file is a song: long enough (or of unknown length), a music extension, not in a sounds or recordings folder. */
    fun isEligible(durationMs: Long, displayName: String, path: String?): Boolean {
        if (durationMs in 1 until MIN_SONG_MS) return false
        val fileName = path?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: displayName
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in songExtensions) return false
        val folder = path?.replace('\\', '/')?.lowercase(Locale.ROOT) ?: return true
        return nonMusicFolders.none(folder::contains)
    }

    /**
     * The cover of one track, not of its album: MediaStore puts every untagged song of a folder in one album named after the folder,
     * so the album's cover would be the first file's for all of them. This reads the picture in the file itself (or the folder's cover
     * image).
     *
     * [modifiedSeconds], when the file last changed, is part of the address (MediaStore passes over it): a cover that was changed has
     * a new address, so no list, player or widget goes on showing the old picture from memory.
     */
    fun artworkUri(contentUri: String, modifiedSeconds: Long? = null): String =
        if (modifiedSeconds != null && modifiedSeconds > 0) "$contentUri/albumart?v=$modifiedSeconds" else "$contentUri/albumart"

    /**
     * The disc a song is on: the DISC_NUMBER tag ("2" or "2/3") where MediaStore lists one (Android 11 and later), else the
     * thousands of its track number (2005 is disc 2). Null when neither says.
     */
    fun discNumber(discTag: String?, rawTrack: Int?): Int? =
        numberFromTag(discTag) ?: rawTrack?.takeIf { it >= 1000 }?.let { it / 1000 }?.takeIf { it in 1..99 }

    /** A number written in a tag, as its head when it says "of": "3/12" is 3. Null for none, zero or anything else. */
    fun numberFromTag(tag: String?): Int? =
        tag?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    /** MediaStore's track number (the disc in the thousands: 1003 is disc 1, track 3) as the track alone; null when there is none. */
    fun trackNumber(raw: Int?): Int? {
        if (raw == null || raw <= 0) return null
        val track = if (raw >= 1000) raw % 1000 else raw
        return track.takeIf { it in 1..999 }
    }

    /** A song's title: its tag without a file extension MediaStore left on it, else the file name without its extension. */
    fun title(tag: String?, displayName: String, rowId: Long): String =
        tag.cleanTag()?.withoutExtension()
            ?: displayName.substringBeforeLast('.').takeIf { it.isNotBlank() }
            ?: "#$rowId"

    /**
     * A song's album. MediaStore names the folder where a file names no album: in the downloads' own folder that name is no album.
     * Elsewhere it may well be one (Music/Artist/Album), and stays.
     */
    fun albumName(tag: String?, path: String?): String? =
        tag.cleanTag()?.takeUnless { it == DownloadStore.FOLDER && path?.replace('\\', '/')?.substringBeforeLast('/', "")?.substringAfterLast('/') == it }

    /** What MediaStore writes into a column it has nothing for, as null. */
    fun String?.cleanTag(): String? = takeUnless { it.isNullOrBlank() || it == "<unknown>" }?.trim()

    private fun String.withoutExtension(): String {
        val extension = substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (extension in songExtensions || extension == "wav") substringBeforeLast('.').ifBlank { this } else this
    }

    /** Where [PROJECTION]'s columns are in one cursor, looked up once per read. Columns missing on this Android version are -1. */
    private class Columns(cursor: Cursor) {
        val id = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val displayName = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
        val title = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val album = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val duration = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val data = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
        val dateAdded = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
        val dateModified = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
        val track = cursor.getColumnIndex(MediaStore.Audio.Media.TRACK)
        val albumId = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
        val year = cursor.getColumnIndex(MediaStore.Audio.Media.YEAR)
        val composer = cursor.getColumnIndex(MediaStore.Audio.Media.COMPOSER)
        val size = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
        val albumArtist = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST)
        val genre = cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
        val disc = cursor.getColumnIndex(MediaStore.Audio.Media.DISC_NUMBER)

        private fun Cursor.stringAt(index: Int): String? = if (index >= 0 && !isNull(index)) getString(index) else null
        private fun Cursor.intAt(index: Int): Int? = if (index >= 0 && !isNull(index)) getInt(index) else null
        private fun Cursor.longAt(index: Int): Long? = if (index >= 0 && !isNull(index)) getLong(index) else null

        fun song(cursor: Cursor, unknownArtist: String): Song {
            val rowId = cursor.getLong(id)
            val durationMs = cursor.getLong(duration)
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, rowId).toString()
            val rawTrack = cursor.intAt(track)
            return Song(
                videoId = uri,
                title = title(cursor.getString(title), cursor.getString(displayName).orEmpty(), rowId),
                artist = cursor.getString(artist).cleanTag() ?: unknownArtist,
                thumbnailUrl = artworkUri(uri, cursor.getLong(dateModified)),
                durationText = durationMs.takeIf { it > 0 }?.let(::formatDuration),
                albumName = albumName(cursor.getString(album), cursor.getString(data)),
                localUri = uri,
                localPath = cursor.getString(data),
                localDateAddedSeconds = cursor.getLong(dateAdded),
                localDateModifiedSeconds = cursor.getLong(dateModified),
                trackNumber = trackNumber(rawTrack),
                localId = rowId,
                localAlbumId = cursor.longAt(albumId)?.takeIf { it > 0 },
                albumArtist = cursor.stringAt(albumArtist).cleanTag(),
                year = cursor.intAt(year)?.takeIf { it in 1..9999 },
                genre = cursor.stringAt(genre).cleanTag(),
                composer = cursor.stringAt(composer).cleanTag(),
                discNumber = discNumber(cursor.stringAt(disc), rawTrack),
                sizeBytes = cursor.longAt(size)?.takeIf { it > 0 },
            )
        }
    }
}
