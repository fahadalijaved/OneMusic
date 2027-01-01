package com.fahadali.onemusic.engine.youtube.library

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.cache.AccountKeys
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.LibraryPage
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import com.fahadali.onemusic.engine.youtube.pages.retryingOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The network side of the library pull, as plain functions, so [OnlineLibrary] tests with fakes. */
data class LibraryFetchers(
    /** The library: Liked Music's first page (and its continuation), the library songs and the saved collections; quick: of those only the beginning. */
    val library: suspend (quick: Boolean) -> Result<LibraryPage>,
    /** The page a continuation token points at; null when it could not be fetched. */
    val more: suspend (String) -> OnlineMusic.SongPage?,
) {
    companion object {
        fun online(): LibraryFetchers = LibraryFetchers(
            library = { OnlineMusic.library(it) },
            more = { OnlineMusic.moreSongs(it).getOrNull() },
        )
    }
}

/** The signed-in account's YouTube Music library, as Favorites and Playlists show it. */
data class OnlineLibraryState(
    /** The account it belongs to ([AccountKeys]); [AccountKeys.ANON] signed out, when everything else is empty. */
    val account: String = AccountKeys.ANON,
    val liked: List<Song> = emptyList(),
    /** [liked] is the whole list (the background sync finished), not only its first page. */
    val likedComplete: Boolean = false,
    val librarySongs: List<Song> = emptyList(),
    /** The playlists a song can be added to (the account's own and saved ones, without the automatic ones). */
    val playlists: List<UserPlaylist> = emptyList(),
    /** Every saved collection, a shelf each: playlists, albums, artists, subscriptions, podcasts. */
    val shelves: List<HomeShelf> = emptyList(),
    /** What is shown is the kept copy (not yet replaced, or no network). */
    val fromCache: Boolean = false,
    val savedAt: Long? = null,
    val loading: Boolean = false,
    /** The rest of the liked list is being read in the background. */
    val syncing: Boolean = false,
    val failure: Throwable? = null,
)

/** Waits between tries of a liked page that did not come, before the pull gives up on the rest of the list. */
val LIKED_RETRIES_MS = longArrayOf(2_000L, 5_000L, 15_000L)

/**
 * Pulls the signed-in account's library: [LibraryFetchers.library] first (Liked Music's first page is published at once), then
 * the rest of the liked list in the background, page by page (seeding [com.fahadali.onemusic.engine.youtube.LikeState] as it
 * goes), cancelled the moment the account changes. Each account's copy is kept in [cache] and shown first; with no network
 * ([online] false) the kept copy is all there is. Signing out of a login forgets what was kept for it.
 *
 * Read-only: nothing here writes into OneMusic's own favourites or playlists (likes go through LikeSync, playlist edits through
 * [OnlineMusic]).
 */
