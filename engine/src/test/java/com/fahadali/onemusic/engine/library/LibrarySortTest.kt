package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

class LibrarySortTest {

    private val sort = LibrarySort(Locale.ENGLISH)

    private fun song(id: String, title: String, artist: String = "Artist", album: String? = null, added: Long? = null, length: String? = null) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, albumName = album, localDateAddedSeconds = added, durationText = length)

    private fun group(title: String, sub: String? = null, year: Int? = null, songs: Int = 1, albums: Int = 0, added: Long = 0, path: String? = null) =
        LibraryGroup(
            key = "k:$title:$path",
            kind = GroupKind.ALBUM,
            title = title,
            subtitle = sub,
            artUri = null,
            songIds = List(songs) { "s$it" },
            year = year,
            albumCount = albums,
            dateAddedSeconds = added,
            path = path,
        )

    private val songs = listOf(
        song("1", "beta", artist = "Zed", album = "Y", added = 300, length = "2:00"),
        song("2", "Alpha", artist = "Abe", album = "Z", added = 100, length = "5:00"),
        song("3", "écho", artist = "Moe", album = null, added = 200, length = "3:00"),
        song("4", "alpha", artist = "Moe", album = "A", added = 400, length = "1:00"),
    )

    private fun ids(list: List<Song>) = list.map { it.videoId }

    @Test
    fun tracksSortByEachKeyInItsNaturalDirection() {
        assertEquals(listOf("2", "4", "1", "3"), ids(sort.tracks(songs, TrackSort.NAME, descending = false)))
        assertEquals(listOf("2", "4", "3", "1"), ids(sort.tracks(songs, TrackSort.ARTIST, descending = false)))
        // Songs without an album come last.
        assertEquals(listOf("4", "1", "2", "3"), ids(sort.tracks(songs, TrackSort.ALBUM, descending = false)))
        // Newest and longest first.
        assertEquals(listOf("4", "1", "3", "2"), ids(sort.tracks(songs, TrackSort.DATE_ADDED, descending = false)))
        assertEquals(listOf("2", "3", "1", "4"), ids(sort.tracks(songs, TrackSort.DURATION, descending = false)))
    }

    @Test
    fun descendingTurnsTheKeyRoundButNotTheTieBreak() {
        assertEquals(listOf("3", "1", "4", "2"), ids(sort.tracks(songs, TrackSort.NAME, descending = true)))
        assertEquals(listOf("2", "3", "1", "4"), ids(sort.tracks(songs, TrackSort.DATE_ADDED, descending = true)))
        // Equal artists keep A-Z by title both ways.
        assertEquals(listOf("1", "4", "3", "2"), ids(sort.tracks(songs, TrackSort.ARTIST, descending = true)))
    }

    @Test
    fun groupsSortByTheirKeys() {
        val albums = listOf(group("Beta", "Zed", year = 2001, added = 5), group("alpha", "Moe", year = 2020, added = 1), group("Gamma", "Abe"))
        assertEquals(listOf("alpha", "Beta", "Gamma"), sort.albums(albums, AlbumSort.NAME, false).map { it.title })
        assertEquals(listOf("Gamma", "alpha", "Beta"), sort.albums(albums, AlbumSort.ARTIST, false).map { it.title })
        assertEquals(listOf("alpha", "Beta", "Gamma"), sort.albums(albums, AlbumSort.YEAR, false).map { it.title })
        assertEquals(listOf("Gamma", "Beta", "alpha"), sort.albums(albums, AlbumSort.YEAR, true).map { it.title })
        assertEquals(listOf("Beta", "alpha", "Gamma"), sort.albums(albums, AlbumSort.DATE_ADDED, false).map { it.title })

        val artists = listOf(group("Abe", songs = 3, albums = 1), group("Moe", songs = 9, albums = 1), group("Zed", songs = 1, albums = 4))
        assertEquals(listOf("Zed", "Abe", "Moe"), sort.artists(artists, ArtistSort.ALBUMS, false).map { it.title })
        assertEquals(listOf("Moe", "Abe", "Zed"), sort.artists(artists, ArtistSort.SONGS, false).map { it.title })
        assertEquals(listOf("Zed", "Moe", "Abe"), sort.artists(artists, ArtistSort.NAME, true).map { it.title })

        val folders = listOf(group("Rock", path = "/b/Rock", songs = 2), group("Rock", path = "/a/Rock", songs = 5), group("Jazz", path = "/z/Jazz"))
        assertEquals(listOf("/z/Jazz", "/a/Rock", "/b/Rock"), sort.folders(folders, FolderSort.NAME, false).map { it.path })
        assertEquals(listOf("/a/Rock", "/b/Rock", "/z/Jazz"), sort.folders(folders, FolderSort.PATH, false).map { it.path })
        assertEquals(listOf("/a/Rock", "/b/Rock", "/z/Jazz"), sort.folders(folders, FolderSort.SONGS, false).map { it.path })
    }

    @Test
    fun sortWordsReadBackAndUnknownOnesFallBack() {
        assertEquals(TrackSort.DURATION, sortOf<TrackSort>("duration"))
        assertEquals(TrackSort.NAME, sortOf<TrackSort>("nonsense"))
        assertEquals(listOf("name", "albums", "songs"), sortWords<ArtistSort>())
        assertEquals(FavouriteSort.DATE_ADDED, sortOf<FavouriteSort>(""))
    }

    @Test
    fun letterSectionsPutDigitsAndSymbolsUnderHash() {
        val titles = listOf("(Intro)", "99 Problems", "alpha", "Apple", "Écho", "eagle", "Zebra")
        val sorted = sort.tracks(titles.mapIndexed { i, t -> song("$i", t) }, TrackSort.NAME, false)
        val sections = LibrarySort.sections(sorted) { PlainLetters.label(it.title) }
        assertEquals(listOf("#", "A", "E", "Z"), sections.labels)
        assertArrayEquals(intArrayOf(0, 2, 4, 6), sections.starts)
        // Every start is the first row of its letter.
        sections.starts.forEachIndexed { index, start -> assertEquals(sections.labels[index], PlainLetters.label(sorted[start].title)) }
        assertEquals(1, sections.sectionOf(3))
        assertEquals(3, sections.sectionOf(6))
    }

    @Test
    fun otherScriptsAreHeadedByTheirOwnLetter() {
        assertEquals("Е", PlainLetters.label("ёлка"))
        assertEquals("Ж", PlainLetters.label("жук"))
        assertEquals("Ω", PlainLetters.label("ωμέγα"))
        assertEquals("#", PlainLetters.label(""))
        assertEquals("#", PlainLetters.label("  "))
    }

    @Test
    fun dateAddedSectionsAreMonths() {
        val zone = ZoneOffset.UTC
        val december = 1_796_342_400L // 2026-12-04
        val november = 1_793_664_000L // 2026-11-03
        val sorted = sort.tracks(
            listOf(song("a", "A", added = november), song("b", "B", added = december), song("c", "C", added = december + 60)),
            TrackSort.DATE_ADDED,
            false,
        )
        val sections = LibrarySort.sections(sorted) { LibrarySort.monthAdded(it.localDateAddedSeconds, zone).toString() }
        assertEquals(listOf(YearMonth.of(2026, 12).toString(), YearMonth.of(2026, 11).toString()), sections.labels)
        assertArrayEquals(intArrayOf(0, 2), sections.starts)
        assertEquals(null, LibrarySort.monthAdded(null, zone))
    }

    @Test
    fun anEmptyListHasNoSections() {
        val sections = LibrarySort.sections(emptyList<Song>()) { it.title }
        assertTrue(sections.labels.isEmpty())
        assertEquals(0, sections.sectionOf(5))
    }
}
