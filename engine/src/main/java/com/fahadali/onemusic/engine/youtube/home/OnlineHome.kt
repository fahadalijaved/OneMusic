package com.fahadali.onemusic.engine.youtube.home

import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.HomeFeed
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The network side of the home feed, as plain functions, so [OnlineHome] tests with fakes. */
data class HomeFetchers(
    /** The core feed's first page and its continuation. */
    val home: suspend () -> Result<HomeFeed>,
    /** The account's recently played shelf (null signed out, or with no history). */
    val recents: suspend () -> Result<HomeShelf?>,
    /** The shelves of one extra feed ([supplementIds]). */
    val supplement: suspend (String) -> Result<List<HomeShelf>>,
    /** The page a continuation token points at. */
    val more: suspend (String) -> Result<HomeFeed>,
    /** The feed for one of its moods. */
    val mood: suspend (MoodGenre) -> Result<List<HomeShelf>> = { Result.success(emptyList()) },
    val supplementIds: List<String> = OnlineMusic.HOME_SUPPLEMENT_BROWSE_IDS,
) {
    companion object {
        /** The real feeds, through [OnlineMusic] (on its IO threads). */
        fun online(): HomeFetchers = HomeFetchers(
            home = { OnlineMusic.home() },
            recents = { OnlineMusic.homeRecentlyPlayed() },
            supplement = { OnlineMusic.homeSupplement(it) },
            more = { OnlineMusic.moreHome(it) },
            mood = { OnlineMusic.homeMood(it) },
        )
    }
}

/** The home feed's first page as kept between starts, and when it was kept. */
data class HomeSnapshot(val shelves: List<HomeShelf>, val savedAt: Long, val moods: List<MoodGenre> = emptyList())

/** Where [OnlineHome] keeps its first page per account (OnlineCache in the app). */
interface HomeSnapshots {
    /** The page kept for [account], or null when there is none (never an error). */
    suspend fun read(account: String): HomeSnapshot?

    /** Keeps [shelves] and the feed's [moods] for [account]; the write happens later, off the caller's thread. */
    fun write(account: String, shelves: List<HomeShelf>, moods: List<MoodGenre>)
}

/** What the YouTube Music tab shows of the home feed. */
data class HomeState(
    val shelves: List<HomeShelf> = emptyList(),
    /** [shelves] are the kept copy, not yet replaced by the network's. */
    val fromCache: Boolean = false,
    /** When [shelves] were fetched (epoch millis); null before any. */
    val savedAt: Long? = null,
    /** The first page is being fetched (with or without [shelves] on screen). */
    val loading: Boolean = false,
    /** A further page is being fetched. */
    val loadingMore: Boolean = false,
    /** Why the last fetch of the first page failed; null when it did not. [shelves] (a kept copy) stay. */
    val failure: Throwable? = null,
    /** A further page can be asked for ([OnlineHome.loadMore]). */
    val canLoadMore: Boolean = false,
    /**
     * The last further page failed. The list's end no longer asks again by itself (it would ask in a loop while the end is on screen):
     * only the listener's Try again does ([OnlineHome.loadMore] with `retry`).
     */
    val moreFailed: Boolean = false,
    /** The moods YouTube offers for the feed. */
    val moods: List<MoodGenre> = emptyList(),
    /** The mood chosen ([OnlineHome.choose]); null, the whole feed. */
    val mood: MoodGenre? = null,
    /** The chosen mood's feed; null while it is fetched, and when that failed ([moodFailed]). */
    val moodShelves: List<HomeShelf>? = null,
    val moodFailed: Boolean = false,
)

/**
 * The home feed for the YouTube Music tab: the kept first page at once, then the network's.
 *
 * A load fetches the core feed, the recently played shelf and each supplement in parallel. The page is put together in one order
 * whatever order they arrive in (recents, the core feed, the supplements in [HomeFetchers.supplementIds] order, then any further
 * pages) and cleaned by [withoutRepeats]. Until the core feed answers, the kept copy stays on screen; a failed supplement or
 * recents shelf only leaves its shelves out. Each load has a generation: a newer one (a refresh, an account switch) cancels the
 * older and its late answers are dropped.
 *
 * Every function is safe from the main thread; the work runs in [scope].
 */
