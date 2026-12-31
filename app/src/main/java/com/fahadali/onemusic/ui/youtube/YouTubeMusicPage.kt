package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.cardArtworkAt
import com.fahadali.onemusic.engine.youtube.home.HomeState
import com.fahadali.onemusic.engine.youtube.model.withoutVideos
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.NavChip
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfCard

/** The words of the YouTube Music tab, besides the shelves' own. */
interface YouTubeMusicText : ShelfText {
    /** The expired row's line ("Signed out by YouTube. Sign in again."). */
    val expired: String

    /** The pinned pages' heading. */
    val pinned: String get() = "Pinned"

    /** The Ready offline shelf's heading. */
    val readyOffline: String get() = "Ready offline"

    /** A downloaded album's or playlist's line on its card. */
    fun collectionKind(kind: String): String = if (kind == DownloadCollection.KIND_ALBUM) "Album" else "Playlist"
}

/**
 * What plays offline, as the tab needs it while the phone is offline: [ready] the YouTube Music songs (downloaded, or whole in the
 * song cache) and the albums and playlists downloaded whole (by browse id), [collections] those albums and playlists, [recent] the
 * songs played lately that play offline. [manual]: offline because Offline mode is on.
 */
data class OfflineView(
    val manual: Boolean = false,
    val ready: Set<String> = emptySet(),
    val collections: List<DownloadCollection> = emptyList(),
    val recent: List<Song> = emptyList(),
) {
    val hasReady: Boolean get() = collections.isNotEmpty() || recent.isNotEmpty()
}

/** Everything the YouTube Music tab is drawn from. */
data class YouTubeMusicInput(
    val home: HomeState,
    val account: AccountState,
    val offline: Boolean,
    val showVideos: Boolean,
    /** While [offline]: what plays offline. */
    val off: OfflineView = OfflineView(),
    /** The pages pinned to the top. */
    val pins: List<Pin> = emptyList(),
    /** Your listening in a line; null: nothing to tell yet. */
    val listening: PageItem.Listening? = null,
)

/** What fills the tab instead of its list, when there is nothing to list. */
enum class PageMessage {
    /** Offline with nothing kept and nothing ready: "You're offline", and a way to the downloads. */
    OFFLINE,

    /** The same in Offline mode: "Offline mode is on", and Turn off Offline mode. */
    OFFLINE_MODE,

    /** The first load failed with nothing kept: "Couldn't load YouTube Music" and Try again. */
    ERROR,

    /** Loaded, and YouTube sent nothing: "Nothing here yet". */
    EMPTY,
}

/**
 * The YouTube Music tab as drawn. [items]: the list's rows (when [message] is null). [refreshing]: the pull-to-refresh spinner shows
 * (a kept copy is on screen while the feed loads). [refreshFailed]: a refresh with a kept copy on screen failed (a snackbar says so).
 * [canLoadMore]: the list's end asks for the next page.
 */
data class YouTubeMusicUi(
    val items: List<PageItem>,
    val message: PageMessage? = null,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val canLoadMore: Boolean = false,
)

/**
 * The YouTube Music tab's states (the C2 states table), as a pure function of [YouTubeMusicInput]:
 *
 * | State                  | What shows                                                                                       |
 * |------------------------|--------------------------------------------------------------------------------------------------|
 * | Loading, nothing kept  | the chips, a spinner                                                                             |
 * | Loading, kept copy     | the kept shelves, taking taps, and the refresh spinner                                           |
 * | Offline, kept copy     | Ready offline first; the kept shelves, cards that need the network dimmed with a badge; the     |
 * |                        | chips replaced by "Offline · Your downloads"                                                     |
 * | Offline, nothing kept  | Ready offline (downloads, songs played lately that play offline) under "Offline · Your          |
 * |                        | downloads"; with nothing ready either, [PageMessage.OFFLINE] ([PageMessage.OFFLINE_MODE])         |
 * | Signed out             | the sign-in card, then the feed YouTube gives without an account                                 |
 * | Error, nothing kept    | [PageMessage.ERROR]                                                                              |
 * | Error, kept copy       | the shelves, and [YouTubeMusicUi.refreshFailed]                                                  |
 * | Empty                  | [PageMessage.EMPTY]                                                                              |
 * | Expired                | the expired row (Sign in again), then the feed                                                   |
 */
