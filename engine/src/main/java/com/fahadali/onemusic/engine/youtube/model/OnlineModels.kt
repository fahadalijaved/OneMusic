package com.fahadali.onemusic.engine.youtube.model

import com.fahadali.onemusic.engine.model.Song

enum class BrowseType { ALBUM, ARTIST, PLAYLIST, OTHER }

/** A non-track search result: album, artist or playlist. */
data class BrowseItem(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val type: BrowseType,
)

/** Search rows are heterogeneous once filters other than "Songs" are used. */
sealed interface SearchResult {
    /** The promoted card returned only at the head of an unfiltered search. */
    data class TopTrack(val song: Song) : SearchResult
    data class Track(val song: Song) : SearchResult
    data class Browse(val item: BrowseItem) : SearchResult
}

enum class OnlineSearchFilter(
    val label: String,
    val params: String?,
    val requiresAuth: Boolean = false,
) {
    /** YouTube Music's mixed search page: songs, artists, albums and playlists. */
    ALL("All", null),
    SONGS("Songs", "EgWKAQIIAWoKEAkQChAFEAMQBA=="),
    VIDEOS("Videos", "EgWKAQIQAWoKEAkQChAFEAMQBA=="),
    ALBUMS("Albums", "EgWKAQIYAWoKEAkQChAFEAMQBA=="),
    ARTISTS("Artists", "EgWKAQIgAWoKEAkQChAFEAMQBA=="),
    PLAYLISTS("Playlists", "EgWKAQIoAWoKEAkQChAFEAMQBA=="),
    LIBRARY("Library", "agIYBA==", requiresAuth = true);
}

/** A card in a home-feed carousel: either a track (videoId) or an album/playlist (browseId). */
data class ShelfItem(
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val videoId: String?,
    val browseId: String?,
    /**
     * A music-video upload rather than a catalogue track: widescreen art, and a
     * picture the player can show. Drawn as a 16:9 card, as the web player does.
     */
    val isVideo: Boolean = false,
)

/**
 * A "Mixed for you" card and its English title, which is what says what kind
 * of mix it is whatever language [item] is shown in — see
 * [com.fahadali.onemusic.engine.youtube.OnlineMusic.mixedForYouKeyed].
 */
data class KeyedMix(val item: ShelfItem, val englishTitle: String)

/** How a shelf's items are laid out — the web player's `ShelfLayout`, by the same rules. */
enum class ShelfLayout {
    /** Square cards in one scrolling row. */
    CARDS,

    /** Track rows, four to a column — Quick picks, Listen again, Recents. */
    LIST,

    /** Widescreen cards for music videos. */
    VIDEO,
}

/** The signed-in Google account, as YouTube Music reports it. */
data class Account(
    val name: String,
    val email: String,
    val thumbnailUrl: String?,
)

/**
 * One identity the signed-in session can act as: the Google account's own
 * channel, plus any brand channel it owns.
 *
 * A brand channel is a separate YouTube identity attached to the same login,
 * and YouTube Music treats it as a separate listener — its own library, likes,
 * history and recommendations. Nothing in the cookie says which one is meant,
 * so a client that never asks gets whichever one the web player happens to
 * default to, which is why a listener whose music lives on a brand channel
 * signs in and is shown a stranger's account.
 *
 * @param pageId `X-Goog-PageId`. Null for the account's own channel, which is
 *   not a delegated page and must not be given one.
 * @param dataSyncId `context.user.onBehalfOfUser`, taken from the switcher's
 *   `datasyncIdToken` — never guessed, since Google answers one it cannot tie
 *   to the session with 401.
 */
data class AccountChannel(
    val name: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val pageId: String?,
    val dataSyncId: String?,
    /** Whether YouTube's own switcher marks this as the session's active one. */
    val activeOnWeb: Boolean,
) {
    /** Identity of the selection, stable across refetches of the list. */
    val key: String get() = pageId ?: dataSyncId ?: name
}

data class HomeShelf(
    val title: String,
    val items: List<ShelfItem>,
    /** YouTube's "strapline" — the grey line Apple Music runs under a heading. */
    val subtitle: String = "",
    val moreBrowseId: String? = null,
    val moreParams: String? = null,
    val layout: ShelfLayout = ShelfLayout.CARDS,
)

/** These shelves without their music videos, and without any shelf that leaves empty. */
fun List<HomeShelf>.withoutVideos(): List<HomeShelf> = mapNotNull { shelf ->
    if (shelf.layout == ShelfLayout.VIDEO) return@mapNotNull null
    val items = shelf.items.filterNot { it.isVideo }
    if (items.isEmpty()) null else shelf.copy(items = items)
}

/**
 * The layout a shelf of [items] gets, as the web player decides it: rows when
 * YouTube itself listed tracks as rows (or the shelf is Listen again, which the
 * web player shows that way), widescreen cards when most of it is videos.
 */