class OnlineHome(
    private val fetch: HomeFetchers,
    private val snapshots: HomeSnapshots?,
    private val scope: CoroutineScope,
    private val accountKey: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = mutable.asStateFlow()

    private val lock = Mutex()
    private var generation = 0L
    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var recentsJob: Job? = null
    private var moodJob: Job? = null
    private var loadedFor: String? = null
    private var parts = Parts()

    /** The pieces of the page one load gathered. */
    private class Parts {
        var recents: HomeShelf? = null
        var core: List<HomeShelf>? = null
        var moods: List<MoodGenre> = emptyList()
        val supplements = LinkedHashMap<String, List<HomeShelf>>()
        val more = ArrayList<List<HomeShelf>>()
        var continuation: String? = null
        val tokensSeen = HashSet<String>()
    }

    /** Shows the feed: the kept copy, then the network's. Does nothing while a load runs or once loaded for this account. */
    fun start() {
        val account = accountKey()
        if (loadedFor == account && (loadJob?.isActive == true || mutable.value.shelves.isNotEmpty())) return
        load(account, showKept = true)
    }

    /** Fetches the feed again. What is on screen stays until the new first page is ready. */
    fun refresh() {
        mutable.value.mood?.let(::fetchMood)
        val account = accountKey()
        load(account, showKept = loadedFor != account)
    }

    /**
     * Fetches the next page. Ends for good on a token seen before, or on a page that adds nothing new. After a failed page only a
     * [retry] (the listener's Try again) asks again; the list's end coming on screen does not.
     */
    fun loadMore(retry: Boolean = false) {
        if (loadJob?.isActive == true || moreJob?.isActive == true) return
        if (mutable.value.moreFailed && !retry) return
        val token = parts.continuation ?: return
        val gen = generation
        mutable.update { it.copy(loadingMore = true, moreFailed = false) }
        moreJob = scope.launch {
            val page = safely { fetch.more(token) }
            lock.withLock {
                if (gen != generation) return@withLock
                parts.tokensSeen += token
                page.onSuccess { feed ->
                    val before = assemble(parts).sumOf { it.items.size }
                    parts.more += feed.shelves
                    val after = assemble(parts)
                    val grew = after.sumOf { it.items.size } > before
                    parts.continuation = feed.continuation?.takeIf { grew && it !in parts.tokensSeen }
                    publish { it.copy(shelves = after, loadingMore = false, canLoadMore = parts.continuation != null, moreFailed = false) }
                }.onFailure {
                    publish { it.copy(loadingMore = false, moreFailed = true) }
                }
            }
        }
    }

    /** [mood]'s feed in place of the whole one (null: the whole one again, which stayed as it was). */
    fun choose(mood: MoodGenre?) {
        moodJob?.cancel()
        mutable.update { it.copy(mood = mood, moodShelves = null, moodFailed = false) }
        mood?.let(::fetchMood)
    }

    /** What shows stays until the answer is here. */
    private fun fetchMood(mood: MoodGenre) {
        moodJob?.cancel()
        mutable.update { it.copy(moodFailed = false) }
        moodJob = scope.launch {
            val answer = safely { fetch.mood(mood) }
            mutable.update { now ->
                when {
                    now.mood != mood -> now
                    answer.isSuccess -> now.copy(moodShelves = answer.getOrThrow())
                    else -> now.copy(moodFailed = now.moodShelves == null)
                }
            }
        }
    }

    /** After a play: only the lead recently played shelf is fetched again, and the rest of the page stays as it is. */
    fun refreshRecents() {
        if (loadJob?.isActive == true || recentsJob?.isActive == true || parts.core == null) return
        val gen = generation
        recentsJob = scope.launch {
            val recents = safely { fetch.recents() }.getOrNull() ?: return@launch
            lock.withLock {
                if (gen != generation) return@withLock
                parts.recents = recents
                publish { it.copy(shelves = assemble(parts)) }
            }
        }
    }

    private fun load(account: String, showKept: Boolean) {
        loadJob?.cancel()
        moreJob?.cancel()
        recentsJob?.cancel()
        val gen = ++generation
        val switched = loadedFor != account
        loadedFor = account
        parts = Parts()
        mutable.update {
            if (switched) {
                moodJob?.cancel()
                HomeState(loading = true)
            } else {
                it.copy(loading = true, failure = null, loadingMore = false, canLoadMore = false, moreFailed = false)
            }
        }
        loadJob = scope.launch {
            if (showKept) {
                val kept = runCatching { snapshots?.read(account) }.getOrNull()
                if (kept != null && kept.shelves.isNotEmpty()) {
                    lock.withLock {
                        if (gen == generation && parts.core == null) {
                            publish { it.copy(shelves = kept.shelves, fromCache = true, savedAt = kept.savedAt, moods = kept.moods) }
                        }
                    }
                }
            }
            val failure = fetchFirstPage(gen)
            lock.withLock {
                if (gen != generation) return@withLock
                if (failure != null) {
                    publish { it.copy(loading = false, failure = failure) }
                } else {
                    val firstPage = assemble(parts)
                    publish { it.copy(loading = false, failure = null, canLoadMore = parts.continuation != null) }
                    snapshots?.write(account, firstPage, parts.moods)
                }
            }
        }
    }

    /** Fetches every piece of the first page, publishing as they come once the core feed is in; the core feed's failure, if any. */
    private suspend fun fetchFirstPage(gen: Long): Throwable? = coroutineScope {
        val recents = async {
            val shelf = safely { fetch.recents() }.getOrNull() ?: return@async
            lock.withLock {
                if (gen != generation) return@withLock
                parts.recents = shelf
                if (parts.core != null) publish { it.copy(shelves = assemble(parts)) }
            }
        }
        val supplements = fetch.supplementIds.map { id ->
            async {
                val shelves = safely { fetch.supplement(id) }.getOrNull() ?: return@async
                lock.withLock {
                    if (gen != generation) return@withLock
                    parts.supplements[id] = shelves
                    if (parts.core != null) publish { it.copy(shelves = assemble(parts)) }
                }
            }
        }
        val core = safely { fetch.home() }
        core.onSuccess { feed ->
            lock.withLock {
                if (gen != generation) return@withLock
                parts.core = feed.shelves
                parts.continuation = feed.continuation
                parts.moods = feed.moods
                feed.continuation?.let { parts.tokensSeen += it }
                publish {
                    // The mood chosen is no longer offered: the whole feed again.
                    val mood = it.mood?.takeIf { chosen -> feed.moods.any { offered -> offered.title == chosen.title } }
                    it.copy(
                        shelves = assemble(parts), fromCache = false, savedAt = clock(), moods = feed.moods,
                        mood = mood, moodShelves = it.moodShelves.takeIf { mood != null }, moodFailed = it.moodFailed && mood != null,
                    )
                }
            }
        }
        (supplements + recents).awaitAll()
        core.exceptionOrNull()
    }

    /** [call]'s answer, with a thrown failure (not a cancellation) turned into a failed result. */
    private suspend fun <T> safely(call: suspend () -> Result<T>): Result<T> = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun publish(change: (HomeState) -> HomeState) {
        mutable.update(change)
    }

    private fun assemble(parts: Parts): List<HomeShelf> {
        val ordered = buildList {
            parts.recents?.let(::add)
            addAll(parts.core.orEmpty())
            fetch.supplementIds.forEach { id -> parts.supplements[id]?.let(::addAll) }
            parts.more.forEach(::addAll)
        }
        return ordered.withoutRepeats()
    }
}
