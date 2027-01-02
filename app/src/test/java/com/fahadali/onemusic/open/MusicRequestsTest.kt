package com.fahadali.onemusic.open

import androidx.test.core.app.ApplicationProvider
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.PlaylistFile
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.library.list.SmartList
import com.fahadali.onemusic.ui.settings.PlaylistTransfer
import com.fahadali.onemusic.widget.PlaylistTile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MusicRequestsTest {

    private fun song(id: Long, path: String) = Song(
        videoId = "content://media/external/audio/media/$id", title = "T$id", artist = "A", thumbnailUrl = null,
        localUri = "content://media/external/audio/media/$id", localPath = path, localId = id, sizeBytes = id * 1000,
    )

    private val library = LibraryState.Ready(
        listOf(
            song(1, "/storage/emulated/0/Music/One/a.mp3"),
            song(2, "/storage/emulated/0/Music/Two/a.mp3"),
            song(3, "/storage/emulated/0/Download/b.mp3"),
        ),
        emptyList(), emptyList(), emptyList(), revision = 1, fromCache = false,
    )

    private fun found(address: String, path: String?, name: String?, size: Long? = null) = MusicRequests.inLibrary(address, path, name, size, library)?.localId

    @Test
    fun `a MediaStore address is its song, whatever volume or table it names`() {
        assertEquals(2L, found("content://media/external/audio/media/2", "/external/audio/media/2", "a.mp3"))
        assertEquals(3L, found("content://media/external_primary/file/3", null, null))
    }

    @Test
    fun `a file manager's address is matched by the end of its path`() {
        assertEquals(1L, found("content://some.files/device_storage/Music/One/a.mp3", "/device_storage/Music/One/a.mp3", "a.mp3"))
        assertEquals(2L, found("file:///storage/emulated/0/Music/Two/a.mp3", "/storage/emulated/0/Music/Two/a.mp3", "a.mp3"))
    }

    @Test
    fun `a file from a message is a song here only with the same name and size`() {
        assertEquals(3L, found("content://chat/part/77", "/part/77", "b.mp3", 3000))
        assertNull("another file of that name", found("content://chat/part/77", "/part/77", "b.mp3", 4000))
        assertNull(found("content://chat/part/78", "/part/78", "b.mp3"))
        assertNull(found("content://chat/part/79", "/part/79", null, 3000))
    }

    @Test
    fun `the phone's own sounds are not songs of the library`() {
        assertNull(found("content://media/internal/audio/media/2", "/internal/audio/media/2", "a.ogg", 10))
    }

    @Test
    fun `a playlist widget's tile plays what it stands for`() = runBlocking {
        val played = ArrayList<String>()
        val own = Playlist("playlist:1", "Mine", 0, 0, listOf(PlaylistEntry("e", 0, StoredSong.of(song(2, "/storage/emulated/0/Music/Two/a.mp3")))))
        val requests = MusicRequests(
            app = ApplicationProvider.getApplicationContext(), library = { library }, playlists = { listOf(own) }, online = { emptyList() },
            play = { songs, _ -> played += songs.map { it.title }; songs.isNotEmpty() }, resume = {},
            favourites = { listOf(Favourite(0, StoredSong.of(song(3, "/storage/emulated/0/Download/b.mp3")))) },
            smart = { list -> if (list == SmartList.MOST_PLAYED) listOf(song(1, "/storage/emulated/0/Music/One/a.mp3")) else emptyList() },
            page = { id, _, shuffle -> played += if (shuffle) "$id mixed" else id; true },
            shuffled = { songs, _ -> played += songs.map { it.title + " mixed" }; true },
        )
        assertTrue(requests.play(PlaylistTile.FAVOURITES, "Favourites", onlinePage = false))
        assertTrue(requests.play("playlist:1", "Mine", onlinePage = false))
        assertTrue("a pinned list of OneMusic's own", requests.play(SmartList.MOST_PLAYED.key, "Most played", onlinePage = false))
        assertTrue(requests.play("VLabc", "Road trip", onlinePage = true))
        assertEquals(listOf("T3", "T2", "T1", "VLabc"), played)
        played.clear()
        assertTrue(requests.play("playlist:1", "Mine", onlinePage = false, shuffle = true))
        assertTrue(requests.play("VLabc", "Road trip", onlinePage = true, shuffle = true))
        assertEquals(listOf("T2 mixed", "VLabc mixed"), played)
        assertFalse("nothing in it", requests.play(SmartList.RECENTLY_ADDED.key, "Recently added", onlinePage = false))
        assertFalse("gone since", requests.play("playlist:2", "Gone", onlinePage = false))
    }

    @Test
    fun aSharedSongPlaysOrSaysItCannot() = runBlocking {
        val played = ArrayList<String>()
        val requests = MusicRequests(
            app = ApplicationProvider.getApplicationContext(), library = { LibraryState.Loading }, playlists = { emptyList() }, online = { emptyList() },
            play = { songs, _ -> played += songs.map { it.title }; true }, resume = {},
            song = { id -> if (id == "dQw4w9WgXcQ") Song(id, "Shared", "Someone", null) else null },
        )
        assertTrue(requests.playShared("dQw4w9WgXcQ"))
        assertFalse(requests.playShared("gone4567890"))
        assertEquals(listOf("Shared"), played)
    }

    @Test
    fun `playlist files are told from songs`() {
        fun uri(text: String) = android.net.Uri.parse(text)
        assertTrue(OpenMusicActivity.isPlaylist("audio/x-mpegurl", uri("content://a/1")))
        assertTrue(OpenMusicActivity.isPlaylist(null, uri("file:///sdcard/Road.M3U8")))
        assertFalse(OpenMusicActivity.isPlaylist("audio/mpeg", uri("content://a/song.mp3")))
    }

    @Test
    fun `an imported playlist never takes another's name`() {
        assertEquals("Road", PlaylistTransfer.freeName("Road", listOf("Gym")))
        assertEquals("Road (3)", PlaylistTransfer.freeName("Road", listOf("Road", "Road (2)")))
    }

    @Test
    fun `a song not on this phone is kept by what the file says of it`() {
        val kept = PlaylistTransfer.absent(PlaylistFile.Entry(path = "/x/Some song.mp3"))!!
        assertEquals("Some song", kept.title)
        assertEquals("/x/Some song.mp3", kept.localPath)
        assertNull(PlaylistTransfer.absent(PlaylistFile.Entry(artist = "Only an artist")))
    }
}
