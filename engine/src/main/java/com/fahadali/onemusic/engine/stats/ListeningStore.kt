package com.fahadali.onemusic.engine.stats

import android.util.Log
import com.fahadali.onemusic.engine.library.ArtistCredit
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Listening on one day: milliseconds heard and plays counted. */
@Serializable
data class DayStats(var ms: Long = 0L, var plays: Int = 0)

/** One track's totals in a month. [id] is the song's store key (its content URI on this phone). */
@Serializable
data class TrackEntry(
    val id: String,
    val title: String = "",
    val artist: String = "",
    var album: String? = null,
    var albumKey: String? = null,
    var art: String? = null,
    var ms: Long = 0L,
    var plays: Int = 0,
    var last: Long = 0L,
    /** Per day, by "YYYY-MM-DD". */
    var days: MutableMap<String, DayStats> = mutableMapOf(),
)

/** One artist's or album's totals in a month. [key] is the library's key for it, so a chart row can open its page. */
@Serializable
data class NameEntry(
    val key: String,
    val name: String = "",
    val sub: String? = null,
    var art: String? = null,
    var ms: Long = 0L,
    var plays: Int = 0,
    var last: Long = 0L,
    var days: MutableMap<String, DayStats> = mutableMapOf(),
)

/** One calendar month of listening, as its file holds it. */
@Serializable
data class StoredBucket(
    val schemaVersion: Int = ListeningStore.SCHEMA_VERSION,
    /** "YYYY-MM". */
    val month: String,
    val tracks: List<TrackEntry> = emptyList(),
    val artists: List<NameEntry> = emptyList(),
    val albums: List<NameEntry> = emptyList(),
    /** Milliseconds heard per hour of the day, 0..23. */
    val hours: List<Long> = List(24) { 0L },
    /** Milliseconds heard per day of the month. */
    val days: Map<Int, Long> = emptyMap(),
)

/**
 * What this phone has listened to, kept on this phone: running totals per month (one `YYYY-MM.json` file each in [directory]), not
 * a log of every play. A track's, artist's and album's minutes go up while they play; a play is counted once, when the recorder
 * says enough was heard ([ListeningRecorder]).
 *
 * Only the month being written is held in memory. It is written aside and renamed, on [io], when [flush] is asked (the recorder
 * does so every half minute of listening and when playback stops), never on the caller's thread. Kept to [KEEP_MONTHS] months, and
 * each month to its [MAX_TRACKS] / [MAX_NAMES] most-heard entries.
 *
 * Nothing leaves the phone except in a backup the user makes ([exportAll], [importAll]).
 */
