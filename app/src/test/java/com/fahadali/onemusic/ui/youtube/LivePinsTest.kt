package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.shelf.LivePins
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pins against the library as it is now. */
class LivePinsTest {

    private val songs = listOf(Song("a", "One", "Ada", null, "3:00", albumName = "First"), Song("b", "Two", "Ada", null, "3:00", albumName = "First"))
    private val albums = LibraryGroups.albumsOf(songs, Locale.ENGLISH)
    private fun library(fromCache: Boolean = false) = LibraryState.Ready(songs, albums, emptyList(), emptyList(), 1, fromCache)
    private fun now(pin: Pin, library: LibraryState.Ready?, lists: List<Playlist>? = emptyList()) = LivePins.now(pin, library, lists) { "$it songs" }

    @Test
    fun anAlbumSaysHowManySongsItHasNowAndGoesWithThem() {
        val pin = Pin(albums.single().key, "First", "9 songs")
        assertEquals("2 songs", now(pin, library())?.line)
        val gone = Pin(LibraryGroups.albumKey("Gone", "Ada"), "Gone")
        assertNull(now(gone, library()))
        assertEquals("not read yet", gone, now(gone, null))
        assertEquals("the last start's songs", gone, now(gone, library(fromCache = true)))
    }

    @Test
    fun aFolderCountsWhatIsInsideItWhenFoldersAreATree() {
        fun song(id: String, folder: String) = Song(id, id, "Ada", null, "3:00", localPath = "/storage/emulated/0/Music$folder/$id.mp3")
        val all = listOf(song("a", ""), song("b", "/Live"), song("c", "/Live"))
        val folders = LibraryGroups.foldersOf(all, Locale.ENGLISH)
        val library = LibraryState.Ready(all, emptyList(), emptyList(), folders, 1, false)
        val pin = Pin(LibraryGroups.folderKey("/storage/emulated/0/Music"), "Music")
        assertEquals("1 songs", now(pin, library)?.line)
        assertEquals("3 songs", LivePins.now(pin, library, emptyList(), tree = true) { "$it songs" }?.line)
    }

    @Test
    fun aDeletedPlaylistsPinGoesOnceTheListsAreRead() {
        val pin = Pin("playlist-1", "Mine")
        assertEquals(pin, now(pin, library(), lists = null))
        assertNull(now(pin, library(), lists = emptyList()))
        val online = Pin("VLPL1", "Theirs", online = true)
        assertEquals(online, now(online, library()))
    }
}
