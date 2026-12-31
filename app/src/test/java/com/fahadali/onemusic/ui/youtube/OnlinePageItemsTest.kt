package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.LibraryState
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.SubscriptionState
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.PageAction
import com.fahadali.onemusic.ui.library.list.PageArt
import com.fahadali.onemusic.ui.library.list.PageButton
import com.fahadali.onemusic.ui.shelf.CardKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The online page's rows: what each kind of page shows, in what order, and what plays. */
class OnlinePageItemsTest {

    private val text = object : OnlinePageText {
        override val album = "Album"
        override val playlist = "Playlist"
        override val artist = "Artist"
        override fun songCount(count: Int) = "$count songs"
        override fun disc(number: Int) = "Disc $number"
        override val topSongs = "Top songs"
        override val onThisPhone = "Songs on this phone"
        override val notCached = "Not available offline"
        override val nothingMatches = "No songs match"
    }
    private val shelfText = object : ShelfText {
        override fun showAll(title: String) = "Show all $title"
        override fun moreFor(title: String) = "More for $title"
    }
    private val art = ArtSizes(144, 240, 48)

    private fun song(n: Int, title: String = "Song $n", disc: Int? = null, track: Int? = null) =
        Song("v$n", title, "Marlow Fen", null, durationText = "3:00", discNumber = disc, trackNumber = track)

    private fun build(input: OnlinePageInput) = OnlinePageItems.build(input, text, shelfText, art, 1)

    private fun page(type: BrowseType, songs: List<Song>, subtitle: String = "Album • Marlow Fen • 2024") =
        DetailPage("id", "Harbour Lights", subtitle, "art", UiState.Success(songs), type = type)

    @Test
    fun anAlbumHasOneFilledMainActionItsCreditAsALinkAndItsOwnNumbers() {
        val more = HomeShelf("More by Marlow Fen", listOf(ShelfItem("Field Notes", "Album • 2021", null, null, "MPREb_more1")))
        val model = build(
            OnlinePageInput(
                page(BrowseType.ALBUM, (1..3).map { song(it) }).copy(artistId = "UCartist", sections = listOf(more), footer = "© 2024 Lantern"),
                BrowseType.ALBUM,
            ),
        )
        assertEquals("Marlow Fen", model.info.subtitle)
        assertEquals("UCartist", model.info.subtitleKey)
        assertEquals(PageArt.COVER, model.info.art)
        val items = model.list.items
        val actions = items.first() as LibraryItem.PageActions
        assertEquals(PageButton.PLAY, actions.main)
        assertEquals(PageButton.SHUFFLE, actions.second)
        assertEquals("kind and date only, in the header", "2024", model.info.line)
        // Signed out: no Save.
        assertEquals("without an account Save is the phone's", listOf(PageAction.Kind.SAVE, PageAction.Kind.DOWNLOAD, PageAction.Kind.ADD_TO_PLAYLIST, PageAction.Kind.SHARE), actions.actions.map { it.kind })
        assertEquals(listOf("1", "2", "3"), items.filterIsInstance<LibraryItem.SongRow>().map { it.number })
        assertTrue("one artist throughout: their lengths alone", items.filterIsInstance<LibraryItem.SongRow>().all { it.subtitle.isEmpty() && it.length == "3:00" })
        assertTrue(items.any { it is LibraryItem.Caption && it.text == "© 2024 Lantern" })
        assertTrue(items.any { it is LibraryItem.ShelfTitle && it.label == "More by Marlow Fen" && !it.more })
        assertEquals(CardKind.SQUARE, items.filterIsInstance<LibraryItem.Shelf>().single().style)
        assertEquals(LibraryItem.End, items.last())
        assertEquals(3, model.list.songs.size)
    }

    @Test
    fun anAlbumOfTwoDiscsHasADiscHeadingOverEach() {
        val songs = listOf(song(1, disc = 1, track = 1), song(2, disc = 1, track = 2), song(3, disc = 2, track = 1))
        val items = build(OnlinePageInput(page(BrowseType.ALBUM, songs), BrowseType.ALBUM)).list.items
        assertEquals(listOf("Disc 1", "Disc 2"), items.filterIsInstance<LibraryItem.Section>().map { it.label })
        assertEquals(listOf("1", "2", "1"), items.filterIsInstance<LibraryItem.SongRow>().map { it.number })
    }

    @Test
    fun signedInSaveShowsWhatTheListenerLastSet() {
        val p = page(BrowseType.ALBUM, listOf(song(1))).copy(library = LibraryState("OLAK1", saved = false))
        val actions = build(OnlinePageInput(p, BrowseType.ALBUM, signedIn = true, saved = true)).list.items.first() as LibraryItem.PageActions
        assertEquals(PageAction(PageAction.Kind.SAVE, on = true), actions.actions.first())
    }