class OnlineLibrary(
    private val fetch: LibraryFetchers,
    private val cache: OnlineCache,
    private val accounts: StateFlow<AccountState>,
    private val scope: CoroutineScope,
    private val online: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(OnlineLibraryState())
    val state: StateFlow<OnlineLibraryState> = mutable.asStateFlow()

    /** Guards [loadJob] and [syncJob]: a pull is asked for from the main thread (pull to refresh) and from the scope (an account change). */
    private val jobs = Any()
    @Volatile private var loadJob: Job? = null
    @Volatile private var syncJob: Job? = null
    @Volatile private var followJob: Job? = null

    /** The keys seen this run for each login, so signing out of one forgets every identity of it. */
    private val keysByLogin = HashMap<String, MutableSet<String>>()

    /**
     * Follows the account: a new account (or identity) cancels the running pull and starts its own; signing out of a login
     * forgets its kept copies. Call once, after the account has been restored; it runs in the scope, off the main thread.
     */
    fun follow() {
        if (followJob?.isActive == true) return
        followJob = scope.launch {
            var previous: AccountState? = null
            accounts.collect { current ->
                val before = previous
                previous = current
                if (current is AccountState.Restoring) return@collect
                AccountKeys.loginOf(current)?.let { login -> keysByLogin.getOrPut(login) { HashSet() } += AccountKeys.of(current) }
                val gone = before?.let(AccountKeys::loginOf)?.takeIf { it !in AccountKeys.loginsKept(current) }
                // The old account's pull is stopped first, so nothing of it is kept again after it is forgotten.
                if (before == null || before is AccountState.Restoring || AccountKeys.of(before) != AccountKeys.of(current)) refresh()
                gone?.let { login -> keysByLogin.remove(login)?.forEach { cache.forget(it) } }
            }
        }
    }

    /** Pulls the library again (the kept copy first when the account has nothing shown yet). Safe from the main thread. */
    fun refresh() {
        synchronized(jobs) { pull() }
    }

    private fun pull() {
        val account = AccountKeys.of(accounts.value)
        loadJob?.cancel()
        syncJob?.cancel()
        if (account == AccountKeys.ANON) {
            mutable.value = OnlineLibraryState()
            return
        }
        val switched = mutable.value.account != account
        mutable.update {
            if (switched) OnlineLibraryState(account = account, loading = true) else it.copy(loading = true, syncing = false, failure = null)
        }
        loadJob = scope.launch {
            if (switched || mutable.value.liked.isEmpty()) showKept(account)
            if (!online()) {
                mutable.update { if (it.account == account) it.copy(loading = false, fromCache = true) else it }
                return@launch
            }
            // With nothing on screen the beginning comes first: a long library takes its time.
            val nothingShown = mutable.value.run { liked.isEmpty() && librarySongs.isEmpty() && shelves.isEmpty() }
            library(quick = nothingShown)
                .onSuccess { library ->
                    publishFirstPage(account, library)
                    if (library.cut && nothingShown) library(quick = false).onSuccess { publishWhole(account, it) }
                }
                .onFailure { failure -> mutable.update { if (it.account == account) it.copy(loading = false, failure = failure) else it } }
        }
    }

    private suspend fun library(quick: Boolean): Result<LibraryPage> = try {
        fetch.library(quick)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** The library songs and the saved collections to their end, after their beginning; the liked list goes its own way ([syncLiked]). */
    private suspend fun publishWhole(account: String, library: LibraryPage) {
        mutable.update { if (it.account == account) it.copy(librarySongs = library.librarySongs, playlists = playlistsOf(library), shelves = library.shelves) else it }
        keep(account)
    }

    private fun playlistsOf(library: LibraryPage): List<UserPlaylist> =
        library.shelves.firstOrNull { it.title == OnlineMusic.PLAYLISTS_SHELF }?.let { InnertubeParser.parseUserPlaylists(it.items) }.orEmpty()

    private suspend fun showKept(account: String) {
        val kept = runCatching { cache.library(account) }.getOrNull() ?: return
        mutable.update { current ->
            if (current.account != account || current.liked.isNotEmpty() || current.shelves.isNotEmpty()) return@update current
            current.copy(
                liked = kept.liked.map { it.toModel() },
                likedComplete = kept.likedComplete,
                librarySongs = kept.librarySongs.map { it.toModel() },
                playlists = kept.playlists.map { it.toModel() },
                shelves = kept.shelves.map { it.toModel() },
                fromCache = true,
                savedAt = kept.savedAt,
            )
        }
    }

    /**
     * The pull's first page. Shown at once when nothing is shown yet. When a liked list is already shown for the same account (the
     * kept copy, or the last pull), it stays until the new one is whole: the first page is merged in at its top (new likes show),
     * the rest is read off to the side and published once complete. So a refresh never shrinks Favourites to a first page, and the
     * kept copy is never overwritten with a part of the list.
     */
    private suspend fun publishFirstPage(account: String, library: LibraryPage) {
        if (AccountKeys.of(accounts.value) != account) return
        val token = library.likedContinuation
        val shown = mutable.value.takeIf { it.account == account }?.liked.orEmpty()
        val keepShown = token != null && shown.isNotEmpty()
        val liked = if (keepShown) merged(library.likedSongs, shown) else library.likedSongs
        val before = mutable.value.takeIf { it.account == account }
        mutable.value = OnlineLibraryState(
            account = account,
            liked = liked,
            likedComplete = if (keepShown) before?.likedComplete == true else token == null,
            librarySongs = library.librarySongs,
            playlists = playlistsOf(library),
            shelves = library.shelves,
            savedAt = clock(),
            syncing = token != null,
        )
        keep(account)
        if (token != null) syncLiked(account, token, library.likedSongs, publishEachPage = !keepShown)
    }

    /** [first] (the newest likes) on top of what [shown] had, each song once. */
    private fun merged(first: List<Song>, shown: List<Song>): List<Song> {
        val seen = first.mapTo(HashSet()) { it.videoId }
        return first + shown.filter { seen.add(it.videoId) }
    }

    /**
     * The rest of the liked list after [first], page by page, while [account] is still the one signed in. A page that does not come
     * is asked for again ([LIKED_RETRIES_MS]). [publishEachPage]: the list grows on screen as pages come (nothing was shown before);
     * otherwise the whole list replaces the shown one only once it is complete, and an unfinished pull leaves the shown one as it is.
     */
    private fun syncLiked(account: String, token: String, first: List<Song>, publishEachPage: Boolean) = synchronized(jobs) {
        syncJob = scope.launch {
            var ended = false
            val collected = ArrayList(first)
            val known = first.mapTo(HashSet()) { it.videoId }
            OnlineMusic.syncLikedMusic(token) { next ->
                val page = retryingOrNull(LIKED_RETRIES_MS) {
                    if (AccountKeys.of(accounts.value) != account) null else fetch.more(next)
                } ?: return@syncLikedMusic null
                if (AccountKeys.of(accounts.value) != account) return@syncLikedMusic null
                val fresh = page.songs.filter { known.add(it.videoId) }
                collected += fresh
                if (publishEachPage) {
                    mutable.update { current ->
                        if (current.account != account) return@update current
                        val shownIds = current.liked.mapTo(HashSet()) { it.videoId }
                        current.copy(liked = current.liked + fresh.filter { shownIds.add(it.videoId) })
                    }
                }
                if (page.continuation == null) ended = true
                page
            }
            if (AccountKeys.of(accounts.value) != account) return@launch
            mutable.update { current ->
                when {
                    current.account != account -> current
                    ended && !publishEachPage -> current.copy(liked = collected, likedComplete = true, syncing = false)
                    else -> current.copy(syncing = false, likedComplete = current.likedComplete || ended)
                }
            }
            // The kept copy: the whole list, or (unfinished) a list at least as long as the one kept before.
            if (ended || publishEachPage) keep(account)
        }
    }

    private suspend fun keep(account: String) {
        val now = mutable.value.takeIf { it.account == account } ?: return
        cache.putLibrary(account, now.liked, now.likedComplete, now.librarySongs, now.playlists, now.shelves)
    }
}
