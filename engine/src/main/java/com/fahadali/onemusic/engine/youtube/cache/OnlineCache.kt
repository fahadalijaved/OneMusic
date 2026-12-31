package com.fahadali.onemusic.engine.youtube.cache

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.youtube.explore.ChartsPage
import com.fahadali.onemusic.engine.youtube.explore.ExploreSnapshot
import com.fahadali.onemusic.engine.youtube.explore.ExploreSnapshots
import com.fahadali.onemusic.engine.youtube.home.HomeSnapshot
import com.fahadali.onemusic.engine.youtube.home.HomeSnapshots
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import java.io.File

/**
 * What the online pages showed last, kept in the app's cache folder ([dir]) so a cold start, a reopened page or no network shows
 * something at once:
 *
 *  - `online-home.json`: the home feed's first page ([HOME_SHELVES] shelves of [SHELF_CARDS] cards at most), for one account;
 *  - `online-explore.json`: Explore's moods and shelves, and the charts' first page for the last [CHART_COUNTRIES] countries;
 *  - `online-library-<account>.json`: one account's library, a file per account;
 *  - `online-pages.json`: the last [PAGES] pages opened, each its header and first [PAGE_SONGS] songs.
 *
 * Every file is a [JsonFileStore] (written aside and renamed; a file that does not parse is moved aside and reads as nothing).
 * The folder is the system's to clear, so a missing file is "no cache", never an error. Accounts are only ever named by their
 * opaque key ([AccountKeys]): no cookie, token, e-mail or name is written. A put changes what is read back at once; the file is
 * written at most once per [WRITE_WINDOW_MS] per feed, on [io]. Art is stored sized to [artPx] (cards) and [rowArtPx] (song rows).
 */
