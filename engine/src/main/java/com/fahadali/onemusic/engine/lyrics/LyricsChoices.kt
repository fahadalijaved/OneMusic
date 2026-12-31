package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File

/**
 * What the listener set for one song's lyrics: a timing offset ("This song" in the offset sheet) and the source they picked in the
 * source sheet. Kept by [LyricsTrack.key] in `filesDir/lyrics/choices.json` (backed up with the app's files), at most
 * [MAX_SONGS] songs, the ones changed longest ago dropped first.
 *
 * Changes are seen at once ([songs]); the file is written [WRITE_DELAY_MS] after the last change, so dragging the offset slider
 * writes once. The file is read on [io] the first time it is needed ([load]); until then every song reads as unset.
 */
class LyricsChoices(
    file: File,
    private val scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** One song's choices. A null field is "not set": the global offset, the automatic source. */
    @Serializable
    data class Choice(
        val offsetMs: Int? = null,
        val source: String? = null,
        /** When this song's choices last changed (epoch ms): the oldest go first past [MAX_SONGS]. */
        val at: Long = 0L,
    )

    @Serializable
    data class ChoicesFile(val songs: Map<String, Choice> = emptyMap())

    private val store = JsonFileStore(file, ChoicesFile.serializer(), SCHEMA_VERSION, ::ChoicesFile, scope, io, clock = clock)

    private val mutable = MutableStateFlow<Map<String, Choice>>(emptyMap())

    /** Every song's choices as set now (empty until [load] has read the file). */
    val songs: StateFlow<Map<String, Choice>> = mutable.asStateFlow()

    private val loadLock = Mutex()

    @Volatile private var loaded = false
    private var pendingWrite: Job? = null // guarded by this

    /** Reads the file (once). */
    suspend fun load() {
        if (loaded) return
        loadLock.withLock {
            if (loaded) return
            val read = store.load().songs
            // A change made before the file was read is kept over the file's value for that song.
            mutable.update { early -> read + early }
            loaded = true
        }
    }

    /** [key]'s own offset in ms, or null when it follows the global one. */
    fun offsetOf(key: String): Int? = mutable.value[key]?.offsetMs

    /** The source picked for [key], or null for the automatic choice. */
    fun sourceOf(key: String): LyricsSource? = LyricsSource.of(mutable.value[key]?.source)

    /** Sets [key]'s offset ([ms], kept within ±[MAX_OFFSET_MS]); null goes back to the global one. */
    suspend fun setOffset(key: String, ms: Int?) = edit(key) { it.copy(offsetMs = ms?.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)) }

    /** Picks [source] for [key]; null goes back to the automatic choice. */
    suspend fun setSource(key: String, source: LyricsSource?) = edit(key) { it.copy(source = source?.word) }

    /** Forgets every choice for [key]. */
    suspend fun forget(key: String) {
        load()
        if (key !in mutable.value) return
        mutable.update { it - key }
        scheduleWrite()
    }

    /** Writes now whatever is waiting (tests, and before the process may go). */
    suspend fun flush() {
        synchronized(this) {
            pendingWrite?.cancel()
            pendingWrite = null
        }
        writeNow()
        store.flush()
    }

    private suspend fun edit(key: String, change: (Choice) -> Choice) {
        load()
        mutable.update { songs ->
            val before = songs[key] ?: Choice()
            val after = change(before).copy(at = clock())
            val next = if (after.offsetMs == null && after.source == null) songs - key else songs + (key to after)
            if (next.size <= MAX_SONGS) next else next.entries.sortedByDescending { it.value.at }.take(MAX_SONGS).associate { it.toPair() }
        }
        scheduleWrite()
    }

    /** Edits come from the screens and from the repository's IO threads alike. */
    @Synchronized
    private fun scheduleWrite() {
        pendingWrite?.cancel()
        pendingWrite = scope.launch {
            delay(WRITE_DELAY_MS)
            writeNow()
        }
    }

    private suspend fun writeNow() {
        val snapshot = mutable.value
        store.update { file -> if (file.songs == snapshot) file else ChoicesFile(snapshot) }
    }

    companion object {
        /** The file, under the app's files folder. */
        const val FILE_NAME = "lyrics/choices.json"

        const val SCHEMA_VERSION = 1
        const val MAX_SONGS = 2_000
        const val MAX_OFFSET_MS = 5_000
        const val WRITE_DELAY_MS = 1_000L
    }
}
