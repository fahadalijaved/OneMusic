package com.fahadali.onemusic.engine.library

import android.util.Log
import com.fahadali.onemusic.engine.format.formatDuration
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * The last library read, kept in the cache folder so the next start shows the songs at once (well under a second) while MediaStore
 * is asked again behind them. A cache: it is never backed up, a file that does not parse is simply read again from MediaStore, and
 * [generation] (MediaStore's own change counter, where Android has one) says whether MediaStore needs asking at all.
 */
@Serializable
data class LibrarySnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** MediaStore's version and generation when this was read ([MediaStoreReader.generation]); null where Android has none. */
    val generation: String? = null,
    /** Whether short audio was filtered out when this was read. A snapshot read the other way is not used. */
    val filterShortAudio: Boolean = true,
    val songs: List<Row> = emptyList(),
) {

    /** One song, in short field names: a library of 20,000 songs is a few megabytes less this way. */
    @Serializable
    data class Row(
        @SerialName("i") val id: Long,
        @SerialName("u") val uri: String,
        @SerialName("t") val title: String,
        @SerialName("a") val artist: String,
        @SerialName("al") val album: String? = null,
        @SerialName("aa") val albumArtist: String? = null,
        @SerialName("ai") val albumId: Long? = null,
        @SerialName("d") val durationMs: Long = 0,
        @SerialName("p") val path: String? = null,
        @SerialName("da") val dateAdded: Long? = null,
        @SerialName("dm") val dateModified: Long? = null,
        @SerialName("tr") val track: Int? = null,
        @SerialName("dn") val disc: Int? = null,
        @SerialName("y") val year: Int? = null,
        @SerialName("g") val genre: String? = null,
        @SerialName("c") val composer: String? = null,
        @SerialName("s") val size: Long? = null,
    ) {
        fun toSong() = Song(
            videoId = uri,
            title = title,
            artist = artist,
            thumbnailUrl = LocalTracks.artworkUri(uri, dateModified),
            durationText = durationMs.takeIf { it > 0 }?.let(::formatDuration),
            albumName = album,
            localUri = uri,
            localPath = path,
            localDateAddedSeconds = dateAdded,
            localDateModifiedSeconds = dateModified,
            trackNumber = track,
            localId = id,
            localAlbumId = albumId,
            albumArtist = albumArtist,
            year = year,
            genre = genre,
            composer = composer,
            discNumber = disc,
            sizeBytes = size,
        )

        companion object {
            /** [song] as a row; null for a song that is not a file MediaStore lists. */
            fun of(song: Song): Row? {
                val id = song.localId ?: return null
                return Row(
                    id = id,
                    uri = song.localUri ?: song.videoId,
                    title = song.title,
                    artist = song.artist,
                    album = song.albumName,
                    albumArtist = song.albumArtist,
                    albumId = song.localAlbumId,
                    durationMs = song.durationMillis(),
                    path = song.localPath,
                    dateAdded = song.localDateAddedSeconds,
                    dateModified = song.localDateModifiedSeconds,
                    track = song.trackNumber,
                    disc = song.discNumber,
                    year = song.year,
                    genre = song.genre,
                    composer = song.composer,
                    size = song.sizeBytes,
                )
            }
        }
    }

    /** The songs, as the library holds them. */
    fun toSongs(): List<Song> = songs.map(Row::toSong)

    /** Whether this snapshot is what MediaStore holds now: same [generation] (a known one) and read with the same filter. */
    fun isCurrent(generation: String?, filterShortAudio: Boolean): Boolean =
        generation != null && this.generation == generation && this.filterShortAudio == filterShortAudio

    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_NAME = "library-snapshot.json"
        private const val TAG = "OneMusicLib"

        /** Defaults written out, so [schemaVersion] is always in the file; nulls left out. */
        private val json = Json(JsonFileStore.json) { encodeDefaults = true }

        fun of(songs: List<Song>, generation: String?, filterShortAudio: Boolean) =
            LibrarySnapshot(generation = generation, filterShortAudio = filterShortAudio, songs = songs.mapNotNull(Row::of))

        /** The snapshot in [file]; null when there is none, it does not parse or it is of another schema. */
        fun read(file: File): LibrarySnapshot? {
            if (!file.exists()) return null
            return runCatching { json.decodeFromString(serializer(), file.readText(Charsets.UTF_8)) }
                .onFailure { Log.w(TAG, "Library snapshot unreadable, reading MediaStore instead: ${it.message}") }
                .getOrNull()
                ?.takeIf { it.schemaVersion == SCHEMA_VERSION }
        }

        /** Writes [snapshot] to [file] (aside, then renamed over it). False on failure; a missing snapshot only costs a slower start. */
        fun write(file: File, snapshot: LibrarySnapshot): Boolean = runCatching {
            file.parentFile?.mkdirs()
            val temporary = File(file.path + JsonFileStore.TEMP_SUFFIX)
            FileOutputStream(temporary).use { out ->
                out.write(json.encodeToString(serializer(), snapshot).toByteArray(Charsets.UTF_8))
            }
            if (!temporary.renameTo(file) && !(file.delete() && temporary.renameTo(file))) {
                temporary.delete()
                error("rename failed")
            }
        }.onFailure { Log.w(TAG, "Library snapshot not written: ${it.message}") }.isSuccess
    }
}
