package com.fahadali.onemusic.engine.playback.queue

import android.content.Context
import android.content.SharedPreferences
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A bounded queue snapshot for restoring playback after process death.
 *
 * Queue contents are serialized only when Media3 reports that the playlist
 * changed. The frequently changing index and position are stored separately as
 * primitives, so progress sampling never walks or serializes the song list.
 *
 * The file ([PREFS_NAME]) has one writer, this object, and carries a
 * [SCHEMA_VERSION]. A snapshot written in another schema is not read: playback
 * starts empty rather than from a queue read wrongly.
 */
object LastPlayed {

    class Snapshot(val songs: List<Song>, val index: Int, val positionMs: Long)

    private lateinit var prefs: SharedPreferences
    private val json = Json { ignoreUnknownKeys = true }

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Test-only dependency injection; production uses [init]. */
    internal fun initForTesting(testPrefs: SharedPreferences) {
        prefs = testPrefs
    }

    /** The slice of a queue of [size] entries that is kept around the entry at [index]. */
    fun window(size: Int, index: Int): IntRange {
        if (size <= 0) return IntRange.EMPTY
        val safeIndex = index.coerceIn(0, size - 1)
        val start = (safeIndex - MAX_QUEUE_HISTORY).coerceAtLeast(0)
        return start until (safeIndex + 1 + KEEP_AHEAD).coerceAtMost(size)
    }

    /** Persist at most 25 previous entries, the current one, and 50 upcoming entries. */
    fun saveQueue(songs: List<Song>, index: Int) {
        if (songs.isEmpty()) {
            clear()
            return
        }
        val (encoded, storedIndex) = encode(songs, index) ?: return
        prefs.edit()
            .putInt(KEY_SCHEMA, SCHEMA_VERSION)
            .putString(KEY_QUEUE, encoded)
            .putInt(KEY_INDEX, storedIndex)
            .apply()
    }

    /**
     * Atomically replaces the restart snapshot and waits until it reaches disk.
     * Used at an explicit queue boundary, where restoring the queue from before
     * that boundary would be worse than the small cost of a synchronous write.
     */
    fun saveQueueImmediately(songs: List<Song>, index: Int, positionMs: Long) {
        if (songs.isEmpty()) {
            clearImmediately()
            return
        }
        val (encoded, storedIndex) = encode(songs, index) ?: return
        prefs.edit()
            .putInt(KEY_SCHEMA, SCHEMA_VERSION)
            .putString(KEY_QUEUE, encoded)
            .putInt(KEY_INDEX, storedIndex)
            .putLong(KEY_POSITION, positionMs.coerceAtLeast(0L))
            .commit()
    }

    /** Update only cheap scalar state; this performs no queue conversion or JSON work. */
    fun savePlaybackState(index: Int, positionMs: Long) {
        if (!prefs.contains(KEY_QUEUE)) return
        prefs.edit()
            .putInt(KEY_INDEX, index.coerceAtLeast(0))
            .putLong(KEY_POSITION, positionMs.coerceAtLeast(0L))
            .apply()
    }

    /** The player has read [mediaId] and says it runs [lengthMs]: kept for the current track only, as many rows never state one. */
    fun saveLength(mediaId: String, lengthMs: Long) {
        if (lengthMs <= 0 || lengthOf(mediaId) == lengthMs) return
        prefs.edit().putString(KEY_LENGTH_ID, mediaId).putLong(KEY_LENGTH, lengthMs).apply()
    }

    /** How long [mediaId] runs, when it is the track last played; 0 otherwise. */
    fun lengthOf(mediaId: String): Long =
        if (::prefs.isInitialized && prefs.getString(KEY_LENGTH_ID, null) == mediaId) prefs.getLong(KEY_LENGTH, 0L) else 0L

    fun load(): Snapshot? {
        if (prefs.getInt(KEY_SCHEMA, 0) != SCHEMA_VERSION) return null
        val raw = prefs.getString(KEY_QUEUE, null) ?: return null
        val stored = runCatching { json.decodeFromString(StoredQueue.serializer(), raw) }.getOrNull()
            ?: return null
        if (stored.tracks.isEmpty()) return null
        val songs = stored.tracks.map(StoredTrack::toSong)
        return Snapshot(
            songs = songs,
            index = prefs.getInt(KEY_INDEX, 0).coerceIn(songs.indices),
            positionMs = prefs.getLong(KEY_POSITION, 0L).coerceAtLeast(0L),
        )
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    /** Remove a stale queue before another one is installed. */
    fun clearImmediately() {
        prefs.edit().clear().commit()
    }

    /** The stored slice of [songs] as JSON, and the index of [index] inside it; null when it cannot be encoded. */
    private fun encode(songs: List<Song>, index: Int): Pair<String, Int>? {
        val safeIndex = index.coerceIn(songs.indices)
        val bounds = window(songs.size, safeIndex)
        val stored = StoredQueue(
            tracks = songs.subList(bounds.first, bounds.last + 1).map { StoredTrack.from(it) },
        )
        val encoded = runCatching { json.encodeToString(StoredQueue.serializer(), stored) }.getOrNull() ?: return null
        return encoded to safeIndex - bounds.first
    }

    @Serializable
    internal data class StoredQueue(val tracks: List<StoredTrack>)

    @Serializable
    internal data class StoredTrack(
        val id: String,
        val title: String,
        val artist: String,
        val artwork: String? = null,
        val tier: String? = null,
        val entryId: String? = null,
        val local: String? = null,
        val path: String? = null,
        val duration: String? = null,
        val album: String? = null,
        val explicit: Boolean? = null,
        val video: Boolean = false,
        val radio: String? = null,
        val source: String? = null,
        val sourceType: String? = null,
        val sourceId: String? = null,
    ) {
        fun toSong(): Song = Song(
            videoId = id,
            title = title,
            artist = artist,
            thumbnailUrl = artwork,
            durationText = duration,
            albumName = album,
            isExplicit = explicit,
            isVideo = video,
            // An unknown tier (a later version's) reads as the album's own row, the tier with no special rules.
            queueTier = tier?.let { runCatching { QueueTier.valueOf(it) }.getOrNull() } ?: QueueTier.CONTEXT,
            queueEntryId = entryId,
            radioName = radio,
            playbackSource = source,
            playbackSourceType = sourceType?.let { runCatching { PlaybackSourceType.valueOf(it) }.getOrNull() },
            playbackSourceId = sourceId,
            localUri = local,
            localPath = path,
        )

        companion object {
            fun from(song: Song) = StoredTrack(
                id = song.videoId,
                title = song.title,
                artist = song.artist,
                artwork = song.thumbnailUrl,
                tier = song.queueTier.name,
                entryId = song.queueEntryId,
                local = song.localUri,
                path = song.localPath,
                duration = song.durationText,
                album = song.albumName,
                explicit = song.isExplicit,
                video = song.isVideo,
                radio = song.radioName,
                source = song.playbackSource,
                sourceType = song.playbackSourceType?.name,
                sourceId = song.playbackSourceId,
            )
        }
    }

    /** The schema this version of the app writes. */
    const val SCHEMA_VERSION = 1

    private const val KEEP_AHEAD = 50
    internal const val PREFS_NAME = "onemusic_last_played"
    private const val KEY_SCHEMA = "schema_version"
    private const val KEY_QUEUE = "queue"
    private const val KEY_INDEX = "index"
    private const val KEY_POSITION = "position"
    private const val KEY_LENGTH_ID = "length_id"
    private const val KEY_LENGTH = "length"
}
