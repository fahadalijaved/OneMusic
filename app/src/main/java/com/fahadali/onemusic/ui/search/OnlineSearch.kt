package com.fahadali.onemusic.ui.search

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.BrowseItem
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * What one YouTube Music search found, as the search page shows it. "All" fills the kinds ([top], [songs], [videos], [albums],
 * [artists], [playlists]); a filter tab fills [rows] in YouTube's order, a page at a time ([continuation] asks for the next).
 */
data class OnlineAnswer(
    /** All's top result: the first thing YouTube Music shows (a song, or an album, artist or playlist page). */
    val top: SearchResult? = null,
    val songs: List<Song> = emptyList(),
    val videos: List<Song> = emptyList(),
    val albums: List<BrowseItem> = emptyList(),
    val artists: List<BrowseItem> = emptyList(),
    val playlists: List<BrowseItem> = emptyList(),
    val rows: List<SearchResult> = emptyList(),
    val continuation: String? = null,
    /** All: the videos are still being asked for (the top result and the rest show first). */
    val videosPending: Boolean = false,
    /** The next page is being asked for, or asking for it failed (its row offers Try again). */
    val loadingMore: Boolean = false,
    val moreFailed: Boolean = false,
) {
    val isEmpty: Boolean
        get() = top == null && songs.isEmpty() && videos.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty() &&
            rows.isEmpty() && !videosPending

    /** The songs a filter tab lists (its song and video rows, in order). */
    val rowSongs: List<Song> get() = rows.mapNotNull(::songOf)

    /** [page]'s rows after these (a row already shown is not shown twice), and its token for the next page. */
    fun plus(page: OnlineMusic.SearchPage): OnlineAnswer {
        val seen = rows.mapTo(HashSet(), ::keyOf)
        return copy(rows = rows + page.rows.filter { seen.add(keyOf(it)) }, continuation = page.continuation, loadingMore = false, moreFailed = false)
    }

    companion object {
        /** All's page: its first row is the top result; the rest sorted by kind. [videos]: the Videos page's songs, null while asked. */
        fun ofAll(page: OnlineMusic.SearchPage, videos: List<Song>?): OnlineAnswer {
            val top = page.rows.firstOrNull()
            val rest = page.rows.drop(1)
            val pages = rest.mapNotNull { (it as? SearchResult.Browse)?.item }
            return OnlineAnswer(
                top = top,
                songs = rest.mapNotNull(::songOf).filterNot { it.isVideo },
                videos = videos.orEmpty(),
                albums = pages.filter { it.type == BrowseType.ALBUM },
                artists = pages.filter { it.type == BrowseType.ARTIST },
                playlists = pages.filter { it.type == BrowseType.PLAYLIST },
                videosPending = videos == null,
            )
        }

        /** A filter tab's first page. */
        fun ofRows(page: OnlineMusic.SearchPage): OnlineAnswer =
            OnlineAnswer(rows = page.rows.distinctBy(::keyOf), continuation = page.continuation)

        fun songOf(row: SearchResult?): Song? = when (row) {
            is SearchResult.TopTrack -> row.song
            is SearchResult.Track -> row.song
            is SearchResult.Browse, null -> null
        }

        fun keyOf(row: SearchResult): String = when (row) {
            is SearchResult.TopTrack -> "v:${row.song.videoId}"
            is SearchResult.Track -> "v:${row.song.videoId}"
            is SearchResult.Browse -> "b:${row.item.browseId}"
        }
    }
}

/** What the search page's YouTube Music part shows. */
sealed interface OnlineResults {
    /** Nothing: too few characters, not searched for yet, a tab of the phone's own music, or no YouTube Music search in this build. */
    data object Hidden : OnlineResults

    /** The phone has no connection. */
    data object Offline : OnlineResults

    /** Asked; a spinner row until the answer comes. */
    data object Loading : OnlineResults

    /** The search failed (Try again asks again). */
    data class Failed(val query: String) : OnlineResults

    /** What YouTube Music found for [query] under [filter]. */
    data class Found(val query: String, val filter: SearchFilter, val answer: OnlineAnswer) : OnlineResults {
        /** The songs of the answer: All's songs, or a filter tab's song rows. */
        val songs: List<Song> get() = if (filter == SearchFilter.ALL) answer.songs else answer.rowSongs
    }
}