object YouTubeMusicPage {

    fun build(input: YouTubeMusicInput, text: YouTubeMusicText, art: ArtSizes): YouTubeMusicUi {
        val home = input.home
        val shelves = if (input.showVideos) home.shelves else home.shelves.withoutVideos()
        val hasShelves = shelves.any { it.items.isNotEmpty() }
        // Never asked yet (the account still being read, or the tab just made): as good as loading.
        val neverLoaded = home.savedAt == null && home.failure == null && !hasShelves
        val loading = home.loading || neverLoaded

        val pinned = pinnedShelf(input, text, art)
        val ready = if (input.offline) readyShelf(input.off, text, art) else emptyList()
        if (!hasShelves && input.offline) {
            if (ready.isEmpty() && pinned.isEmpty()) return YouTubeMusicUi(emptyList(), if (input.off.manual) PageMessage.OFFLINE_MODE else PageMessage.OFFLINE)
            return YouTubeMusicUi(head(input, text) + PageItem.OfflineRow + pinned + ready)
        }
        if (!hasShelves) {
            val message = when {
                input.offline -> PageMessage.OFFLINE
                loading -> null
                home.failure != null -> PageMessage.ERROR
                else -> PageMessage.EMPTY
            }
            if (message != null) return YouTubeMusicUi(emptyList(), message)
            return YouTubeMusicUi(head(input, text) + PageItem.Chips(NavChip.entries) + pinned + PageItem.Loading)
        }

        val items = ArrayList<PageItem>()
        items += head(input, text)
        items += if (input.offline) PageItem.OfflineRow else PageItem.Chips(NavChip.entries)
        if (!input.offline && home.moods.isNotEmpty()) items += PageItem.Moods(home.moods, home.mood?.title)
        if (!input.offline && home.mood != null) {
            val chosen = home.moodShelves?.let { if (input.showVideos) it else it.withoutVideos() }
            when {
                // A mood with nothing in it says so too, with its chips still there to choose another.
                home.moodFailed || chosen?.isEmpty() == true -> items += PageItem.MoreFailed
                chosen != null -> items += OnlineShelves.rows(chosen, text, art, offline = false, ready = { false })
                else -> items += PageItem.Loading
            }
            return YouTubeMusicUi(items, refreshing = home.loading && chosen != null)
        }
        input.listening?.let(items::add)
        items += pinned
        items += ready
        // A kept copy shown while the feed loads takes taps like any other: a page that is gone meanwhile says so itself.
        val off = input.off
        items += OnlineShelves.rows(
            shelves, text, art, offline = input.offline,
            ready = { target -> readyTarget(target, off) },
        )
        when {
            input.offline -> Unit
            home.loadingMore -> items += PageItem.More
            home.moreFailed -> items += PageItem.MoreFailed
        }
        return YouTubeMusicUi(
            items = items,
            refreshing = home.loading && !input.offline,
            refreshFailed = home.failure != null && !home.loading && !input.offline,
            // A failed page is asked for again only by its Try again, never by the list's end coming on screen.
            canLoadMore = home.canLoadMore && !home.loadingMore && !home.moreFailed && !home.loading && !input.offline,
        )
    }

    /**
     * Offline: whether [target] works with no connection: a song that is downloaded or whole in the song cache, an album or playlist
     * downloaded whole, anything of the phone's own.
     */
    fun readyTarget(target: CardTarget, off: OfflineView): Boolean = when (target) {
        is CardTarget.Play -> target.song.videoId in off.ready
        is CardTarget.Page -> target.target.browseId in off.ready
        is CardTarget.Local, is CardTarget.Kept -> true
        is CardTarget.Mood, CardTarget.None -> false
    }

