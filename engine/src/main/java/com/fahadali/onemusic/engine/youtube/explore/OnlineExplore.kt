package com.fahadali.onemusic.engine.youtube.explore

import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.home.withoutRepeats
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.KeyedMix
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** The network side of Explore, as plain functions, so [OnlineExplore] tests with fakes. */
data class ExploreFetchers(
    val moods: suspend () -> Result<List<MoodGenreSection>>,
    /** The shelves of one extra feed ([supplementIds]: new releases, explore). */
    val supplement: suspend (String) -> Result<List<HomeShelf>>,
    /** The first cover behind one mood or genre button, for its tile. */
    val artwork: suspend (browseId: String, params: String?) -> Result<String?>,
    /** The shelves one mood or genre button opens. */
    val moodShelves: suspend (browseId: String, params: String?) -> Result<List<HomeShelf>>,
    /** The signed-in "Mixed for you" cards with their English titles (empty signed out). */
    val mixes: suspend () -> Result<List<KeyedMix>>,
    val supplementIds: List<String> = OnlineMusic.HOME_SUPPLEMENT_BROWSE_IDS,
) {
    companion object {
        fun online(): ExploreFetchers = ExploreFetchers(
            moods = { OnlineMusic.moodAndGenres() },
            supplement = { OnlineMusic.homeSupplement(it) },
            artwork = { id, params -> OnlineMusic.moodGenreArtwork(id, params) },
            moodShelves = { id, params -> OnlineMusic.moodGenreShelves(id, params) },
            mixes = { OnlineMusic.mixedForYouKeyed() },
        )
    }
}

/** Explore as last fetched, and when. */
data class ExploreSnapshot(val sections: List<MoodGenreSection>, val shelves: List<HomeShelf>, val savedAt: Long)

/** Where [OnlineExplore] keeps its last page (OnlineCache in the app). */
interface ExploreSnapshots {
    suspend fun read(): ExploreSnapshot?

    fun write(sections: List<MoodGenreSection>, shelves: List<HomeShelf>)
}

/** What Explore shows. */
data class ExploreState(
    /** The Moods & genres buttons, each gaining its cover as it is found. */
    val sections: List<MoodGenreSection> = emptyList(),
    /** New releases and the explore feed's shelves. */
    val shelves: List<HomeShelf> = emptyList(),
    val fromCache: Boolean = false,
    val savedAt: Long? = null,
    val loading: Boolean = false,
    /** Why the moods could not be fetched; the shelves and a kept copy stay. */
    val failure: Throwable? = null,
)

/**
 * Explore: the Moods & genres buttons and the new releases and explore feeds, fetched together; then the buttons' covers, four
 * at a time ([ARTWORK_PARALLEL]) so the grid gains real art without saturating the connection or holding the list back. A failed
 * supplement only leaves its shelves out. The kept copy shows first. A mood page and the Mixes page are flows of their own.
 */
