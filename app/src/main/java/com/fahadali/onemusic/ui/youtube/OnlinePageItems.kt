package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.library.discs
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.engine.youtube.pages.PageStrings
import com.fahadali.onemusic.engine.youtube.pages.headerLines
import com.fahadali.onemusic.engine.youtube.pages.matching
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.ListModel
import com.fahadali.onemusic.ui.library.list.PageAction
import com.fahadali.onemusic.ui.library.list.PageArt
import com.fahadali.onemusic.ui.library.list.PageButton
import com.fahadali.onemusic.ui.library.list.PageInfo
import com.fahadali.onemusic.ui.shelf.CardKind

/** The words of an online page's list (from resources in the app, plain in tests). */
interface OnlinePageText : PageStrings {
    fun disc(number: Int): String
    val topSongs: String
    val onThisPhone: String
    val notCached: String
    val nothingMatches: String
}

/**
 * What an online page is built from: the [page] as loaded, whether it is a playlist the account made ([owned]), the account
 * ([signedIn]), the network ([offline]; [cached]: a song kept on the phone that plays without it), the toolbar's filter ([query]), an
 * artist's songs on this phone ([local]), and Save and Subscribe as the listener last set them ([saved], [subscribed]: null, as the
 * page says), and whether it is being saved right now ([saving]).
 */
data class OnlinePageInput(
    val page: DetailPage,
    val kind: BrowseType,
    val owned: Boolean = false,
    val signedIn: Boolean = false,
    val offline: Boolean = false,
    val cached: (String) -> Boolean = { false },
    val query: String = "",
    val local: List<Song> = emptyList(),
    val saved: Boolean? = null,
    val saving: Boolean = false,
    val subscribed: Boolean? = null,
)

/**
 * An online page as built for its list: the header ([info]), the rows ([list], whose songs are those Play takes: the rows as shown, less
 * those that cannot play offline), and an artist's songs on this phone ([localSongs], which a tap on one of their rows plays).
 */
data class OnlinePageModel(
    val info: PageInfo,
    val list: ListModel,
    val localSongs: List<Song>,
    /** The page's songs, all of them (before the filter): what Shuffle, Add to playlist and the queue take. */
    val allSongs: List<Song>,
)

/**
 * Builds an album's, an artist's or a playlist's page (IA 4.12), off the main thread: every text written here, the list only binds.
 *
 * - Album: the credit (the artist, a link to their page) under the title and the kind and year under that ("Single · 2024"); Play and
 *   Shuffle, Save, Download, Add to playlist, Share; the rows with the album's own numbers, by disc when there is more than one; the footer
 *   (date, label, ©); the page's other shelves ("More by").
 * - Artist: "1.2M monthly listeners" under the name; Shuffle and Play radio, Subscribe, Share; Top songs (five, and the way to all of them
 *   when YouTube has the full list); the artist's shelves (albums, singles, videos as stills, related artists as circles); their songs on
 *   this phone.
 * - Playlist: the owner under the title and how many songs there are under that; Play and Shuffle, Save (not the account's own) or Edit
 *   (its own), Download, Add to playlist, Share; the rows, filtered by [OnlinePageInput.query].
 *
 * Offline, rows not kept on the phone are dimmed, say so, and are left out of what plays.
 */
object OnlinePageItems {

    const val TOP_SONGS = 5

    fun build(input: OnlinePageInput, text: OnlinePageText, shelves: ShelfText, art: ArtSizes, revision: Long): OnlinePageModel {
        val page = input.page
        val songs = (page.songs as? UiState.Success)?.data.orEmpty()
        return when (input.kind) {
            BrowseType.ARTIST -> artist(input, songs, text, shelves, art, revision)
            else -> release(input, songs, text, shelves, art, revision)
        }
    }