    /** The Pinned shelf. Offline a page of YouTube Music's is dimmed unless it was downloaded whole, as its card is anywhere here. */
    private fun pinnedShelf(input: YouTubeMusicInput, text: YouTubeMusicText, art: ArtSizes): List<PageItem> {
        if (input.pins.isEmpty()) return emptyList()
        val cards = input.pins.map { pin ->
            val cover = pin.art.cardArtworkAt(art.card)
            val target = if (pin.online) CardTarget.Page(OnlineTarget.of(pin.key, pin.title, cover)) else CardTarget.Kept(pin.key, LibraryGroups.kindOf(pin.key) == GroupKind.FOLDER)
            ShelfCard(
                key = PINNED_KEY + ":" + pin.key,
                kind = if (pin.round) CardKind.CIRCLE else CardKind.SQUARE,
                title = pin.title,
                subtitle = pin.line,
                art = cover,
                target = target,
                unavailable = input.offline && !readyTarget(target, input.off),
                moreDescription = text.moreFor(pin.title),
            )
        }
        return listOf(
            PageItem.Header(PINNED_KEY, text.pinned, showAll = false, showAllDescription = text.showAll(text.pinned)),
            PageItem.Shelf(PINNED_KEY, CardKind.SQUARE, cards),
        )
    }

    private const val PINNED_KEY = "pinned"

    /** The Ready offline shelf: the albums and playlists downloaded whole, then the songs played lately that play offline. */
    fun readyShelf(off: OfflineView, text: YouTubeMusicText, art: ArtSizes): List<PageItem> {
        val cards = ArrayList<ShelfCard>()
        for (collection in off.collections) {
            if (collection.kind != DownloadCollection.KIND_ALBUM && collection.kind != DownloadCollection.KIND_PLAYLIST) continue
            val cover = collection.thumbnailUrl.cardArtworkAt(art.card)
            cards += ShelfCard(
                key = "ready:" + collection.id,
                kind = CardKind.SQUARE,
                title = collection.title,
                subtitle = collection.subtitle?.takeIf { it.isNotBlank() } ?: text.collectionKind(collection.kind),
                art = cover,
                target = CardTarget.Page(OnlineTarget.of(collection.id, collection.title, cover)),
                moreDescription = text.moreFor(collection.title),
            )
        }
        for (song in off.recent) {
            val cover = song.thumbnailUrl.cardArtworkAt(art.card)
            cards += ShelfCard(
                key = "ready:" + song.videoId,
                kind = CardKind.SQUARE,
                title = song.title,
                subtitle = song.artist,
                art = cover,
                target = CardTarget.Play(song),
                moreDescription = text.moreFor(song.title),
            )
        }
        if (cards.isEmpty()) return emptyList()
        val key = READY_KEY
        return listOf(
            PageItem.Header(key, text.readyOffline, showAll = false, showAllDescription = text.showAll(text.readyOffline)),
            PageItem.Shelf(key, CardKind.SQUARE, cards.take(READY_MAX)),
        )
    }

    private const val READY_KEY = "offline:ready"

    /** At most this many cards on the Ready offline shelf. */
    const val READY_MAX = 24

    /** The first row: the sign-in card, or the account that was signed out by YouTube. Nothing signed in, or while that is being read. */
    private fun head(input: YouTubeMusicInput, text: YouTubeMusicText): List<PageItem> = when (val account = input.account) {
        // The tab opens on music: the account itself is in More options.
        is AccountState.SignedIn -> emptyList()
        is AccountState.Expired -> listOf(PageItem.Expired(account.account.name, account.account.avatar, text.expired))
        AccountState.SignedOut -> listOf(PageItem.SignIn)
        AccountState.Restoring -> emptyList()
    }
}