fun shelfLayoutFor(title: String, items: List<ShelfItem>, fromList: Boolean): ShelfLayout {
    if (items.isEmpty()) return ShelfLayout.CARDS
    val first = items.first()
    if (fromList && first.videoId != null) return ShelfLayout.LIST
    if (title.trim().equals("Listen again", ignoreCase = true)) return ShelfLayout.LIST
    if (items.count { it.isVideo } * 2 > items.size) return ShelfLayout.VIDEO
    return ShelfLayout.CARDS
}

/**
 * These shelves minus any that mostly repeat one already on the page, or one earlier in this
 * batch. YouTube serves the same new releases from FEmusic_new_releases ("Albums & singles") and
 * FEmusic_explore ("New albums & singles"), lightly reordered under a different heading, so a
 * title check alone lets both through.
 *
 * Only browsable items (albums, playlists, artists) are compared. Song shelves overlap on
 * purpose: Recents and YouTube's own "Listen again" share tracks but rank them differently.
 */
fun List<HomeShelf>.withoutRepeatsOf(existing: List<HomeShelf>): List<HomeShelf> {
    val shown = existing.toMutableList()
    return filter { shelf ->
        val keys = shelf.browseKeys()
        val repeat = keys.isNotEmpty() && shown.any { other ->
            val shared = other.browseKeys().count { it in keys }
            shared > 0 && shared >= REPEAT_SHELF_SHARE * minOf(shelf.items.size, other.items.size)
        }
        if (!repeat) shown += shelf
        !repeat
    }
}

/** Share of the smaller shelf's items both must hold for one to count as a repeat of the other. */
private const val REPEAT_SHELF_SHARE = 0.6

private fun HomeShelf.browseKeys(): Set<String> = items.mapNotNullTo(HashSet()) { it.browseId }

/** A page of the Home feed, plus the token for the next one — null once exhausted. */
data class HomeFeed(
    val shelves: List<HomeShelf>,
    val continuation: String?,
    /** The moods YouTube offers over the feed (Relax, Workout…), each this same feed for that mood. */
    val moods: List<MoodGenre> = emptyList(),
)

/** One server-defined group of the buttons shown on Explore. */
data class MoodGenreSection(
    val title: String,
    val items: List<MoodGenre>,
)

/** A mood or genre button and the exact browse request that it represents. */
data class MoodGenre(
    val title: String,
    val browseId: String,
    val params: String?,
    /** First real cover from the category's playlist shelves, loaded in the background. */
    val thumbnailUrl: String? = null,
    /** YouTube Music's own stripe colour for the button, as ARGB; null when the button carries none. */
    val stripeColor: Long? = null,
)

/**
 * The signed-in library, as YouTube Music splits it: the auto-generated Liked
 * Music playlist, the tracks explicitly added to the library, and a shelf per
 * saved collection (playlists, albums, artists, subscriptions, podcasts).
 */
data class LibraryPage(
    val likedSongs: List<Song>,
    val librarySongs: List<Song>,
    val shelves: List<HomeShelf>,
    /**
     * The continuation token behind [likedSongs]' first page, when Liked Music
     * has more tracks than that one page held. Consumed by whoever owns the
     * library's lifecycle to finish syncing the liked collection into
     * [com.fahadali.onemusic.engine.youtube.LikeState]; never stored as page state.
     */
    val likedContinuation: String? = null,
    /** [librarySongs] or [shelves] go on beyond what a quick look takes. */
    val cut: Boolean = false,
) {
    val isEmpty: Boolean
        get() = likedSongs.isEmpty() && librarySongs.isEmpty() && shelves.isEmpty()
}

/** A browsed album / artist / playlist page. */
data class DetailPage(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val songs: UiState<List<Song>>,
    val type: BrowseType = BrowseType.OTHER,
    /** Continuation behind the currently visible songs, if the listing can grow. */
    val continuation: String? = null,
    /** Albums / singles carousels, populated for artist pages. */
    val sections: List<HomeShelf> = emptyList(),
    /**
     * Tracks YouTube offers to round out a playlist but that were never
     * added — see [com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser.parsePlaylistShelf].
     * Shown as their own section with a button to actually add them, rather
     * than folded into [songs] where they'd read as the user's own picks.
     */
    val suggestedSongs: List<Song> = emptyList(),
    /**
     * Whether this release can be saved to the library and whether it already
     * is — null when the page doesn't offer it at all. Only ever set for an
     * album or playlist fetched with a session; see [LibraryState].
     */
    val library: LibraryState? = null,
    /**
     * The editorial blurb YouTube Music writes for a release or an artist —
     * absent for most playlists, which is also why the "About" section only
     * ever shows for an album or an artist page.
     */
    val description: String? = null,
    /** "1.2M subscribers" off an artist page's header — see [ArtistPage.subscriberCountText]. */
    val subscriberCountText: String? = null,
    /** "3.4M monthly listeners" off an artist page's header. */
    val monthlyListenerCount: String? = null,
    /**
     * Whether this artist's channel can be subscribed to and whether it already
     * is — null when the page doesn't offer it. Only ever set for an artist page
     * fetched with a session; see [SubscriptionState].
     */
    val subscription: SubscriptionState? = null,
    /** An artist page: the playlist of all their songs ("Top songs", Show all). */
    val moreSongsBrowseId: String? = null,
    /** An artist page's radio (Play radio). */
    val radio: WatchTarget? = null,
    /** An artist page's own catalogue, shuffled (Shuffle). */
    val shuffle: WatchTarget? = null,
    /** An album page: its artist's page (the credit line opens it). */
    val artistId: String? = null,
    /** An album page's footer: its date, label and copyright, as YouTube Music writes them. */
    val footer: String? = null,
)

