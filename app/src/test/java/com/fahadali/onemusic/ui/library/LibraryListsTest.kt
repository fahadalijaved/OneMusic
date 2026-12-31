package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.ArtistSort
import com.fahadali.onemusic.engine.library.FolderSort
import com.fahadali.onemusic.engine.library.GenreSort
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.library.SortKey
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.LibraryText
import com.fahadali.onemusic.ui.library.list.ListModel
import com.fahadali.onemusic.ui.library.list.SmartList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

/** The library lists as built for the screen: order, sections, texts, the A-Z index and stable ids. */
class LibraryListsTest {

    /** Words without resources: plain and easy to read in a failure. */
    object Words : LibraryText {
        override fun join(first: String, second: String) = "$first · $second"
        override fun songs(count: Int) = "$count songs"
        override fun albums(count: Int) = "$count albums"
        override fun folders(count: Int) = "$count folders"
        override fun month(month: YearMonth) = "${month.month} ${month.year}"
        override val noDate = "No date"
        override val noAlbum = "No album"
        override val allFolders = "All"
        override val foldersHeading = "Folders"
        override val songsHeading = "Songs"
        override fun sortName(sort: SortKey) = sort.word
        override fun length(ms: Long) = "${ms / 60_000} min"
        override val albumWord = "Album"
        override val playlistWord = "Playlist"
        override fun disc(number: Int) = "Disc $number"
        override fun moreBy(artist: String) = "More by $artist"
        override val noPlaylists = "No playlists"
        override fun smartTitle(list: SmartList) = list.name
        override val notOnPhone = "Not on this phone"
        override val unknownArtist = "Unknown artist"
        override val likedHeading = "Liked on YouTube Music"
        override fun youTubePlaylist(count: Int?) = if (count == null) "YouTube Music" else "YouTube Music · $count songs"
    }

    private val lists = LibraryLists(Words, PlainLetters, LibrarySort(Locale.ENGLISH))

    private fun seconds(year: Int, month: Int) = YearMonth.of(year, month).atDay(10).atStartOfDay().toEpochSecond(ZoneOffset.UTC)