class ListeningStore(
    private val directory: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val lock = Any()
    private var open: OpenBucket? = null
    private var dirty = false
    private val writeLock = Mutex()

    /** Numbers each month snapshot taken for writing, so a slower, older write never lands over a newer one. */
    private var snapshotSeq = 0L
    private val writtenSeq = HashMap<String, Long>()

    /** Snapshots numbered up to this were taken before the last import or clear: they are of the old history and never written. */
    @Volatile private var importedAtSeq = 0L

    /** Months whose file this version must not write over (a newer version wrote it, or a bad one could not be moved aside). */
    private val readOnlyMonths = HashSet<String>()

    /** Opens this month ahead of the first sample, so the first record does not read a file. */
    fun warmUp() {
        scope.launch(io) { synchronized(lock) { bucketFor(YearMonth.now(zone())) } }
    }

    /**
     * Adds [playedMs] of [song] to this month, and a play when [countsAsPlay]. Takes the lock briefly; the month's file is read here
     * only when the month changed since the last call (call [warmUp] first).
     */
    fun record(song: Song, playedMs: Long, countsAsPlay: Boolean) {
        if (playedMs <= 0 && !countsAsPlay) return
        val id = song.storeKey
        if (id.isBlank()) return
        val now = clock()
        val at = Instant.ofEpochMilli(now).atZone(zone())
        val dayKey = at.toLocalDate().toString()
        val plays = if (countsAsPlay) 1 else 0
        synchronized(lock) {
            val bucket = bucketFor(YearMonth.from(at))
            val track = bucket.tracks.getOrPut(id) {
                TrackEntry(id = id, title = song.title, artist = song.artist, album = song.albumName, art = song.thumbnailUrl)
            }
            track.ms += playedMs
            track.plays += plays
            track.last = now
            if (track.album == null) track.album = song.albumName
            if (track.art == null) track.art = song.thumbnailUrl
            track.days.add(dayKey, playedMs, plays)

            ArtistCredit.primary(song.artist)?.let { name ->
                val key = LibraryGroups.artistKey(name)
                val artist = bucket.artists.getOrPut(key) { NameEntry(key = key, name = name, art = song.thumbnailUrl) }
                artist.ms += playedMs
                artist.plays += plays
                artist.last = now
                artist.days.add(dayKey, playedMs, plays)
            }

            LibraryGroups.albumKeyOf(song)?.let { key ->
                track.albumKey = key
                val album = bucket.albums.getOrPut(key) {
                    NameEntry(key = key, name = song.albumName.orEmpty(), sub = LibraryGroups.albumArtistOf(song), art = song.thumbnailUrl)
                }
                album.ms += playedMs
                album.plays += plays
                album.last = now
                album.days.add(dayKey, playedMs, plays)
            }

            bucket.hours[at.hour] += playedMs
            bucket.days[at.dayOfMonth] = (bucket.days[at.dayOfMonth] ?: 0L) + playedMs
            dirty = true
        }
    }

    /** Writes the open month out in the background, if it changed. */
    fun flush() {
        pending()?.let { (key, seq, snapshot) -> background { write(key, seq, snapshot) } }
    }

    /** As [flush], returning once everything recorded so far is written. */
    suspend fun flushAndAwait() {
        val waiting = synchronized(inFlight) { inFlight.toList() }
        waiting.forEach { it.join() }
        pending()?.let { (key, seq, snapshot) -> withContext(io) { write(key, seq, snapshot) } }
    }

    /** Background writes not finished yet, for [flushAndAwait]. */
    private val inFlight = mutableListOf<Job>()

    private fun background(block: suspend () -> Unit) {
        val job = scope.launch(io, start = CoroutineStart.LAZY) { block() }
        synchronized(inFlight) { inFlight += job }
        job.invokeOnCompletion { synchronized(inFlight) { inFlight -= job } }
        job.start()
    }

    /** Every month with a file, oldest first. */
    fun months(): List<YearMonth> {
        val files = directory.listFiles() ?: return emptyList()
        return files.mapNotNull { file ->
            file.name.removeSuffix(SUFFIX).takeIf { it != file.name }?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        }.sorted()
    }

    /** The month [month] as written (the open month once flushed); null when there is none or it does not parse. */
    fun read(month: YearMonth): StoredBucket? {
        val file = File(directory, "$month$SUFFIX")
        if (!file.exists()) return null
        return runCatching { json.decodeFromString(StoredBucket.serializer(), file.readText(Charsets.UTF_8)) }
            .onFailure { Log.w(TAG, "Listening for $month unreadable: ${it.message}") }
            .getOrNull()
            ?.takeIf { it.schemaVersion <= SCHEMA_VERSION }
    }

    /** Every month, for a backup (the open month written first). */
    suspend fun exportAll(): List<StoredBucket> {
        flushAndAwait()
        return withContext(io) { months().mapNotNull(::read) }
    }

    /**
     * Replaces all listening with [buckets] (a restore): a replace, never a merge, so restoring twice does not double anything. Months
     * that do not parse as "YYYY-MM" are skipped. False when a file could not be written: the listening there was is still there then.
     */
    suspend fun importAll(buckets: List<StoredBucket>): Boolean = withContext(io) {
        val months = buckets.mapNotNull { bucket ->
            runCatching { YearMonth.parse(bucket.month).toString() }.getOrNull()?.let { it to bucket.copy(schemaVersion = SCHEMA_VERSION, month = it) }
        }.toMap()
        writeLock.withLock {
            // All of them beside the old ones first: only when every one is on disk do they take their places.
            if (!months.all { (month, bucket) -> runCatching { writeTo(File(directory, "$month$NEW_SUFFIX"), bucket) }.isSuccess }) {
                months.keys.forEach { File(directory, "$it$NEW_SUFFIX").delete() }
                return@withLock false
            }
            synchronized(lock) {
                open = null
                dirty = false
                // The restored months are in this version's schema.
                readOnlyMonths.clear()
                // Writes still on their way are of the old history.
                importedAtSeq = snapshotSeq
            }
            writtenSeq.clear()
            val placed = months.keys.map { month -> runCatching { place(File(directory, "$month$NEW_SUFFIX"), File(directory, "$month$SUFFIX")) }.isSuccess }
            val kept = months.keys.mapTo(HashSet()) { "$it$SUFFIX" }
            directory.listFiles()?.forEach { if (it.name !in kept) it.delete() }
            placed.all { it }
        }
    }

    /** Forgets all listening (Settings > Clear listening history). */
    suspend fun clear() {
        importAll(emptyList())
    }

    private fun pending(): Triple<String, Long, StoredBucket>? = synchronized(lock) {
        if (!dirty) return null
        val bucket = open ?: return null
        dirty = false
        Triple(bucket.key, ++snapshotSeq, bucket.snapshot())
    }

    private suspend fun write(key: String, seq: Long, snapshot: StoredBucket) = writeLock.withLock {
        if (seq <= importedAtSeq || (writtenSeq[key] ?: 0L) > seq) return@withLock
        if (synchronized(lock) { key in readOnlyMonths }) return@withLock
        runCatching { writeFile(key, snapshot) }
            .onSuccess { writtenSeq[key] = seq }
            .onFailure { Log.w(TAG, "Listening for $key not written: ${it.message}") }
    }

    private fun writeFile(key: String, snapshot: StoredBucket) {
        val temporary = File(directory, "$key$SUFFIX.tmp")
        writeTo(temporary, snapshot)
        place(temporary, File(directory, "$key$SUFFIX"))
    }

    private fun writeTo(file: File, snapshot: StoredBucket) {
        directory.mkdirs()
        FileOutputStream(file).use { out ->
            out.write(json.encodeToString(StoredBucket.serializer(), snapshot).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
    }

    /** [temporary] in [file]'s place, over the one there was. */
    private fun place(temporary: File, file: File) {
        if (!temporary.renameTo(file) && !(file.delete() && temporary.renameTo(file))) {
            temporary.delete()
            error("rename failed")
        }
    }

    /** The bucket for [month], opened from its file or new; the month before is written out first. Under [lock]. */
    private fun bucketFor(month: YearMonth): OpenBucket {
        val key = month.toString()
        open?.takeIf { it.key == key }?.let { return it }
        open?.takeIf { dirty }?.let { previous ->
            val stale = previous.snapshot()
            val seq = ++snapshotSeq
            background { write(previous.key, seq, stale) }
        }
        dirty = false
        val bucket = OpenBucket.of(key, openStored(month) ?: StoredBucket(month = key))
        open = bucket
        prune(bucket)
        return bucket
    }

    /**
     * The month [month]'s file for writing on, under [lock]. A file a newer version wrote (the app was downgraded) is never written
     * over: the month is marked read-only ([readOnlyMonths]) and its new listening stays in memory. A file that does not parse is
     * moved aside to `<name>.bad-<millis>` first, as the other stores do, so starting the month again empty loses nothing on disk.
     */
    private fun openStored(month: YearMonth): StoredBucket? {
        val file = File(directory, "$month$SUFFIX")
        if (!file.exists()) return null
        val parsed = runCatching { json.decodeFromString(StoredBucket.serializer(), file.readText(Charsets.UTF_8)) }
        val bucket = parsed.getOrNull()
        if (bucket != null && bucket.schemaVersion <= SCHEMA_VERSION) return bucket
        if (bucket != null || newerSchema(file)) {
            Log.w(TAG, "Listening for $month is from a newer version: not written")
            readOnlyMonths += month.toString()
            return null
        }
        val aside = File(directory, "$month$SUFFIX$BAD_SUFFIX${clock()}")
        Log.w(TAG, "Listening for $month unreadable (${parsed.exceptionOrNull()?.message}); kept as ${aside.name}")
        runCatching { if (!file.renameTo(aside)) file.copyTo(aside, overwrite = true).also { file.delete() } }
            .onFailure { readOnlyMonths += month.toString() }
        return null
    }

    /** Whether [file] names a schema newer than this version's, even though it does not parse as a month. */
    private fun newerSchema(file: File): Boolean = runCatching {
        val root = json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        (root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 0) > SCHEMA_VERSION
    }.getOrDefault(false)

    /** Drops months past [KEEP_MONTHS] and the least-heard entries past the caps. */
    private fun prune(bucket: OpenBucket) {
        val existing = months()
        if (existing.size > KEEP_MONTHS) existing.take(existing.size - KEEP_MONTHS).forEach { File(directory, "$it$SUFFIX").delete() }
        bucket.tracks.trimTo(MAX_TRACKS) { it.ms }
        bucket.artists.trimTo(MAX_NAMES) { it.ms }
        bucket.albums.trimTo(MAX_NAMES) { it.ms }
    }

    private class OpenBucket(
        val key: String,
        val tracks: MutableMap<String, TrackEntry>,
        val artists: MutableMap<String, NameEntry>,
        val albums: MutableMap<String, NameEntry>,
        val hours: LongArray,
        val days: MutableMap<Int, Long>,
    ) {
        fun snapshot() = StoredBucket(
            month = key,
            tracks = tracks.values.map { it.copy(days = it.days.copyDays()) },
            artists = artists.values.map { it.copy(days = it.days.copyDays()) },
            albums = albums.values.map { it.copy(days = it.days.copyDays()) },
            hours = hours.toList(),
            days = days.toMap(),
        )

        companion object {
            fun of(key: String, stored: StoredBucket) = OpenBucket(
                key = key,
                tracks = stored.tracks.associateByTo(LinkedHashMap()) { it.id },
                artists = stored.artists.associateByTo(LinkedHashMap()) { it.key },
                albums = stored.albums.associateByTo(LinkedHashMap()) { it.key },
                hours = LongArray(24) { stored.hours.getOrElse(it) { 0L } },
                days = stored.days.toMutableMap(),
            )
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val DIRECTORY = "listening"
        const val KEEP_MONTHS = 36
        const val MAX_TRACKS = 600
        const val MAX_NAMES = 400
        private const val SUFFIX = ".json"
        /** A restored month, until all of them are written. */
        private const val NEW_SUFFIX = ".new"
        private const val BAD_SUFFIX = ".bad-"
        private const val TAG = "OneMusicListening"

        /** Defaults written, so every file names its schema; nulls left out. */
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        private fun MutableMap<String, DayStats>.add(day: String, ms: Long, plays: Int) {
            val stats = getOrPut(day, ::DayStats)
            stats.ms += ms
            stats.plays += plays
        }

        private fun MutableMap<String, DayStats>.copyDays(): MutableMap<String, DayStats> =
            mapValuesTo(LinkedHashMap()) { it.value.copy() }

        private inline fun <V> MutableMap<String, V>.trimTo(limit: Int, crossinline weight: (V) -> Long) {
            if (size <= limit) return
            entries.sortedBy { weight(it.value) }.take(size - limit).map { it.key }.forEach { remove(it) }
        }
    }
}
