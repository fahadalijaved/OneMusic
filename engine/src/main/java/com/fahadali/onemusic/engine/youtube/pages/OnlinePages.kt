package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.contextEntryKey
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** What an online page is opened with: its kind and id, and the tapped card's title and art, shown at once. */
data class OnlineTarget(
    val kind: BrowseType,
    val browseId: String,
    val params: String? = null,
    val title: String? = null,
    val art: String? = null,
) {
    companion object {
        /** A target whose kind is read off [browseId] ([browseTypeOf]). */
        fun of(browseId: String, title: String? = null, art: String? = null, params: String? = null) =
            OnlineTarget(browseTypeOf(browseId), browseId, params, title, art)
    }
}

/** An online page as it loads. */
sealed interface PageState {
    /** Fetching, with what the tapped card already said (its title and art) to show meanwhile. */
    data class Loading(val target: OnlineTarget) : PageState

    /**
     * The page. [filling]: more of its songs are still being fetched. [fromCache]: the kept copy, while the network's is fetched
     * or because there is no network. [owned]: a playlist the account made (null when not a playlist, or unknown).
     */
    data class Ready(
        val page: DetailPage,
        val filling: Boolean,
        val fromCache: Boolean = false,
        val owned: Boolean? = null,
    ) : PageState

    /** The page could not be fetched and nothing was kept of it. */
    data class Failed(val target: OnlineTarget, val error: Throwable) : PageState

    /** No network and nothing kept of the page. */
    data class Offline(val target: OnlineTarget) : PageState
}

/** The network side of the online pages, as plain functions, so [OnlinePages] tests with fakes. */
data class PageFetchers(
    val songs: suspend (String) -> Result<OnlineMusic.SongPage>,
    val artist: suspend (String) -> Result<ArtistPage>,
    val more: suspend (String) -> Result<OnlineMusic.SongPage>,
    val all: suspend (String) -> Result<List<Song>>,
    /** The page an address of YouTube Music leads to ("playlist?list=…", "@someone"); null if to none. */
    val pageAt: suspend (String) -> Result<String?> = { Result.success(null) },
) {
    companion object {
        fun online(): PageFetchers = PageFetchers(
            songs = { OnlineMusic.browseSongs(it) },
            artist = { OnlineMusic.artistPage(it) },
            more = { OnlineMusic.moreSongs(it) },
            all = { OnlineMusic.allSongs(it) },
            pageAt = { OnlineMusic.pageAt(it) },
        )
    }
}

/**
 * Album, playlist and artist pages for the online detail screen.
 *
 * [open] shows the tapped card's title and art at once, then the kept copy if there is one, then the first page from the network
 * (an artist through [PageFetchers.artist], anything else through [PageFetchers.songs]), then the rest of a long list as it fills
 * in ([fillIn]). Rows without art take the page's cover. Two opens of one page at the same time share one request rather than
 * asking twice (a double tap). Every page opened is kept ([OnlineCache.putPage]: its header and first songs) for an instant reopen
 * and an offline view.
 */