class OnlineExplore(
    private val fetch: ExploreFetchers,
    private val snapshots: ExploreSnapshots?,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(ExploreState())
    val state: StateFlow<ExploreState> = mutable.asStateFlow()

    private var job: Job? = null

    /** Fetches Explore (the kept copy first, the first time). Does nothing while a fetch runs. */
    fun load() {
        if (job?.isActive == true) return
        val first = mutable.value.sections.isEmpty() && mutable.value.shelves.isEmpty()
        mutable.update { it.copy(loading = true, failure = null) }
        job = scope.launch {
            if (first) {
                runCatching { snapshots?.read() }.getOrNull()?.let { kept ->
                    mutable.update {
                        if (it.sections.isEmpty() && it.shelves.isEmpty()) {
                            it.copy(sections = kept.sections, shelves = kept.shelves, fromCache = true, savedAt = kept.savedAt)
                        } else {
                            it
                        }
                    }
                }
            }
            val (moods, shelves) = coroutineScope {
                val moods = async { safely { fetch.moods() } }
                val supplements = fetch.supplementIds.map { id -> async { safely { fetch.supplement(id) }.getOrNull().orEmpty() } }
                moods.await() to supplements.awaitAll().flatten().withoutRepeats()
            }
            val sections = moods.getOrNull()
            mutable.update {
                when {
                    sections != null -> ExploreState(
                        sections = sections.withCoversFrom(it.sections),
                        shelves = shelves.ifEmpty { it.shelves },
                        savedAt = clock(),
                    )
                    else -> it.copy(
                        shelves = shelves.ifEmpty { it.shelves },
                        loading = false,
                        failure = moods.exceptionOrNull(),
                    )
                }
            }
            if (sections != null) {
                // Only the tiles still without a cover after the kept copy's were taken over are asked for.
                loadCovers(mutable.value.sections)
                snapshots?.write(mutable.value.sections, mutable.value.shelves)
            }
        }
    }

    /** One mood or genre's shelves: Loading, then Success, or Error when it failed or holds nothing. */
    fun mood(browseId: String, params: String?): Flow<UiState<List<HomeShelf>>> = flow {
        emit(UiState.Loading)
        val result = safely { fetch.moodShelves(browseId, params) }
        emit(
            result.fold(
                onSuccess = { shelves -> if (shelves.isEmpty()) UiState.Error(EMPTY) else UiState.Success(shelves.withoutRepeats()) },
                onFailure = { UiState.Error(it.message ?: FAILED) },
            ),
        )
    }

    /** The Mixes page: Loading, then the grouped mixes, or Error when they could not be fetched. */
    fun mixes(): Flow<UiState<MixSections>> = flow {
        emit(UiState.Loading)
        emit(safely { fetch.mixes() }.fold({ UiState.Success(groupMixes(it)) }, { UiState.Error(it.message ?: FAILED) }))
    }

    /**
     * The covers of the tiles in [sections] that have none, [ARTWORK_PARALLEL] at a time. They are put on the page [COVER_BATCH] at a
     * time (and the rest at the end), so the page is rebuilt a few times rather than once per tile while the listener scrolls.
     */
    private suspend fun loadCovers(sections: List<MoodGenreSection>) {
        val missing = sections.flatMap(MoodGenreSection::items).filter { it.thumbnailUrl == null }
        if (missing.isEmpty()) return
        val limiter = Semaphore(ARTWORK_PARALLEL)
        val found = Mutex()
        val batch = LinkedHashMap<Pair<String, String?>, String>()
        fun flush() {
            if (batch.isEmpty()) return
            val covers = HashMap(batch)
            batch.clear()
            mutable.update { state -> state.copy(sections = state.sections.withCovers(covers)) }
        }
        coroutineScope {
            missing.forEach { item ->
                launch {
                    val art = limiter.withPermit { safely { fetch.artwork(item.browseId, item.params) }.getOrNull() } ?: return@launch
                    found.withLock {
                        batch[item.browseId to item.params] = art
                        if (batch.size >= COVER_BATCH) flush()
                    }
                }
            }
        }
        found.withLock { flush() }
    }

    private suspend fun <T> safely(call: suspend () -> Result<T>): Result<T> = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    companion object {
        /** Covers fetched at once. */
        const val ARTWORK_PARALLEL = 4

        /** Covers put on the page together. */
        const val COVER_BATCH = 8

        /** [UiState.Error]'s message for a page with nothing on it; the app shows its own words. */
        const val EMPTY = "empty"
        const val FAILED = "failed"
    }
}

/** These buttons with the covers [previous] (a kept copy) already had for the same browse request. */
private fun List<MoodGenreSection>.withCoversFrom(previous: List<MoodGenreSection>): List<MoodGenreSection> {
    val covers = previous.flatMap { it.items }.filter { it.thumbnailUrl != null }.associate { (it.browseId to it.params) to it.thumbnailUrl }
    if (covers.isEmpty()) return this
    return map { section ->
        section.copy(items = section.items.map { item -> item.copy(thumbnailUrl = item.thumbnailUrl ?: covers[item.browseId to item.params]) })
    }
}

private fun List<MoodGenreSection>.withCovers(covers: Map<Pair<String, String?>, String>): List<MoodGenreSection> = map { section ->
    section.copy(items = section.items.map { item -> covers[item.browseId to item.params]?.let { item.copy(thumbnailUrl = it) } ?: item })
}