/**
 * Whether an album or playlist is in the library, and the id that changes that.
 *
 * YouTube has no "save" verb for a release: a saved album is a *liked* one, and
 * what gets liked is the playlist behind the page rather than the browse id the
 * page was fetched with — an `MPREb…` album is backed by an `OLAK5uy_…`
 * playlist, and liking the browse id does nothing at all. So the id has to be
 * read off the page rather than derived from what was asked for.
 */
data class LibraryState(
    val playlistId: String,
    val saved: Boolean,
)

/**
 * Whether an artist's channel is subscribed to, and the channel that changes.
 *
 * An artist page is a channel page underneath, and subscribing is the YouTube
 * verb rather than a Music one: it takes the `UC…` channel id, which is also the
 * page's own browse id. Read off the header's subscribe button rather than
 * assumed from the browse id, because the button is also what says whether
 * YouTube offers the action here at all.
 */
data class SubscriptionState(
    val channelId: String,
    val subscribed: Boolean,
)

/** Parsed artist landing page. */
data class ArtistPage(
    val songs: List<Song>,
    /** Playlist holding the artist's full song list, when the page links one. */
    val moreSongsBrowseId: String?,
    val sections: List<HomeShelf>,
    /** The artist's own picture, off the page header. */
    val thumbnailUrl: String? = null,
    /** The single artist this page is for, as the header bills them. */
    val name: String? = null,
    /** The artist bio YouTube Music writes for the page, when it has one. */
    val description: String? = null,
    /** "1.2M subscribers" — the artist's YouTube channel, when subscribed counts are shown. */
    val subscriberCountText: String? = null,
    /** "3.4M monthly listeners", off the same header. */
    val monthlyListenerCount: String? = null,
    /** The header's subscribe button, when the page carries one. */
    val subscription: SubscriptionState? = null,
    /** The header's Mix button: the artist's radio, them and the artists around them. */
    val radio: WatchTarget? = null,
    /** The header's Shuffle button: the artist's own catalogue, shuffled. */
    val shuffle: WatchTarget? = null,
)

/**
 * A track's thumbs rating on the signed-in account.
 *
 * [INDIFFERENT] is YouTube's own word for "neither", and is a real state
 * rather than the absence of one — clearing a like is a request in its own
 * right (`like/removelike`), not the omission of one.
 */
enum class LikeStatus { LIKE, DISLIKE, INDIFFERENT }

/** Who can see a playlist. YouTube's own three values, sent verbatim. */
enum class PlaylistPrivacy(val label: String, val apiValue: String) {
    PRIVATE("Private", "PRIVATE"),
    UNLISTED("Unlisted", "UNLISTED"),
    PUBLIC("Public", "PUBLIC"),
}

/**
 * One of the account's own playlists, as the picker lists them.
 *
 * [playlistId] is the raw id (no `VL`), because that is what the edit endpoint
 * takes; [browseId] is the same playlist addressed as a page. Keeping both
 * spares every caller from remembering which prefix each side wants.
 */
data class UserPlaylist(
    val playlistId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
) {
    val browseId: String get() = "VL$playlistId"
}

/**
 * The per-track state that only YouTube can answer: its rating, and whether it
 * is in the library.
 *
 * Library membership is not addressable by video id — it is toggled with an
 * opaque feedback token that YouTube mints per row and per direction, so the
 * tokens have to be fetched before the action can be offered at all. Both
 * arrive together on the watch queue's own menu, which is why this is one
 * lookup rather than two.
 */
data class SongMenu(
    /**
     * The rating YouTube states on this row, or null when the row states
     * none — which is common, and is *not* the same as INDIFFERENT. A watch
     * queue frequently renders without a like button at all, and reading that
     * silence as "not liked" is how a liked song ends up claiming it isn't.
     */
    val likeStatus: LikeStatus?,
    val inLibrary: Boolean,
    val addToLibraryToken: String?,
    val removeFromLibraryToken: String?,
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
