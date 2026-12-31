package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class LibraryGroupsTest {

    private fun song(
        id: String,
        title: String = id.uppercase(),
        artist: String = "Artist",
        album: String? = "Album",
        albumArtist: String? = null,
        track: Int? = null,
        path: String? = "/storage/emulated/0/Music/$id.mp3",
        year: Int? = null,
        added: Long? = null,
    ) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = title,
        artist = artist,
        thumbnailUrl = "art:$id",
        durationText = "3:00",
        albumName = album,
        albumArtist = albumArtist,
        trackNumber = track,
        localPath = path,
        year = year,
        localDateAddedSeconds = added,
    )

    private fun ids(songs: List<Song>) = songs.map { it.videoId.substringAfterLast('/') }
    private fun ids(group: LibraryGroup) = group.songIds.map { it.substringAfterLast('/') }

    @Test
    fun keysRoundTripNamesWithColonsAndSlashes() {
        val album = LibraryGroups.albumKey("Live: At The Hall", "AC/DC")
        assertEquals(LibraryGroups.Parsed(GroupKind.ALBUM, listOf("live: at the hall", "ac/dc")), LibraryGroups.parse(album))
        val artist = LibraryGroups.artistKey("Earth, Wind & Fire")
        assertEquals(GroupKind.ARTIST, LibraryGroups.kindOf(artist))
        val folder = LibraryGroups.folderKey("/storage/emulated/0/Music/Live: 2019/")
        assertEquals(listOf("/storage/emulated/0/Music/Live: 2019"), LibraryGroups.parse(folder)!!.parts)
    }

    @Test
    fun anythingElseIsNoKey() {
        assertNull(LibraryGroups.parse(null))
        assertNull(LibraryGroups.parse("local:group:album:all:x"))
        assertNull(LibraryGroups.parse("lib:bogus:x"))
        assertNull(LibraryGroups.parse("lib:album:onlyname"))
        assertNull(LibraryGroups.parse("lib:artist:"))
    }

    @Test
    fun anAlbumIsItsNameAndAlbumArtistSoTwoAlbumsOfOneNameStayTwo() {
        val songs = listOf(
            song("a", album = "Greatest Hits", artist = "Queen"),
            song("b", album = "Greatest Hits", artist = "ABBA"),
            song("c", album = "Greatest Hits", artist = "Queen feat. Someone"),
            song("d", album = "Mix", artist = "One", albumArtist = "Various Artists"),
            song("e", album = "Mix", artist = "Two", albumArtist = "Various Artists"),
            song("f", album = null),
        )
        val albums = LibraryGroups.albumsOf(songs, Locale.ENGLISH)
        assertEquals(listOf("Greatest Hits", "Greatest Hits", "Mix"), albums.map { it.title })
        assertEquals(setOf("Queen", "ABBA"), albums.take(2).map { it.subtitle }.toSet())
        val queen = albums.first { it.subtitle == "Queen" }
        assertEquals(listOf("a", "c"), ids(queen))
        assertEquals(listOf("d", "e"), ids(albums.last()))
        assertEquals("Various Artists", albums.last().subtitle)
    }

    @Test
    fun anAlbumSplitAcrossFoldersStaysOne() {
        val songs = listOf(
            song("a", album = "Record", track = 1, path = "/storage/emulated/0/Music/CD1/a.flac"),
            song("b", album = "Record", track = 2, path = "/storage/emulated/0/Music/CD2/b.flac"),
        )
        assertEquals(1, LibraryGroups.albumsOf(songs, Locale.ENGLISH).size)
    }

    @Test
    fun anAlbumsCoverIsItsFirstTracksAndItsYearTheNewest() {
        val songs = listOf(
            song("b", album = "Record", track = 2, year = 2019, added = 50),
            song("a", album = "Record", track = 1, year = 2020, added = 10),
        )
        val album = LibraryGroups.albumsOf(songs, Locale.ENGLISH).single()
        assertEquals("art:a", album.artUri)
        assertEquals(2020, album.year)
        assertEquals(360_000L, album.durationMs)
        assertEquals(50L, album.dateAddedSeconds)
    }

    @Test
    fun songsOfRebuildsAnAlbumInReleaseOrder() {
        val songs = listOf(
            song("b", album = "Live: At The Hall", track = 2),
            song("x", album = "Other"),
            song("a", album = "Live: At The Hall", track = 1),
        )
        val key = LibraryGroups.albumKey("Live: At The Hall", "Artist")
        assertEquals(listOf("a", "b"), ids(LibraryGroups.songsOf(key, songs)))
        assertEquals(listOf("a", "b"), ids(LibraryGroups.groupOf(key, songs, Locale.ENGLISH)!!))
        assertNull(LibraryGroups.groupOf(LibraryGroups.albumKey("Gone", "Artist"), songs))
    }

    @Test
    fun artistsAreLeadArtistsWithTheirAlbumsCounted() {
        val songs = listOf(
            song("a", artist = "Queen", album = "One"),
            song("b", artist = "Queen & David Bowie", album = "Two"),
            song("c", artist = "queen", album = "One"),
            song("d", artist = "Bowie", album = null),
        )
        val albums = LibraryGroups.albumsOf(songs, Locale.ENGLISH)
        val artists = LibraryGroups.artistsOf(songs, albums, Locale.ENGLISH)
        assertEquals(listOf("Bowie", "Queen"), artists.map { it.title })
        val queen = artists[1]
        assertEquals(listOf("a", "b", "c"), ids(queen))
        assertEquals(2, queen.albumCount)
        assertEquals("art:a", queen.artUri)
        // An artist with no album has no cover.
        assertNull(artists[0].artUri)
        assertEquals(0, artists[0].albumCount)
        assertEquals(listOf("a", "b", "c"), ids(LibraryGroups.songsOf(LibraryGroups.artistKey("QUEEN"), songs)))
    }

    @Test
    fun foldersGroupByDirectoryAndSkipPathless() {
        val songs = listOf(
            song("b", path = "/storage/emulated/0/Music/Rock/b.mp3"),
            song("a", path = "/storage/emulated/0/Music/Rock/a.mp3"),
            song("c", path = "/storage/1A2B-3C4D/Music/c.flac"),
            song("d", path = "/storage/emulated/0/Download/d.mp3"),
            song("x", path = null),
        )
        val folders = LibraryGroups.foldersOf(songs, Locale.ENGLISH)
        assertEquals(listOf("Download", "Music", "Rock"), folders.map { it.title })
        assertEquals(listOf("/Download", "1A2B-3C4D/Music", "/Music/Rock"), folders.map { it.subtitle })
        val rock = folders.last()
        assertEquals(listOf("b", "a"), ids(rock))
        // The page reads the same rows back off a fresh listing.
        assertEquals(listOf("b", "a"), ids(LibraryGroups.songsOf(rock.key, songs)))
    }

    @Test
    fun genresComeFromTheTagWhichMayNameSeveral() {
        val songs = listOf(
            song("a").copy(genre = "Rock"),
            song("b").copy(genre = "rock; Dream Pop ;rock"),
            song("c").copy(genre = "Hip-Hop/Rap"),
            song("d").copy(genre = " ; "),
            song("e"),
        )
        val genres = LibraryGroups.genresOf(songs, Locale.ENGLISH)
        assertEquals(listOf("Dream Pop", "Hip-Hop/Rap", "Rock"), genres.map { it.title })
        assertEquals(listOf("a", "b"), ids(genres.last()))
        // A page is opened by its key alone, and finds the same songs.
        for (genre in genres) assertEquals(genre, LibraryGroups.groupOf(genre.key, songs, Locale.ENGLISH))
        assertEquals(GroupKind.GENRE, LibraryGroups.kindOf(genres[1].key))
    }

    @Test
    fun aFolderPageListsTheNearestFoldersBelowIt() {
        val songs = listOf(
            song("a", path = "/storage/emulated/0/Music/a.mp3"),
            song("b", path = "/storage/emulated/0/Music/Rock/b.mp3"),
            song("c", path = "/storage/emulated/0/Music/Rock/70s/c.mp3"),
            song("d", path = "/storage/emulated/0/Music/Jazz/Live/d.mp3"),
            song("e", path = "/storage/emulated/0/Musical/e.mp3"),
        )
        val folders = LibraryGroups.foldersOf(songs, Locale.ENGLISH)
        val children = LibraryGroups.childFolders("/storage/emulated/0/Music/", folders)
        assertEquals(listOf("Live", "Rock"), children.map { it.title })
    }

    @Test
    fun asATreeTheFoldersThatOnlyHoldOthersAreThereToo() {
        val songs = listOf(
            song("a", path = "/storage/emulated/0/Music/Rock/a.mp3"),
            song("b", path = "/storage/emulated/0/Music/Jazz/Live/b.mp3"),
            song("c", path = "/storage/emulated/0/Music/Jazz/Studio/c.mp3"),
            song("d", path = "/storage/emulated/0/Download/d.mp3"),
            song("e", path = "/storage/1A2B-3C4D/Songs/e.mp3"),
            song("f", path = "/storage/emulated/0/f.mp3"),
        )
        val folders = LibraryGroups.foldersOf(songs, Locale.ENGLISH)
        val tree = LibraryGroups.folderTree(folders, Locale.ENGLISH)
        val top = LibraryGroups.topFolders(tree)
        // The storage itself holds one song: it is listed beside the rest, not around them.
        assertEquals(listOf("0", "Download", "Music", "Songs"), top.map { it.title })
        assertEquals(1, top.first().songCount)
        val music = top.first { it.title == "Music" }
        assertEquals("all below it", 3, music.songCount)
        assertEquals("/Music", music.subtitle)
        assertEquals(listOf("Jazz", "Rock"), LibraryGroups.childFolders(music.path!!, tree).map { it.title })
        assertEquals(listOf("Live", "Studio"), LibraryGroups.childFolders("/storage/emulated/0/Music/Jazz", tree).map { it.title })
        // One folder in another with nothing else is not a step of its own.
        val lone = LibraryGroups.foldersOf(listOf(song("a", path = "/storage/emulated/0/Music/One/Two/a.mp3")), Locale.ENGLISH)
        assertEquals(listOf("Two"), LibraryGroups.topFolders(LibraryGroups.folderTree(lone, Locale.ENGLISH)).map { it.title })
    }

    @Test
    fun composersComeFromTheTagWhichMayNameSeveral() {
        val songs = listOf(
            song("a").copy(composer = "Lennon, McCartney"),
            song("b").copy(composer = "lennon/McCartney"),
            song("c").copy(composer = "Sammy Davis, Jr."),
            song("d"),
        )
        val composers = LibraryGroups.composersOf(songs, Locale.ENGLISH)
        assertEquals(listOf("Lennon", "McCartney", "Sammy Davis, Jr."), composers.map { it.title })
        assertEquals(listOf("a", "b"), ids(composers.first()))
        for (composer in composers) assertEquals(composer, LibraryGroups.groupOf(composer.key, songs, Locale.ENGLISH))
        assertEquals(GroupKind.COMPOSER, LibraryGroups.kindOf(composers.first().key))
    }
}