class OnlineCache(
    private val dir: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val artPx: Int = DEFAULT_ART_PX,
    private val rowArtPx: Int = DEFAULT_ROW_ART_PX,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val homeStore by lazy { store(HOME_FILE, CachedHome.serializer(), ::CachedHome) }
    private val exploreStore by lazy { store(EXPLORE_FILE, CachedExplore.serializer(), ::CachedExplore) }
    private val pagesStore by lazy { store(PAGES_FILE, CachedPages.serializer(), ::CachedPages) }
    private val libraryStores = HashMap<String, JsonFileStore<CachedLibrary>>()

    private val lock = Mutex()
    private var home: CachedHome? = null
    private var explore: CachedExplore? = null
    private var pages: CachedPages? = null
    private val libraries = HashMap<String, CachedLibrary>()

    private val homeWrites = Debounced<CachedHome> { homeStore.update { _ -> it } }
    private val exploreWrites = Debounced<CachedExplore> { exploreStore.update { _ -> it } }
    private val pageWrites = Debounced<CachedPages> { pagesStore.update { _ -> it } }
    private val libraryWrites = HashMap<String, Debounced<CachedLibrary>>()

    private val written = java.util.concurrent.atomic.AtomicInteger()

    /** Files written so far (for tests of the write window). */
    internal val writes: Int get() = written.get()

    // ---- Home ---------------------------------------------------------------------------------------------------------

    /** The home page kept for [account], or null. */
    suspend fun home(account: String): CachedHome? = lock.withLock {
        val kept = home ?: homeStore.load().also { home = it }
        kept.takeIf { it.account == account && it.shelves.isNotEmpty() }
    }

    /** Keeps [shelves] as [account]'s home page (the first [HOME_SHELVES], [SHELF_CARDS] cards each). */
    suspend fun putHome(account: String, shelves: List<HomeShelf>, moods: List<MoodGenre> = emptyList()) {
        val value = CachedHome(
            account, clock(), shelves.take(HOME_SHELVES).map { CachedShelf.from(it, artPx, SHELF_CARDS) }, moods.map { CachedMood.from(it, artPx) },
        )
        lock.withLock { home = value }
        homeWrites.offer(value)
    }

    /** The home feed's side of this cache, for [com.fahadali.onemusic.engine.youtube.home.OnlineHome]. */
    val homeSnapshots: HomeSnapshots = object : HomeSnapshots {
        override suspend fun read(account: String) = home(account)?.let { kept ->
            HomeSnapshot(kept.shelves.map { it.toModel() }, kept.savedAt, kept.moods.map { it.toModel() })
        }

        override fun write(account: String, shelves: List<HomeShelf>, moods: List<MoodGenre>) {
            scope.launch(io) { putHome(account, shelves, moods) }
        }
    }

    // ---- Explore and charts -------------------------------------------------------------------------------------------

    suspend fun explore(): CachedExplore? = lock.withLock {
        (explore ?: exploreStore.load().also { explore = it }).takeIf { it.sections.isNotEmpty() || it.shelves.isNotEmpty() || it.charts.isNotEmpty() }
    }

    suspend fun putExplore(sections: List<MoodGenreSection>, shelves: List<HomeShelf>) {
        val value = lock.withLock {
            val current = explore ?: exploreStore.load()
            current.copy(
                savedAt = clock(),
                sections = sections.map { CachedMoodSection.from(it, artPx) },
                shelves = shelves.take(HOME_SHELVES).map { CachedShelf.from(it, artPx, SHELF_CARDS) },
            ).also { explore = it }
        }
        exploreWrites.offer(value)
    }

    /** The charts' first page kept for [country], or null. */
    suspend fun charts(country: String): CachedCharts? = explore()?.charts?.firstOrNull { it.country == country }

    suspend fun putCharts(page: ChartsPage) {
        val value = lock.withLock {
            val current = explore ?: exploreStore.load()
            val entry = CachedCharts(page.country, clock(), page.shelves.take(HOME_SHELVES).map { CachedShelf.from(it, artPx, SHELF_CARDS) })
            current.copy(charts = (listOf(entry) + current.charts.filterNot { it.country == page.country }).take(CHART_COUNTRIES))
                .also { explore = it }
        }
        exploreWrites.offer(value)
    }

    /** Explore's side of this cache, for [com.fahadali.onemusic.engine.youtube.explore.OnlineExplore]. */
    val exploreSnapshots: ExploreSnapshots = object : ExploreSnapshots {
        override suspend fun read() = explore()?.takeIf { it.sections.isNotEmpty() || it.shelves.isNotEmpty() }?.let { kept ->
            ExploreSnapshot(kept.sections.map { it.toModel() }, kept.shelves.map { it.toModel() }, kept.savedAt)
        }

        override fun write(sections: List<MoodGenreSection>, shelves: List<HomeShelf>) {
            scope.launch(io) { putExplore(sections, shelves) }
        }
    }

    // ---- Library ------------------------------------------------------------------------------------------------------

    /** [account]'s library as last pulled, or null. */
    suspend fun library(account: String): CachedLibrary? = lock.withLock {
        val kept = libraries[account] ?: libraryStore(account).load().also { libraries[account] = it }
        kept.takeIf { it.account == account }
    }

    /** Keeps these as [account]'s library (art sized here). */
    suspend fun putLibrary(
        account: String,
        liked: List<Song>,
        likedComplete: Boolean,
        librarySongs: List<Song>,
        playlists: List<UserPlaylist>,
        shelves: List<HomeShelf>,
    ) {
        val value = CachedLibrary(
            account = account,
            savedAt = clock(),
            liked = liked.map { CachedSong.from(it, rowArtPx) },
            likedComplete = likedComplete,
            librarySongs = librarySongs.map { CachedSong.from(it, rowArtPx) },
            playlists = playlists.map { CachedPlaylist.from(it, artPx) },
            shelves = shelves.map { CachedShelf.from(it, artPx) },
        )
        val writer = lock.withLock {
            libraries[account] = value
            libraryWrites.getOrPut(account) { Debounced { libraryStore(account).update { _ -> it } } }
        }
        writer.offer(value)
    }

    // ---- Pages --------------------------------------------------------------------------------------------------------

    /** The page [browseId] as last opened by [account], or null. */
    suspend fun page(browseId: String, account: String): CachedPage? = lock.withLock {
        val kept = pages ?: pagesStore.load().also { pages = it }
        kept.pages.firstOrNull { it.browseId == browseId && it.account == account }
    }

    /** Keeps [page] (its header, first songs and shelves) as the most recently opened, dropping the oldest past [PAGES]. */
    suspend fun putPage(page: DetailPage, account: String) {
        val entry = CachedPage.from(page, account, clock(), artPx, rowArtPx)
        val value = lock.withLock {
            val current = pages ?: pagesStore.load()
            val rest = current.pages.filterNot { it.browseId == entry.browseId && it.account == account }
            CachedPages((listOf(entry) + rest).take(PAGES)).also { pages = it }
        }
        pageWrites.offer(value)
    }

    // ---- Sign-out -----------------------------------------------------------------------------------------------------

    /**
     * Forgets everything kept for [account] (its key): its library file goes, and its home page and pages are taken out of the
     * shared files. Called when the account is signed out of.
     */
    suspend fun forget(account: String) {
        val (store, file) = lock.withLock {
            libraries.remove(account)
            libraryWrites.remove(account)?.cancel()
            val store = libraryStores.remove(account)
            val homeValue = (home ?: homeStore.load()).takeIf { it.account == account }?.let { CachedHome() }
            homeValue?.let { home = it }
            val pagesValue = (pages ?: pagesStore.load()).let { kept ->
                kept.pages.filterNot { it.account == account }.takeIf { it.size != kept.pages.size }?.let(::CachedPages)
            }
            pagesValue?.let { pages = it }
            // Written now, not after the write window; and offered to the window too, so a put still waiting there cannot
            // bring the forgotten account back.
            homeValue?.let { cleared ->
                homeWrites.offer(cleared)
                homeStore.update { _ -> cleared }
            }
            pagesValue?.let { left ->
                pageWrites.offer(left)
                pagesStore.update { _ -> left }
            }
            store to libraryFile(account)
        }
        store?.flush()
        withContext(io) { file.delete() }
    }

    // ---- Files --------------------------------------------------------------------------------------------------------

    private fun libraryFile(account: String) = File(dir, LIBRARY_PREFIX + account + ".json")

    private fun libraryStore(account: String): JsonFileStore<CachedLibrary> =
        libraryStores.getOrPut(account) { store(libraryFile(account).name, CachedLibrary.serializer(), ::CachedLibrary) }

    private fun <T> store(name: String, serializer: KSerializer<T>, empty: () -> T) =
        JsonFileStore(File(dir, name), serializer, SCHEMA_VERSION, empty, scope, io, clock = clock)

    /**
     * Writes the newest value offered at most once per [WRITE_WINDOW_MS]: the first offer starts the window, later ones within it
     * only replace what will be written.
     */
    private inner class Debounced<T : Any>(private val write: suspend (T) -> Unit) {
        private val guard = Any()
        private var pending: T? = null
        private var scheduled = false
        private var cancelled = false

        fun offer(value: T) {
            synchronized(guard) {
                if (cancelled) return
                pending = value
                if (scheduled) return
                scheduled = true
            }
            scope.launch(io) { run() }
        }

        fun cancel() = synchronized(guard) {
            cancelled = true
            pending = null
        }

        private suspend fun run() {
            while (true) {
                delay(WRITE_WINDOW_MS)
                val value = synchronized(guard) {
                    val next = pending
                    pending = null
                    if (next == null) scheduled = false
                    next
                } ?: return
                if (synchronized(guard) { cancelled }) return
                write(value)
                written.incrementAndGet()
            }
        }
    }

    companion object {
        const val HOME_FILE = "online-home.json"
        const val EXPLORE_FILE = "online-explore.json"
        const val PAGES_FILE = "online-pages.json"
        const val LIBRARY_PREFIX = "online-library-"
        const val SCHEMA_VERSION = 1

        const val HOME_SHELVES = 16
        const val SHELF_CARDS = 20
        const val PAGES = 24
        const val PAGE_SONGS = 50
        const val CHART_COUNTRIES = 2

        /** At most one write per feed in this long. */
        const val WRITE_WINDOW_MS = 2_000L

        /** A 144dp card at the densest screens (3x): what the shelf kit asks Coil for. */
        const val DEFAULT_ART_PX = 432

        /** A 48dp row cover at 3x. */
        const val DEFAULT_ROW_ART_PX = 144
    }
}