    @Test
    fun offlineOnlyTheKeptSongsPlayAndTheOthersSaySo() {
        val model = build(OnlinePageInput(page(BrowseType.ALBUM, (1..3).map { song(it) }), BrowseType.ALBUM, offline = true, cached = { it == "v2" }))
        val rows = model.list.items.filterIsInstance<LibraryItem.SongRow>()
        assertEquals(listOf(true, false, true), rows.map { it.missing })
        assertEquals(listOf(-1, 0, -1), rows.map { it.index })
        assertEquals("Not available offline", rows[0].subtitle)
        assertEquals(listOf("v2"), model.list.songs.map { it.videoId })
        assertTrue((model.list.items.first() as LibraryItem.PageActions).playable)
        val none = build(OnlinePageInput(page(BrowseType.ALBUM, listOf(song(1))), BrowseType.ALBUM, offline = true))
        assertFalse((none.list.items.first() as LibraryItem.PageActions).playable)
    }

    @Test
    fun aPlaylistFiltersItsRowsAndPlaysWhatIsShown() {
        val songs = listOf(song(1, "Low Tide"), song(2, "Glasshouse"), song(3, "Tide Pool"))
        val model = build(OnlinePageInput(page(BrowseType.PLAYLIST, songs, "Playlist • Ada"), BrowseType.PLAYLIST, query = "tide"))
        assertEquals(listOf("Low Tide", "Tide Pool"), model.list.items.filterIsInstance<LibraryItem.SongRow>().map { it.song.title })
        assertEquals(listOf("v1", "v3"), model.list.songs.map { it.videoId })
        assertEquals(3, model.allSongs.size)
        assertEquals("all of them, whatever is looked for", "3 songs", model.info.line)
        assertTrue(model.list.items.filterIsInstance<LibraryItem.SongRow>().all { it.number == null })
        val nothing = build(OnlinePageInput(page(BrowseType.PLAYLIST, songs, "Playlist • Ada"), BrowseType.PLAYLIST, query = "zzz"))
        assertTrue(nothing.list.items.any { it is LibraryItem.Caption && it.text == "No songs match" })
    }

    @Test
    fun aPodcastsEpisodesSayHowLongTheyAre() {
        val episodes = listOf(song(1).copy(artist = "Old Empires", durationText = "1:03:00"), song(2).copy(artist = "Old Empires", durationText = null))
        val page = page(BrowseType.OTHER, episodes, "The Archive").copy(browseId = "MPSPPLx")
        assertEquals(listOf("1:03:00", ""), build(OnlinePageInput(page, BrowseType.OTHER)).list.items.filterIsInstance<LibraryItem.SongRow>().map { it.subtitle })
    }

    @Test
    fun theAccountsOwnPlaylistHasEditNotSave() {
        val p = page(BrowseType.PLAYLIST, listOf(song(1)), "Playlist • You").copy(library = LibraryState("PL1", saved = true))
        val actions = build(OnlinePageInput(p, BrowseType.PLAYLIST, owned = true, signedIn = true)).list.items.first() as LibraryItem.PageActions
        assertEquals(
            listOf(PageAction.Kind.EDIT, PageAction.Kind.DOWNLOAD, PageAction.Kind.ADD_TO_PLAYLIST, PageAction.Kind.SHARE),
            actions.actions.map { it.kind },
        )
    }

    @Test
    fun anArtistLeadsWithShuffleAndRadioThenFiveTopSongsShelvesAndTheirSongsOnThisPhone() {
        val shelves = listOf(
            HomeShelf("Albums", listOf(ShelfItem("Field Notes", "2021", null, null, "MPREb_a1"))),
            HomeShelf("Fans might also like", listOf(ShelfItem("Ada Mire", "Artist", null, null, "UC0000000000000000000001"))),
        )
        val p = DetailPage(
            "UCartist", "Marlow Fen", "", "art", UiState.Success((1..8).map { song(it) }), type = BrowseType.ARTIST,
            sections = shelves, monthlyListenerCount = "1.2M monthly listeners", moreSongsBrowseId = "VLtop",
            subscription = SubscriptionState("UCartist", subscribed = false),
        )
        val local = listOf(Song("content://1", "Low Tide (Live)", "Marlow Fen", null, localId = 1))
        val model = build(OnlinePageInput(p, BrowseType.ARTIST, signedIn = true, local = local))
        assertEquals(PageArt.CIRCLE, model.info.art)
        assertNull(model.info.subtitle)
        val items = model.list.items
        val actions = items.first() as LibraryItem.PageActions
        assertEquals(PageButton.PLAY, actions.main)
        assertEquals(PageButton.SHUFFLE, actions.second)
        assertEquals("1.2M monthly listeners", model.info.line)
        assertEquals(listOf(PageAction.Kind.SUBSCRIBE, PageAction.Kind.RADIO, PageAction.Kind.SHARE), actions.actions.map { it.kind })
        assertEquals("Top songs", (items[1] as LibraryItem.ShelfTitle).label)
        assertTrue("the way to all of them", (items[1] as LibraryItem.ShelfTitle).more)
        val online = items.filterIsInstance<LibraryItem.SongRow>().filter { it.online }
        assertEquals(OnlinePageItems.TOP_SONGS, online.size)
        assertEquals(listOf(CardKind.SQUARE, CardKind.CIRCLE), items.filterIsInstance<LibraryItem.Shelf>().map { it.style })
        val phone = items.indexOfFirst { it is LibraryItem.ShelfTitle && it.label == "Songs on this phone" }
        assertTrue(phone > 0)
        assertEquals("Low Tide (Live)", (items[phone + 1] as LibraryItem.SongRow).song.title)
        assertEquals(local, model.localSongs)
    }
}