    private fun song(
        id: Int,
        title: String,
        artist: String = "Artist",
        album: String? = "Album",
        added: Long? = null,
        length: String? = "3:00",
        path: String? = "/storage/emulated/0/Music/$artist/$title.mp3",
    ) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationText = length,
        albumName = album,
        localUri = "content://media/external/audio/media/$id",
        localPath = path,
        localDateAddedSeconds = added,
        localId = id.toLong(),
    )

    private fun ListModel.labels() = items.filterIsInstance<LibraryItem.Section>().map { it.label }
    private fun ListModel.titles() = items.mapNotNull {
        when (it) {
            is LibraryItem.SongRow -> it.song.title
            is LibraryItem.GroupRow -> it.group.title
            is LibraryItem.Tile -> it.group.title
            else -> null
        }
    }

    /** Many songs, two per letter from A to Z (more than the index needs). */
    private fun alphabet(): List<Song> = ('A'..'Z').flatMapIndexed { i, c -> listOf(song(i * 2, "$c one"), song(i * 2 + 1, "$c two")) }

    @Test
    fun tracksByNameRunOnBetweenTheHeaderAndTheEnd() {
        val model = lists.tracks(listOf(song(3, "beta"), song(1, "Alpha"), song(2, "2 Step"), song(4, "Bravo")), TrackSort.NAME, false, 7)
        assertTrue(model.items.first() is LibraryItem.Header)
        assertEquals(LibraryItem.End, model.items.last())
        assertTrue("letters have no headings", model.labels().isEmpty())
        assertEquals(listOf("2 Step", "Alpha", "beta", "Bravo"), model.titles())
        assertEquals(7, model.revision)
        // Too short for the index.
        assertTrue(model.indexLabels.isEmpty())
        val header = model.items.first() as LibraryItem.Header
        assertEquals("name", header.sortLabel)
        assertEquals(4, header.songCount)
    }

    @Test
    fun theIndexListsEachLetterOnceAndPointsAtItsFirstSong() {
        val model = lists.tracks(alphabet(), TrackSort.NAME, false, 1)
        assertEquals(('A'..'Z').map(Char::toString), model.indexLabels)
        model.indexStarts.forEachIndexed { i, start ->
            val row = model.items[start] as LibraryItem.SongRow
            assertEquals("${model.indexLabels[i]} one", row.song.title)
        }
    }

    @Test
    fun reversedNamesRunZToA() {
        val model = lists.tracks(alphabet(), TrackSort.NAME, true, 1)
        assertEquals("Z two", model.titles().first())
        assertEquals("Z", model.indexLabels.first())
        assertTrue((model.items.first() as LibraryItem.Header).reversed)
    }

    @Test
    fun dateAddedGroupsByMonthNewestFirstWithoutAnIndex() {
        val songs = alphabet().mapIndexed { i, s -> s.copy(localDateAddedSeconds = if (i < 30) seconds(2026, 11) else seconds(2026, 12)) } +
            song(99, "Undated", added = null)
        val model = lists.tracks(songs, TrackSort.DATE_ADDED, false, 1)
        assertEquals(listOf("DECEMBER 2026", "NOVEMBER 2026", "No date"), model.labels())
        assertTrue("months are not letters", model.indexLabels.isEmpty())
    }

    @Test
    fun lengthIsOneGroup() {
        val model = lists.tracks(listOf(song(1, "A", length = "5:00"), song(2, "B", length = "1:00")), TrackSort.DURATION, false, 1)
        assertTrue(model.labels().isEmpty())
        assertEquals(listOf("A", "B"), model.titles())
    }

    @Test
    fun rowsSayTheArtistAlone() {
        val songs = listOf(song(1, "One", artist = "Lena", album = "Harbour"), song(2, "Two", artist = "Milo", album = null, length = null))
        val byName = lists.tracks(songs, TrackSort.NAME, false, 1).items.filterIsInstance<LibraryItem.SongRow>()
        assertEquals(listOf("Lena", "Milo"), byName.map { it.subtitle })
        val byAlbum = lists.tracks(songs, TrackSort.ALBUM, false, 1)
        assertEquals(listOf("Lena", "Milo"), byAlbum.items.filterIsInstance<LibraryItem.SongRow>().map { it.subtitle })
        // Songs with no album come last, under a heading the index leaves out.
        assertEquals(listOf("No album"), byAlbum.labels())
    }

    @Test
    fun playableSongsFollowTheRowsAndEachRowKnowsItsPlace() {
        val model = lists.tracks(alphabet().shuffled(java.util.Random(4)), TrackSort.NAME, false, 1)
        val rows = model.items.filterIsInstance<LibraryItem.SongRow>()
        assertEquals(rows.map { it.song }, model.songs)
        rows.forEachIndexed { i, row -> assertEquals(i, row.index) }
        assertEquals(rows.first().song.videoId, model.songs.first().videoId)
        assertEquals(model.items.indexOf(rows[3]), model.songPositions[rows[3].song.videoId])
    }

    @Test
    fun idsAreUniqueStableAndSongsUseTheirMediaStoreId() {
        val first = lists.tracks(alphabet(), TrackSort.NAME, false, 1)
        val ids = first.items.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val again = lists.tracks(alphabet().reversed(), TrackSort.NAME, false, 2)
        assertEquals("same songs, same ids", ids, again.items.map { it.id })
        val row = first.items.filterIsInstance<LibraryItem.SongRow>().first()
        assertEquals(row.song.localId, row.id)
        assertTrue(first.items.filterIsInstance<LibraryItem.Section>().all { it.id < -2 })
    }

    private fun groups(songs: List<Song>) = LibraryGroups.albumsOf(songs.sortedBy { it.title }, Locale.ENGLISH)

    @Test
    fun albumsAsAGridAreTilesWithoutHeadingsAndTheIndexPointsAtTiles() {
        val songs = ('A'..'Z').flatMapIndexed { i, c ->
            listOf(song(i * 2, "$c song", album = "$c album"), song(i * 2 + 1, "$c other", album = "$c second album"))
        }
        val albums = groups(songs)
        val byKey = songs.groupBy { LibraryGroups.albumKeyOf(it) }
        val songsOf = { g: LibraryGroup -> byKey[g.key].orEmpty() }
        val grid = lists.albums(albums, AlbumSort.NAME, false, true, songsOf, 1)
        assertTrue(grid.grid)
        assertTrue(grid.labels().isEmpty())
        assertEquals(52, grid.items.count { it is LibraryItem.Tile })
        grid.indexStarts.forEachIndexed { i, start ->
            val tile = grid.items[start] as LibraryItem.Tile
            assertEquals(grid.indexLabels[i], tile.group.title.first().toString())
        }
        assertEquals("Shuffle and Play take every album's songs", 52, grid.songs.size)
        val tile = grid.items.filterIsInstance<LibraryItem.Tile>().first()
        assertEquals("Artist" to "1 songs", tile.subtitle to tile.count)

        val list = lists.albums(albums, AlbumSort.NAME, false, false, songsOf, 2)
        assertFalse(list.grid)
        assertTrue(list.labels().isEmpty())
        val row = list.items.filterIsInstance<LibraryItem.GroupRow>().first()
        assertEquals("Artist · 1 songs", row.subtitle)
    }

    @Test
    fun artistsSayTheirAlbumsAndSongs() {
        val songs = listOf(song(1, "One", artist = "Lena", album = "A"), song(2, "Two", artist = "Lena", album = "B"), song(3, "Three", artist = "Milo", album = null))
        val sorted = songs.sortedBy { it.title }
        val albums = LibraryGroups.albumsOf(sorted, Locale.ENGLISH)
        val artists = LibraryGroups.artistsOf(sorted, albums, Locale.ENGLISH)
        val model = lists.artists(artists, ArtistSort.NAME, false, false, { g -> sorted.filter { it.videoId in g.songIds } }, 1)
        assertEquals(listOf("2 albums · 2 songs", "1 songs"), model.items.filterIsInstance<LibraryItem.GroupRow>().map { it.subtitle })
        val bySongs = lists.artists(artists, ArtistSort.SONGS, false, false, { emptyList() }, 2)
        assertEquals(listOf("Lena", "Milo"), bySongs.titles())
        assertTrue(bySongs.labels().isEmpty())
    }

    @Test
    fun foldersSayTheirPathAndInATreeWhatTheyHold() {
        val songs = listOf(song(1, "One", artist = "Rock"), song(2, "Two", artist = "Jazz"), song(3, "Three", artist = "Jazz"))
        val folders = LibraryGroups.foldersOf(songs, Locale.ENGLISH)
        val model = lists.folders(folders, FolderSort.NAME, false, { g -> songs.filter { it.videoId in g.songIds } }, 1)
        assertTrue(model.labels().isEmpty())
        assertEquals(listOf("Jazz", "Rock"), model.titles())
        assertEquals("/Music/Jazz", (model.items[1] as LibraryItem.GroupRow).subtitle)
        assertEquals(3, model.songs.size)
        val tree = LibraryGroups.folderTree(folders, Locale.ENGLISH)
        val top = lists.folders(LibraryGroups.topFolders(tree), FolderSort.NAME, false, { emptyList() }, 4) {
            LibraryGroups.childFolders(it.path!!, tree).size
        }
        assertEquals(listOf("2 folders · 3 songs"), top.items.filterIsInstance<LibraryItem.GroupRow>().map { it.subtitle })
        val bySongs = lists.folders(folders, FolderSort.SONGS, false, { emptyList() }, 2)
        assertEquals(listOf("Jazz", "Rock"), bySongs.titles())
        assertEquals(listOf("Rock", "Jazz"), lists.folders(folders, FolderSort.SONGS, true, { emptyList() }, 3).titles())
    }

    @Test
    fun genresAreOneGroupAndASongInTwoPlaysOnce() {
        val songs = listOf(song(1, "One").copy(genre = "Rock; Pop"), song(2, "Two").copy(genre = "pop"), song(3, "Three"))
        val genres = LibraryGroups.genresOf(songs, Locale.ENGLISH)
        val model = lists.genres(genres, GenreSort.NAME, false, { g -> songs.filter { it.videoId in g.songIds } }, 1)
        assertTrue(model.labels().isEmpty())
        assertEquals(listOf("Pop", "Rock"), model.titles())
        assertEquals("2 songs", (model.items[1] as LibraryItem.GroupRow).subtitle)
        assertEquals("a song in both plays once", listOf("One", "Two"), model.songs.map { it.title })
        assertEquals(listOf("Rock", "Pop"), lists.genres(genres, GenreSort.SONGS, true, { emptyList() }, 2).titles())
    }

    @Test
    fun aFolderPageListsItsFoldersThenItsSongs() {
        val songs = listOf(song(1, "Loose", path = "/storage/emulated/0/Music/Loose.mp3"), song(2, "Deep", artist = "Rock"))
        val folders = LibraryGroups.foldersOf(songs, Locale.ENGLISH)
        val children = LibraryGroups.childFolders("/storage/emulated/0/Music", folders)
        val model = lists.page(songs.take(1), children, 1)
        assertEquals(listOf("Folders", "Songs"), model.labels())
        assertEquals(listOf("Rock", "Loose"), model.titles())
        assertEquals(null, (model.items.first() as LibraryItem.Header).sortLabel)
        assertEquals(1, model.songs.size)
        val plain = lists.page(songs, emptyList(), 2)
        assertTrue("no headings without folders", plain.labels().isEmpty())
        assertTrue(lists.page(emptyList(), emptyList(), 3).isEmpty)
    }

    @Test
    fun anArtistsSongsStandUnderTheirAlbumsByName() {
        val songs = listOf(
            song(1, "Zinc", artist = "Lena", album = "Harbour"), song(2, "Amber", artist = "Lena", album = "Harbour"),
            song(3, "Field", artist = "Lena", album = "Atlas"), song(4, "Loose", artist = "Lena", album = null),
        )
        val albums = LibraryGroups.albumsOf(songs, Locale.ENGLISH).map { album -> album to songs.filter { it.videoId in album.songIds } }
        val model = lists.artistPage(albums.reversed(), songs.filter { it.albumName == null }, 1)
        assertEquals(listOf("Atlas", "Harbour"), model.items.filterIsInstance<LibraryItem.AlbumHead>().map { it.album.title })
        assertEquals(listOf("Field", "Zinc", "Amber", "Loose"), model.songs.map { it.title })
        val rows = model.items.filterIsInstance<LibraryItem.SongRow>()
        assertEquals("each row plays its own song", (0..3).toList(), rows.map { it.index })
        assertEquals("as the album's page has them; the ones on no album as any list", listOf("-", "-", "-", null), rows.map { it.number })
        assertEquals(listOf("", "", "", "Lena"), rows.map { it.subtitle })
        assertEquals("the ones on no album last, under a heading", listOf("No album"), model.labels())
        assertTrue("no heading where there is no album at all", lists.artistPage(emptyList(), songs.takeLast(1), 2).labels().isEmpty())
    }

    @Test
    fun anArtistsAlbumsAreAGridByYearOrByName() {
        val albums = listOf("Low" to 2019, "High" to 2024, "Mid" to 2021).map { (title, year) ->
            LibraryGroup("lib:album:$title", GroupKind.ALBUM, title, "Lena", null, listOf(title), year = year)
        }
        val byYear = lists.artistAlbums(albums, AlbumSort.YEAR, 1)
        assertTrue(byYear.grid)
        assertEquals(listOf("High", "Mid", "Low"), byYear.items.filterIsInstance<LibraryItem.Tile>().map { it.group.title })
        assertEquals("2024", byYear.items.filterIsInstance<LibraryItem.Tile>().first().subtitle)
        assertEquals(listOf("High", "Low", "Mid"), lists.artistAlbums(albums, AlbumSort.NAME, 2).items.filterIsInstance<LibraryItem.Tile>().map { it.group.title })
        assertTrue("none: the page says so", lists.artistAlbums(emptyList(), AlbumSort.YEAR, 3).isEmpty)
    }

    @Test
    fun anAlbumSaysItsYearAndItsWholeLength() {
        val songs = listOf(song(1, "One", length = "3:05"), song(2, "Two", length = "61:00"))
        val album = LibraryGroup("lib:album:a", GroupKind.ALBUM, "A", "Lena", null, emptyList(), year = 2024)
        assertEquals("2024 | 1:04:05", lists.albumInfo(album, songs))
        assertEquals("1:04:05", lists.albumInfo(album.copy(year = null), songs))
        assertEquals("2024", lists.albumInfo(album, emptyList()))
        assertEquals(null, lists.albumInfo(album.copy(year = null), emptyList()))
    }

    @Test
    fun inATreeTheWayToAFolderStandsOverItAndItsFoldersRunOnIntoItsSongs() {
        val songs = listOf(
            song(1, "Loose", path = "/storage/emulated/0/Music/Loose.mp3"),
            song(2, "Live", path = "/storage/emulated/0/Music/Rock/Live/Live.mp3"),
            song(3, "Deep", path = "/storage/emulated/0/Music/Rock/Deep.mp3"),
        )
        val tree = LibraryGroups.folderTree(LibraryGroups.foldersOf(songs, Locale.ENGLISH), Locale.ENGLISH)
        val rock = tree.single { it.title == "Rock" }
        val way = lists.wayTo(rock, tree)
        assertEquals(listOf("All", "Music", "Rock"), way.parts.map { it.name })
        assertEquals(listOf(null, LibraryGroups.folderKey("/storage/emulated/0/Music"), rock.key), way.parts.map { it.key })
        val inside = LibraryGroups.childFolders(rock.path!!, tree)
        val model = lists.page(songs.takeLast(1), inside, 1, below = songs.drop(1), inside = { 0 }, way = way)
        assertEquals(way, model.items.first())
        assertTrue("no headings", model.labels().isEmpty())
        assertEquals(listOf("Live", "Deep"), model.titles())
        assertEquals("1 songs", model.items.filterIsInstance<LibraryItem.GroupRow>().single().subtitle)
    }

    @Test
    fun anAlbumsSongsSayWhoSingsOnlyWhereThereAreSeveral() {
        fun page(vararg songs: Song) = lists.albumPage(groups(songs.toList()).single(), songs.toList(), emptyList(), 1).items.filterIsInstance<LibraryItem.SongRow>()
        val one = song(1, "One", artist = "Lena").copy(albumArtist = "Lena", trackNumber = 4)
        val two = song(2, "Two", artist = "Lena", length = "2:10").copy(albumArtist = "Lena")
        val alone = page(one, two)
        assertEquals(listOf("", ""), alone.map { it.subtitle })
        assertEquals("a dash where the file names no number", listOf("4", "-"), alone.map { it.number })
        assertEquals(listOf("3:00", "2:10"), alone.map { it.length })
        val guest = song(3, "Three", artist = "Milo").copy(albumArtist = "Lena")
        assertEquals(listOf("Lena", "Lena", "Milo"), page(one, two, guest).map { it.subtitle })
    }
}