class OnlinePages(
    private val fetch: PageFetchers,
    private val cache: OnlineCache?,
    private val accountKey: () -> String,
    private val online: () -> Boolean = { true },
) {
    private class FirstPage(val page: DetailPage, val owned: Boolean?)

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<FirstPage>>>()

    fun open(target: OnlineTarget): Flow<PageState> = flow {
        emit(PageState.Loading(target))
        val account = accountKey()
        val kept = runCatching { cache?.page(target.browseId, account) }.getOrNull()?.toModel()?.let { seeded(it, target) }
        if (!online()) {
            emit(if (kept != null) PageState.Ready(kept, filling = false, fromCache = true) else PageState.Offline(target))
            return@flow
        }
        if (kept != null) emit(PageState.Ready(kept, filling = true, fromCache = true))
        val first = firstPage(target)
        val loaded = first.getOrElse { error ->
            emit(if (kept != null) PageState.Ready(kept, filling = false, fromCache = true) else PageState.Failed(target, error))
            return@flow
        }
        var page = loaded.page
        val more = page.continuation
        emit(PageState.Ready(page, filling = more != null, owned = loaded.owned))
        runCatching { cache?.putPage(page, account) }
        if (more == null) return@flow
        val songs = (page.songs as? UiState.Success)?.data.orEmpty()
        val start = FilledPage(songs, page.suggestedSongs, more)
        fillIn(start, target.art ?: page.thumbnailUrl, { token -> fetch.more(token).getOrNull() }).collect { filled ->
            page = page.copy(songs = UiState.Success(filled.songs), suggestedSongs = filled.suggested, continuation = filled.continuation)
            emit(PageState.Ready(page, filling = true, owned = loaded.owned))
        }
        emit(PageState.Ready(page, filling = false, owned = loaded.owned))
    }

    /**
     * Every song behind an album or playlist card (a long-press "Add to queue" on a card whose page was never opened): the whole
     * list, following every continuation; rows without art take [artworkFallback].
     */
    suspend fun allSongs(browseId: String, artworkFallback: String? = null): Result<List<Song>> =
        fetch.all(browseId).map { it.withArtwork(artworkFallback) }

    /**
     * All songs of [browseId], however long the list is, or a failure if a part of it never comes ([retries], as the fill-in): for a copy
     * of it, which must not lack songs without a word. [allSongs] makes do with what came.
     */
    suspend fun whole(browseId: String, artworkFallback: String? = null, retries: LongArray = FILL_IN_RETRIES_MS): Result<List<Song>> {
        if (!online()) return Result.failure(IOException("offline"))
        val first = retryingOrNull(retries) { fetch.songs(browseId).getOrNull() } ?: return Result.failure(IOException("no first page"))
        val known = HashSet<String>()
        val songs = first.songs.filterTo(ArrayList()) { known.add(it.contextEntryKey()) }
        var next = first.continuation
        var empty = 0
        while (next != null) {
            val token = next
            val page = retryingOrNull(retries) { fetch.more(token).getOrNull() } ?: return Result.failure(IOException("a page after ${songs.size} songs is missing"))
            // Nothing new: the feed has looped back, unless the page's songs are all gone from YouTube.
            if (songs.addAll(page.songs.filter { known.add(it.contextEntryKey()) })) empty = 0
            else if (page.songs.isNotEmpty() || ++empty == EMPTY_PAGES) break
            next = page.continuation
        }
        return Result.success(songs.withArtwork(artworkFallback))
    }

    /** The first page, fetched once for every open of [target] running at the same time. */
    private suspend fun firstPage(target: OnlineTarget): Result<FirstPage> {
        val mine = CompletableDeferred<Result<FirstPage>>()
        val running = inFlight.putIfAbsent(target.browseId, mine)
        if (running != null) {
            return try {
                running.await()
            } catch (e: CancellationException) {
                // The open that was fetching it went away (its screen closed): this one fetches for itself.
                currentCoroutineContext().ensureActive()
                firstPage(target)
            }
        }
        val result = try {
            load(target)
        } catch (e: CancellationException) {
            inFlight.remove(target.browseId, mine)
            mine.cancel(e)
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        inFlight.remove(target.browseId, mine)
        mine.complete(result)
        return result
    }

    private suspend fun load(target: OnlineTarget): Result<FirstPage> = when (browseTypeOf(target.browseId, target.kind)) {
        BrowseType.ARTIST -> fetch.artist(target.browseId).map { artist ->
            val art = target.art ?: artist.thumbnailUrl
            FirstPage(
                DetailPage(
                    browseId = target.browseId,
                    title = artist.name ?: target.title.orEmpty(),
                    subtitle = "",
                    // An artist opened from a track has only the track's cover: the page's own picture replaces it.
                    thumbnailUrl = artist.thumbnailUrl ?: target.art,
                    songs = UiState.Success(artist.songs.withArtwork(art)),
                    type = BrowseType.ARTIST,
                    sections = artist.sections,
                    description = artist.description,
                    subscriberCountText = artist.subscriberCountText,
                    monthlyListenerCount = artist.monthlyListenerCount,
                    subscription = artist.subscription,
                    moreSongsBrowseId = artist.moreSongsBrowseId,
                    radio = artist.radio,
                    shuffle = artist.shuffle,
                ),
                owned = null,
            )
        }
        else -> {
            val asked = albumOf(target.browseId)
            val listed = fetch.songs(asked)
            val show = listed.getOrNull()?.let { showOf(asked, it) }
            val id = if (show != null) show.first else asked
            (show?.let { Result.success(it.second) } ?: listed).map { songs ->
                val type = if (show != null) BrowseType.OTHER else browseTypeOf(id, target.kind)
                val header = songs.header
                val art = target.art ?: header?.thumbnailUrl
                FirstPage(
                    DetailPage(
                        browseId = id,
                        // The card's own title is what was tapped and stays; the header's is for an open by id alone (a link).
                        title = target.title?.takeIf { it.isNotBlank() } ?: header?.title.orEmpty(),
                        // An album's header line also says the year, which a card often leaves out.
                        subtitle = header?.subtitle.orEmpty(),
                        thumbnailUrl = art,
                        songs = UiState.Success(songs.songs.withArtwork(art)),
                        type = type,
                        continuation = songs.continuation,
                        suggestedSongs = songs.suggested.withArtwork(art),
                        library = songs.library,
                        description = songs.description,
                        sections = songs.sections,
                        artistId = songs.artistId,
                        footer = songs.footer,
                    ),
                    owned = songs.owned,
                )
            }
        }
    }

    /**
     * An album shared as its playlist is opened as the album: YouTube has nothing in some of those playlists, and it is the page the app's
     * own cards open.
     */
    private suspend fun albumOf(browseId: String): String =
        if (browseId.startsWith("VLOLAK")) pageOf(browseId)?.takeIf { it.startsWith("MPREb") } ?: browseId else browseId

    /**
     * The podcast whose playlist [browseId] is, with its page: that is how one is shared, and YouTube sends such a playlist without a name or
     * a picture. Null for any other playlist, and when the podcast's own page can't be had: its episodes are there all the same.
     */
    private suspend fun showOf(browseId: String, listed: OnlineMusic.SongPage): Pair<String, OnlineMusic.SongPage>? {
        if (!browseId.startsWith("VL") || listed.songs.isEmpty() || !listed.header?.title.isNullOrBlank()) return null
        val show = pageOf(browseId)?.takeIf { it.startsWith("MPSP") } ?: return null
        return fetch.songs(show).getOrNull()?.takeIf { it.songs.isNotEmpty() }?.let { show to it }
    }

    /** Where the address of the playlist [browseId] leads. */
    private suspend fun pageOf(browseId: String): String? = fetch.pageAt("playlist?list=" + browseId.removePrefix("VL")).getOrNull()

    /** The page of the channel called [name] ("@someone"); null when there is none, or it can't be asked now. */
    suspend fun channel(name: String): OnlineTarget? {
        if (!online()) return null
        return fetch.pageAt("@" + URLEncoder.encode(name.removePrefix("@"), "UTF-8")).getOrNull()?.takeIf { it.startsWith("UC") }?.let { OnlineTarget.of(it) }
    }

    /** A kept page under the tapped card's title and art, as the network's page would be. */
    private fun seeded(page: DetailPage, target: OnlineTarget) = page.copy(
        title = target.title?.takeIf { it.isNotBlank() } ?: page.title,
        thumbnailUrl = if (page.type == BrowseType.ARTIST) page.thumbnailUrl ?: target.art else target.art ?: page.thumbnailUrl,
    )
}
