package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

/** What the library holds. */
sealed interface LibraryState {
    /** Nothing read yet. */
    data object Loading : LibraryState

    /** The music permission is not given: there is nothing to show. */
    data object NoAccess : LibraryState

    /**
     * The songs on this phone (by title, hidden folders left out) and their albums, artists, folders, genres and composers, with indexes to find
     * a song by id or path. [revision] grows with every new read; [fromCache]: these are the last start's songs, shown while MediaStore
     * is asked again.
     */
    class Ready(
        val songs: List<Song>,
        val albums: List<LibraryGroup>,
        val artists: List<LibraryGroup>,
        val folders: List<LibraryGroup>,
        val revision: Long,
        val fromCache: Boolean,
        val genres: List<LibraryGroup> = emptyList(),
        val composers: List<LibraryGroup> = emptyList(),
    ) : LibraryState {
        /** Songs by id ([Song.videoId], the content URI). */
        val byId: Map<String, Song> = songs.associateBy { it.videoId }

        /** Songs by file path. */
        val byPath: Map<String, Song> = songs.mapNotNull { song -> song.localPath?.let { it to song } }.toMap()

        /** Songs by title in lower case, to find a kept song again after its file moved ([resolve]). Built when first asked. */
        val byTitle: Map<String, List<Song>> by lazy { songs.groupBy { it.title.lowercase(Locale.ROOT) } }

        private val groups: Map<String, LibraryGroup> by lazy { (albums + artists + folders + genres + composers).associateBy { it.key } }

        /** The folders as a tree, with those that only hold others ([LibraryGroups.folderTree]). Built when first asked. */
        val folderTree: List<LibraryGroup> by lazy { LibraryGroups.folderTree(folders) }

        /** The group [key] names, if it is still on the phone; a folder that only holds others too. */
        fun group(key: String): LibraryGroup? =
            groups[key] ?: if (LibraryGroups.kindOf(key) == GroupKind.FOLDER) folderTree.firstOrNull { it.key == key } else null

        /** The songs of [group], in its page's order; ids no longer on the phone are skipped. */
        fun songsOf(group: LibraryGroup): List<Song> = group.songIds.mapNotNull(byId::get)

        override fun toString() = "Ready(${songs.size} songs, revision $revision, fromCache $fromCache)"
    }
}

/**
 * The songs on this phone, kept and followed: the one place that reads MediaStore for the app's lists.
 *
 * Starting ([start]): the last start's songs come out of the [snapshotFile] at once; MediaStore is then asked again in the
 * background (unless its change counter says nothing changed since the snapshot) and replaces them if they differ. Changes
 * MediaStore reports afterwards are gathered over [CHANGE_SETTLE_MS] and read once (a copied album reports one change per file).
 * Settings follow live: "Hide short audio" reads MediaStore again; a hidden folder only filters what is held.
 *
 * Every read, sort and grouping runs off the main thread ([io] for MediaStore and files, [compute] for the rest).
 */
