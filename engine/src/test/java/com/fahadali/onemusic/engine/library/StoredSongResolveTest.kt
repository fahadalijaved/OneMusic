package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoredSongResolveTest {

    private fun song(id: Long, title: String = "Song $id", artist: String = "Artist", length: String = "3:00", folder: String = "Music") = Song(
        videoId = "content://media/external/audio/media/$id",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationText = length,
        localUri = "content://media/external/audio/media/$id",
        localPath = "/storage/emulated/0/$folder/$title.mp3",
        localId = id,
    )

    private fun ready(vararg songs: Song) =
        LibraryState.Ready(songs.toList(), emptyList(), emptyList(), emptyList(), revision = 1, fromCache = false)

    @Test
    fun keptSongsKeepTheirLastingFieldsOnly() {
        val playing = song(7).copy(queueEntryId = "q1", playbackSource = "Tracks", trackNumber = 4, year = 1999)
        val stored = StoredSong.of(playing)
        assertEquals("7", stored.id)
        assertEquals("content://media/external/audio/media/7", stored.key)
        assertEquals(180_000L, stored.durationMs)
        assertEquals(4, stored.track)
        val back = stored.toSong("Unknown artist")
        assertEquals(playing.videoId, back.videoId)
        assertNull(back.queueEntryId)
        assertNull(back.playbackSource)
        assertEquals(7L, back.localId)
        assertEquals("3:00", back.durationText)
    }

    @Test
    fun foundByUriFirst() {
        val library = ready(song(1), song(2))
        assertEquals(song(2), library.resolve(StoredSong.of(song(2))))
    }

    @Test
    fun foundByPathAfterMediaStoreRenumbered() {
        val before = song(1, title = "Blue")
        val after = song(901, title = "Blue")
        assertEquals(after, ready(after).resolve(StoredSong.of(before)))
    }

    @Test
    fun foundByTitleArtistAndLengthAfterTheFileMoved() {
        val before = song(1, title = "Blue", artist = "Joni", length = "3:00", folder = "Old")
        val moved = song(55, title = "blue", artist = "JONI", length = "3:01", folder = "New")
        assertEquals(moved, ready(moved).resolve(StoredSong.of(before)))
        // Another recording of the same title (a live take, much longer) is not it.
        val live = song(56, title = "Blue", artist = "Joni", length = "6:10", folder = "New")
        assertNull(ready(live).resolve(StoredSong.of(before)))
        // Nor is another artist's song of that name.
        val cover = song(57, title = "Blue", artist = "Someone", length = "3:00", folder = "New")
        assertNull(ready(cover).resolve(StoredSong.of(before)))
    }

    @Test
    fun missingSongsAreNotFound() {
        assertNull(ready(song(1)).resolve(StoredSong.of(song(2, title = "Gone"))))
    }

    @Test
    fun aReusedIdNamingAnotherSongIsNotIt() {
        // A backup from another phone, or a MediaStore rebuild: row 1 now holds a different file.
        val kept = song(1, title = "Blue", artist = "Joni", folder = "Old")
        val other = song(1, title = "Kids", artist = "MGMT", length = "5:02", folder = "Other")
        assertNull(ready(other).resolve(StoredSong.of(kept)))
        // The kept song, found under its new id by title and artist, wins over the URI hit.
        val renumbered = song(77, title = "Blue", artist = "Joni", folder = "New")
        assertEquals(renumbered, ready(other, renumbered).resolve(StoredSong.of(kept)))
        // Same file, same path, re-tagged: still it.
        val retagged = song(1, title = "Blue (Remastered)", artist = "Joni", folder = "Old").copy(localPath = kept.localPath)
        assertEquals(retagged, ready(retagged).resolve(StoredSong.of(kept)))
    }

    @Test
    fun listenedIdsAreCheckedAgainstTheirTitle() {
        val other = song(1, title = "Kids", artist = "MGMT")
        val blue = song(77, title = "Blue", artist = "Joni")
        val library = ready(other, blue)
        assertEquals(blue, library.resolveListened(other.videoId, "Blue", "Joni"))
        assertEquals(other, library.resolveListened(other.videoId, "kids", "MGMT"))
        assertEquals(other, library.resolveListened(other.videoId, "", ""))
        assertNull(library.resolveListened(other.videoId, "Gone", "Nobody"))
    }
}