/** What the search field could become while it is typed in: YouTube Music's own suggestions and the things they name. */
sealed interface Suggested {
    data object Hidden : Suggested

    /** For [query]: [texts] to search for and [entities] (songs, albums, artists) to open or play straight away. */
    data class Found(val query: String, val texts: List<String>, val entities: List<SearchResult>) : Suggested
}

/**
 * YouTube Music's search, each call running its request off the main thread itself. Only [songs] has to be given (a test's lambda);
 * the rest ask for nothing by default.
 */
fun interface OnlineSongSearch {
    /** The first page of a song search. */
    suspend fun songs(query: String): Result<List<Song>>

    /** The first page of [filter]'s results ([OnlineSearchFilter.LIBRARY]: the signed-in account's own library). */
    suspend fun page(query: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> = when (filter) {
        OnlineSearchFilter.ALL, OnlineSearchFilter.SONGS ->
            songs(query).map { songs -> OnlineMusic.SearchPage(songs.map(SearchResult::Track), null) }
        else -> Result.success(OnlineMusic.SearchPage(emptyList(), null))
    }

    /** The page a continuation token points at. */
    suspend fun more(token: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> =
        Result.success(OnlineMusic.SearchPage(emptyList(), null))

    /** Texts YouTube Music would complete [input] to. */
    suspend fun suggestions(input: String): Result<List<String>> = Result.success(emptyList())

    /** Songs, albums and artists to show while [input] is typed. */
    suspend fun typeahead(input: String): Result<List<SearchResult>> = Result.success(emptyList())

    /** The top result is a song: its stream is looked up now, before it is tapped (it nearly always is). Returns at once. */
    fun warm(song: Song) = Unit
}

/**
 * The search page's YouTube Music part as the words and the tabs change.
 *
 * Results ([results]): nothing for fewer than [MIN_CHARS] characters or before the words are searched for (the keyboard's search key,
 * a suggestion or a recent search), Offline without a connection, otherwise a spinner at once and the answer when it comes. "All"
 * asks for its page and the videos together and shows its page (the top result first) as soon as it lands; a filter tab asks for its
 * first page, and each [more] tick for the next one. A tab already answered for these words shows again without asking (a retry
 * asks again). New words, a change of tab or connection, or a retry cancel the request under way (one in flight at a time).
 *
 * Suggestions ([suggestions]): while the words are typed (not yet searched for), [SETTLE_MS] after the last key; none offline.
 */
object OnlineSearch {
    const val MIN_CHARS = 2
    const val SETTLE_MS = 400L
    const val MAX_SONGS = 20

    /** Suggested things and texts the typing state shows at most. */
    const val MAX_ENTITIES = 3
    const val MAX_TEXTS = 6

    private data class Ask(val query: String, val filter: SearchFilter, val submitted: Boolean, val online: Boolean, val signedIn: Boolean, val retry: Int)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun results(
        input: Flow<SearchInput>,
        online: Flow<Boolean>,
        signedIn: Flow<Boolean>,
        retries: Flow<Int>,
        more: StateFlow<Int>,
        search: OnlineSongSearch,
    ): Flow<OnlineResults> {
        // What this query's tabs answered, so going back to one shows it again; dropped with the query.
        val kept = HashMap<SearchFilter, OnlineAnswer>()
        var keptFor = ""
        var lastRetry = 0
        return combine(input, online.distinctUntilChanged(), signedIn.distinctUntilChanged(), retries) { i, on, account, retry ->
            Ask(i.query.trim(), i.filter, i.submitted, on, account, retry)
        }
            .distinctUntilChanged()
            .flatMapLatest { ask ->
                flow {
                    val kind = ask.filter.online
                    when {
                        ask.query.length < MIN_CHARS || !ask.submitted || kind == null -> emit(OnlineResults.Hidden)
                        kind == OnlineSearchFilter.LIBRARY && !ask.signedIn -> emit(OnlineResults.Hidden)
                        !ask.online -> emit(OnlineResults.Offline)
                        else -> {
                            val known = synchronized(kept) {
                                if (keptFor != ask.query) {
                                    kept.clear()
                                    keptFor = ask.query
                                }
                                if (ask.retry != lastRetry) kept.remove(ask.filter)
                                lastRetry = ask.retry
                                kept[ask.filter]
                            }
                            val first = known ?: run {
                                emit(OnlineResults.Loading)
                                val asked = if (kind == OnlineSearchFilter.ALL) {
                                    all(ask.query, search) { emit(OnlineResults.Found(ask.query, ask.filter, it)) }
                                } else {
                                    firstPage(ask.query, kind, search)
                                }
                                if (asked == null) {
                                    emit(OnlineResults.Failed(ask.query))
                                    return@flow
                                }
                                asked
                            }
                            synchronized(kept) { if (keptFor == ask.query) kept[ask.filter] = first }
                            emit(OnlineResults.Found(ask.query, ask.filter, first))
                            if (kind == OnlineSearchFilter.ALL) return@flow
                            // The next page each time the list asks for it (its end came into view, or Try again on its last row).
                            // Asks that came while a page was on its way are answered by that page (the list asks again if still near its end).
                            var answer = first
                            var handled = more.value
                            more.collect { tick ->
                                if (tick <= handled) return@collect
                                val now = answer
                                val token = now.continuation ?: return@collect
                                emit(OnlineResults.Found(ask.query, ask.filter, now.copy(loadingMore = true, moreFailed = false)))
                                val next = safely { search.more(token, kind) }
                                val grown = next.fold({ now.plus(it) }, { now.copy(loadingMore = false, moreFailed = true) })
                                answer = grown
                                handled = more.value
                                synchronized(kept) { if (keptFor == ask.query) kept[ask.filter] = grown }
                                emit(OnlineResults.Found(ask.query, ask.filter, grown))
                            }
                        }
                    }
                }
            }
    }

    /**
     * "All": its page and the Videos page asked for together; [shown] gets the page as soon as it lands (the top result first), and
     * the answer with the videos follows. Null when the page failed (the videos failing leaves All without them).
     */
    private suspend fun all(query: String, search: OnlineSongSearch, shown: suspend (OnlineAnswer) -> Unit): OnlineAnswer? = coroutineScope {
        val videos = async { safely { search.page(query, OnlineSearchFilter.VIDEOS) } }
        val page = safely { search.page(query, OnlineSearchFilter.ALL) }.getOrNull()
        if (page == null) {
            videos.cancel()
            return@coroutineScope null
        }
        val first = OnlineAnswer.ofAll(page, videos = null).let { it.copy(songs = it.songs.take(MAX_SONGS)) }
        OnlineAnswer.songOf(first.top)?.let(search::warm)
        shown(first)
        val found = videos.await().getOrNull()?.rows.orEmpty().mapNotNull(OnlineAnswer::songOf)
        first.copy(videos = found, videosPending = false)
    }

    private suspend fun firstPage(query: String, kind: OnlineSearchFilter, search: OnlineSongSearch): OnlineAnswer? =
        safely { search.page(query, kind) }.getOrNull()?.let(OnlineAnswer::ofRows)

    /** Suggestions while the words are typed: [SETTLE_MS] after the last key, the last ones kept meanwhile; none offline. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun suggestions(input: Flow<SearchInput>, online: Flow<Boolean>, search: OnlineSongSearch): Flow<Suggested> =
        combine(input.map { it.query.trim() to it.submitted }.distinctUntilChanged(), online.distinctUntilChanged()) { (q, submitted), on ->
            Triple(q, submitted, on)
        }.flatMapLatest { (q, submitted, on) ->
            flow {
                if (q.length < MIN_CHARS || submitted || !on) {
                    emit(Suggested.Hidden)
                    return@flow
                }
                delay(SETTLE_MS)
                val (texts, entities) = coroutineScope {
                    val texts = async { safely { search.suggestions(q) }.getOrNull().orEmpty() }
                    val entities = safely { search.typeahead(q) }.getOrNull().orEmpty()
                    texts.await() to entities
                }
                emit(Suggested.Found(q, texts.filterNot { it.equals(q, ignoreCase = true) }.distinctBy { it.lowercase() }.take(MAX_TEXTS), entities.take(MAX_ENTITIES)))
            }
        }

    /** [block]'s result; a thrown failure (other than being cancelled) as a failed result. */
    private suspend fun <T> safely(block: suspend () -> Result<T>): Result<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
