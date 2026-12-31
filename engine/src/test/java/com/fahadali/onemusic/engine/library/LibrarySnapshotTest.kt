package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LibrarySnapshotTest {

    @get:Rule val folder = TemporaryFolder()

    private fun song(id: Long) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = "Song $id: \"quoted\"",
        artist = "Artist",
        thumbnailUrl = LocalTracks.artworkUri("content://media/external/audio/media/$id", 1_700_000_100L),
        durationText = "3:05",
        albumName = "Album",
        localUri = "content://media/external/audio/media/$id",
        localPath = "/storage/emulated/0/Music/$id.flac",
        localDateAddedSeconds = 1_700_000_000L + id,
        localDateModifiedSeconds = 1_700_000_100L,
        trackNumber = id.toInt(),
        localId = id,
        localAlbumId = 9L,
        albumArtist = "Band",
        year = 2001,
        genre = "Rock",
        composer = null,
        discNumber = 2,
        sizeBytes = 4_000_000L,
    )

    @Test
    fun songsComeBackAsTheyWent() {
        val file = File(folder.root, LibrarySnapshot.FILE_NAME)
        val songs = (1L..50L).map(::song)
        assertTrue(LibrarySnapshot.write(file, LibrarySnapshot.of(songs, "v1;external_primary=42", filterShortAudio = true)))
        val read = LibrarySnapshot.read(file)!!
        assertEquals(songs, read.toSongs())
        assertTrue(file.readText().contains("\"schemaVersion\":1"))
    }

    @Test
    fun onlyTheSameGenerationAndFilterAreCurrent() {
        val snapshot = LibrarySnapshot.of(listOf(song(1)), "v1;g=42", filterShortAudio = true)
        assertTrue(snapshot.isCurrent("v1;g=42", true))
        assertFalse(snapshot.isCurrent("v1;g=43", true))
        assertFalse(snapshot.isCurrent("v1;g=42", false))
        // Without a generation (before Android 11) MediaStore is always asked again.
        assertFalse(LibrarySnapshot.of(emptyList(), null, true).isCurrent(null, true))
    }

    @Test
    fun anUnreadableOrForeignSnapshotIsNone() {
        val file = File(folder.root, LibrarySnapshot.FILE_NAME)
        assertNull(LibrarySnapshot.read(file))
        file.writeText("{ broken")
        assertNull(LibrarySnapshot.read(file))
        file.writeText("""{"schemaVersion":7,"songs":[]}""")
        assertNull(LibrarySnapshot.read(file))
    }

    @Test
    fun aSongThatIsNotAFileIsLeftOut() {
        val notLocal = Song(videoId = "dQw4w9WgXcQ", title = "Online", artist = "A", thumbnailUrl = null)
        assertEquals(1, LibrarySnapshot.of(listOf(song(1), notLocal), null, true).songs.size)
    }
}