    private fun release(input: OnlinePageInput, songs: List<Song>, text: OnlinePageText, shelves: ShelfText, art: ArtSizes, revision: Long): OnlinePageModel {
        val page = input.page
        val album = input.kind == BrowseType.ALBUM
        // As One UI 9.5's streaming album has it, kind and date only; a playlist says how many songs it has.
        val podcast = page.browseId.startsWith(PODCAST)
        val lines = headerLines(page.subtitle, input.kind, if (album) 0 else songs.size, text, podcast)
        val info = PageInfo(
            title = page.title,
            subtitle = lines.credit.ifBlank { null },
            subtitleKey = page.artistId?.takeIf { album },
            arts = listOfNotNull(page.thumbnailUrl),
            art = PageArt.COVER,
            line = lines.meta.ifBlank { null },
        )
        val items = ArrayList<LibraryItem>(songs.size + 12)
        val actions = buildList {
            when {
                input.owned -> add(PageAction(PageAction.Kind.EDIT))
                input.signedIn -> if (page.library != null) add(PageAction(PageAction.Kind.SAVE, on = input.saved ?: page.library?.saved == true))
                // Without an account it is saved on the phone.
                songs.isNotEmpty() -> add(PageAction(PageAction.Kind.SAVE, on = input.saved == true, busy = input.saving))
            }
            // Download: the album's or playlist's songs, kept on the phone together (its state follows the downloads).
            if (songs.isNotEmpty()) {
                add(PageAction(PageAction.Kind.DOWNLOAD, collection = page.browseId, songs = songs.map { it.videoId }.distinct()))
            }
            add(PageAction(PageAction.Kind.ADD_TO_PLAYLIST))
            add(PageAction(PageAction.Kind.SHARE))
        }
        val shown = if (album) songs.withIndex().toList() else songs.matching(input.query)
        val playable = ArrayList<Song>(shown.size)
        val discs = if (album) songs.discs() else emptyList()
        val several = songs.distinctBy { it.artist.lowercase() }.size > 1
        // An album page is one album: its own numbers when every row has one, else its order.
        val tagged = album && songs.isNotEmpty() && songs.all { it.trackNumber != null }
        var disc: Int? = null
        val repeats = HashMap<String, Int>()
        val rows = ArrayList<LibraryItem>(shown.size + discs.size)
        shown.forEach { (position, song) ->
            if (discs.isNotEmpty() && song.discNumber != disc) {
                disc = song.discNumber
                val label = text.disc(disc ?: 1)
                rows += LibraryItem.Section(label, LibraryItem.sectionId(label, 0))
            }
            val repeat = (repeats[song.videoId] ?: 0) + 1
            repeats[song.videoId] = repeat
            val missing = input.offline && !input.cached(song.videoId)
            val number = when {
                !album -> null
                tagged -> song.trackNumber?.toString() ?: ""
                else -> (position + 1).toString()
            }
            rows += LibraryItem.SongRow(
                song = song,
                // On an album's page the artist is said once, in its header, unless its songs are by several; the length is at the row's end.
                // Nor is a podcast's name said again with each episode: how long it is instead.
                subtitle = if (missing) text.notCached else if (podcast) song.durationText.orEmpty() else if (album && !several) "" else song.artist,
                index = if (missing) -1 else playable.size,
                id = if (repeat == 1) LibraryItem.songId(song) else LibraryItem.groupId("${song.videoId}#$repeat"),
                missing = missing,
                number = number,
                online = true,
                pickable = !missing,
                length = song.durationText.takeIf { album },
            )
            if (!missing) playable += song
        }
        items += LibraryItem.PageActions(PageButton.PLAY, PageButton.SHUFFLE, actions, playable = playable.isNotEmpty())
        items += rows
        if (shown.isEmpty() && input.query.isNotBlank()) items += LibraryItem.Caption(text.nothingMatches, CAPTION_ID)
        page.footer?.takeIf { album && it.isNotBlank() }?.let { items += LibraryItem.Caption(it, FOOTER_ID) }
        if (input.query.isBlank()) shelves(items, page.sections, shelves, art)
        items += LibraryItem.End
        return OnlinePageModel(info, ListModel(revision, items, playable), emptyList(), songs.filterPlayable(input))
    }