@OptIn(FlowPreview::class)
class LocalLibrary(
    private val reader: Reader,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val snapshotFile: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    private val locale: () -> Locale = Locale::getDefault,
    private val settleMs: Long = CHANGE_SETTLE_MS,
) {

    /** Where the songs come from: MediaStore on the phone ([MediaStoreReader]), a fake in tests. */
    interface Reader {
        /** Whether the music permission is given. */
        fun hasAccess(): Boolean

        /** MediaStore's change counter as one string; null where Android keeps none (before Android 11). */
        fun generation(): String?

        /** Every song, by title. */
        suspend fun read(options: LocalTracks.Options): List<Song>

        /** Which of [ids] (MediaStore row ids) still have a file. */
        suspend fun present(ids: Collection<Long>): Set<Long>

        /** Calls [onChange] whenever MediaStore's audio changes, until the returned handle is closed. */
        fun observe(onChange: () -> Unit): AutoCloseable
    }

    private val mutableState = MutableStateFlow<LibraryState>(LibraryState.Loading)
    val state: StateFlow<LibraryState> = mutableState.asStateFlow()

    private val rescans = Channel<Unit>(Channel.CONFLATED)
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val publishLock = Mutex()

    /** The last read, before hidden folders are taken out. */
    @Volatile private var raw: List<Song>? = null
    @Volatile private var rawFromCache = false

    /** What the snapshot file holds now: its generation and filter, so an unchanged read does not write it again. */
    @Volatile private var snapshotState: Pair<String?, Boolean>? = null

    /** MediaStore's change counter and the filter of the last read: a change report that did not move the counter is not read. */
    @Volatile private var lastRead: Pair<String?, Boolean>? = null

    /** The next rescan reads MediaStore whatever its change counter says (asked for, or a setting changed). */
    @Volatile private var forceNext = false

    /** The snapshot has been written in this run: a read that finds the same songs then leaves it as it is. */
    @Volatile private var snapshotWritten = false
    private var revision = 0L
    private var started: Job? = null
    private var observer: AutoCloseable? = null

    /** Starts reading and following the library; later calls do nothing. */
    @Synchronized
    fun start() {
        if (started != null) return
        started = scope.launch(io) {
            warmStart()
            launch {
                for (request in rescans) {
                    val force = forceNext
                    forceNext = false
                    rescan(force)
                }
            }
            launch { changes.debounce(settleMs).collect { rescans.trySend(Unit) } }
            launch { settings.flow(Keys.FILTER_SHORT_AUDIO).drop(1).collect { forceRescan() } }
            launch { settings.flow(Keys.HIDDEN_FOLDERS).drop(1).collect { republish() } }
        }
    }

    /** Reads MediaStore again (for instance once the permission has just been given). */
    fun refresh() {
        start()
        forceRescan()
    }

    private fun forceRescan() {
        forceNext = true
        rescans.trySend(Unit)
    }

    /** The library once it has been read (or found unreadable): never [LibraryState.Loading]. */
    suspend fun settled(): LibraryState {
        start()
        return state.first { it !is LibraryState.Loading }
    }

    /**
     * The library as it stands, read once at least. If the permission has been given since the last read found none, MediaStore is
     * read now (waiting at most [ACCESS_WAIT_MS]).
     */
    suspend fun current(): LibraryState {
        val settled = settled()
        if (settled !is LibraryState.NoAccess || !reader.hasAccess()) return settled
        refresh()
        return withTimeoutOrNull(ACCESS_WAIT_MS) { state.first { it is LibraryState.Ready } } ?: state.value
    }

    /** Which of [ids] (MediaStore row ids) still have a file; all of them without the permission (nothing can be told missing). */
    suspend fun present(ids: Collection<Long>): Set<Long> = reader.present(ids)

    /** Stops following MediaStore. */
    fun close() {
        observer?.close()
        observer = null
    }

    private suspend fun warmStart() {
        if (!reader.hasAccess()) {
            mutableState.value = LibraryState.NoAccess
        } else {
            val filter = settings[Keys.FILTER_SHORT_AUDIO]
            val snapshot = LibrarySnapshot.read(snapshotFile)?.takeIf { it.filterShortAudio == filter }
            if (snapshot != null) {
                snapshotState = snapshot.generation to snapshot.filterShortAudio
                publish(snapshot.toSongs(), fromCache = true)
            }
            if (snapshot == null || !snapshot.isCurrent(reader.generation(), filter)) {
                rescan()
            } else {
                // MediaStore has not changed since: the snapshot is the library.
                lastRead = snapshot.generation to filter
                rawFromCache = false
                republish()
            }
        }
        observer = reader.observe { changes.tryEmit(Unit) }
    }

    /**
     * Reads MediaStore again. A change report ([force] off) whose change counter has not moved since the last read is passed over:
     * MediaStore reports changes to files the library never lists (and Android before 11 keeps no counter, so it always reads).
     * The snapshot is written when the songs changed; when only its counter is old, once a run at most (the first read after a
     * start), never for every report.
     */
    private suspend fun rescan(force: Boolean = true) {
        if (!reader.hasAccess()) {
            raw = null
            lastRead = null
            mutableState.value = LibraryState.NoAccess
            return
        }
        val filter = settings[Keys.FILTER_SHORT_AUDIO]
        val generation = reader.generation()
        if (!force && generation != null && lastRead == (generation to filter) && raw != null && mutableState.value is LibraryState.Ready) return
        val songs = reader.read(LocalTracks.Options(filterShortAudio = filter))
        lastRead = generation to filter
        val unchanged = songs == raw
        if (!unchanged || rawFromCache || mutableState.value !is LibraryState.Ready) publish(songs, fromCache = false)
        val stale = snapshotState != (generation to filter)
        if (!unchanged || (stale && (!snapshotWritten || snapshotState?.second != filter))) {
            if (LibrarySnapshot.write(snapshotFile, LibrarySnapshot.of(songs, generation, filter))) {
                snapshotState = generation to filter
                snapshotWritten = true
            }
        }
    }

    private suspend fun publish(songs: List<Song>, fromCache: Boolean) {
        raw = songs
        rawFromCache = fromCache
        republish()
    }

    /** Builds the visible library from the last read: hidden folders out, groups made. */
    private suspend fun republish() = publishLock.withLock {
        val songs = raw ?: return@withLock
        val hidden = settings[Keys.HIDDEN_FOLDERS]
        val ready = withContext(compute) {
            val visible = if (hidden.isEmpty()) songs else songs.filterNot { LocalTracks.isHidden(it.localPath, hidden) }
            val here = locale()
            val albums = LibraryGroups.albumsOf(visible, here)
            LibraryState.Ready(
                songs = visible,
                albums = albums,
                artists = LibraryGroups.artistsOf(visible, albums, here),
                folders = LibraryGroups.foldersOf(visible, here),
                revision = ++revision,
                fromCache = rawFromCache,
                genres = LibraryGroups.genresOf(visible, here),
                composers = LibraryGroups.composersOf(visible, here),
            )
        }
        mutableState.value = ready
    }

    companion object {
        /** MediaStore changes this close together are read once. */
        const val CHANGE_SETTLE_MS = 500L

        /** How long [current] waits for a first read once the permission is there. */
        const val ACCESS_WAIT_MS = 15_000L
    }
}