    private fun artist(input: OnlinePageInput, songs: List<Song>, text: OnlinePageText, shelves: ShelfText, art: ArtSizes, revision: Long): OnlinePageModel {
        val page = input.page
        val info = PageInfo(
            title = page.title, subtitle = null, subtitleKey = null, arts = listOfNotNull(page.thumbnailUrl), art = PageArt.CIRCLE,
            line = page.monthlyListenerCount ?: page.subscriberCountText,
        )
        val items = ArrayList<LibraryItem>(TOP_SONGS + page.sections.size * 2 + input.local.size + 8)
        val actions = buildList {
            val subscription = page.subscription
            if (input.signedIn && subscription != null) add(PageAction(PageAction.Kind.SUBSCRIBE, on = input.subscribed ?: subscription.subscribed))
            if (!input.offline) add(PageAction(PageAction.Kind.RADIO))
            add(PageAction(PageAction.Kind.SHARE))
        }
        val top = songs.take(TOP_SONGS)
        val playable = top.filter { !input.offline || input.cached(it.videoId) }
        items += LibraryItem.PageActions(
            // With no songs of its own on the page there is only YouTube's shuffle of the artist.
            if (songs.isEmpty()) PageButton.SHUFFLE else PageButton.PLAY,
            PageButton.SHUFFLE.takeIf { songs.isNotEmpty() },
            actions,
            playable = !input.offline && (page.shuffle != null || songs.isNotEmpty()) || playable.isNotEmpty(),
        )
        if (top.isNotEmpty()) {
            items += LibraryItem.ShelfTitle(text.topSongs, LibraryItem.sectionId(text.topSongs, 0), more = page.moreSongsBrowseId != null)
            var index = 0
            top.forEach { song ->
                val missing = input.offline && !input.cached(song.videoId)
                items += LibraryItem.SongRow(
                    song = song,
                    subtitle = if (missing) text.notCached else song.artist,
                    index = if (missing) -1 else index++,
                    id = LibraryItem.songId(song),
                    missing = missing,
                    online = true,
                    pickable = !missing,
                )
            }
        }
        shelves(items, page.sections, shelves, art)
        if (input.local.isNotEmpty()) {
            items += LibraryItem.ShelfTitle(text.onThisPhone, LibraryItem.sectionId(text.onThisPhone, 1))
            input.local.forEachIndexed { i, song ->
                items += LibraryItem.SongRow(song, song.artist, i, LibraryItem.groupId("local:${song.videoId}"))
            }
        }
        items += LibraryItem.End
        return OnlinePageModel(info, ListModel(revision, items, playable), input.local, songs.filterPlayable(input))
    }

    /** Each of [sections] under its heading, drawn as its style says (videos as stills, artists as circles). */
    private fun shelves(items: MutableList<LibraryItem>, sections: List<HomeShelf>, text: ShelfText, art: ArtSizes) {
        val titles = HashMap<String, Int>()
        sections.forEachIndexed { index, shelf ->
            if (shelf.items.isEmpty()) return@forEachIndexed
            val repeat = (titles[shelf.title] ?: 0) + 1
            titles[shelf.title] = repeat
            val key = "page:${shelf.title}#$repeat"
            val kind = OnlineShelves.kindOf(shelf, index + 1).let { if (it == CardKind.ROW) CardKind.SQUARE else it }
            if (shelf.title.isNotBlank()) items += LibraryItem.ShelfTitle(shelf.title, LibraryItem.sectionId(shelf.title, 10 + repeat))
            items += LibraryItem.Shelf(key, OnlineShelves.cards(shelf.items, kind, art, text), kind, LibraryItem.groupId(key))
        }
    }

    private fun List<Song>.filterPlayable(input: OnlinePageInput) = if (input.offline) filter { input.cached(it.videoId) } else this

    /** A podcast's page id starts so. */
    private const val PODCAST = "MPSP"

    private const val CAPTION_ID = -5L
    private const val FOOTER_ID = -6L
}
