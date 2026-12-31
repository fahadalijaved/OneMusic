package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredSongOnlineTest {

    private val track = Song(
        videoId = "dQw4w9WgXcQ",
        title = "Track",
        artist = "Band",
        thumbnailUrl = "https://lh3.example.test/cover=w544",
        durationText = "3:33",
    )

    private val file = Song(
        videoId = "content://media/external/audio/media/3",
        title = "File",
        artist = "Me",
        thumbnailUrl = null,
        localUri = "content://media/external/audio/media/3",
        localId = 3,
    )

    private val empty = LibraryState.Ready(listOf(file), emptyList(), emptyList(), emptyList(), revision = 1, fromCache = false)

    @Test
    fun aTrackIsKeptWithItsCover() {
        val stored = StoredSong.of(track)
        assertEquals("dQw4w9WgXcQ", stored.id)
        assertEquals("dQw4w9WgXcQ", stored.key)
        assertTrue(stored.isOnline)
        assertEquals(track.thumbnailUrl, stored.artworkUrl)
        assertEquals(track.storeKey, stored.key)
    }

    @Test
    fun aFileKeepsNoCoverUrl() {
        val stored = StoredSong.of(file)
        assertFalse(stored.isOnline)
        assertNull(stored.artworkUrl)
    }

    @Test
    fun aTrackIsItselfInAnyList() {
        val back = empty.resolve(StoredSong.of(track))!!
        assertEquals(track.videoId, back.videoId)
        assertEquals(track.title, back.title)
        assertEquals(track.thumbnailUrl, back.thumbnailUrl)
        assertNull(back.localUri)
        assertTrue(back.isOnline())
    }

    @Test
    fun aFileWrittenBeforeCoversReadsAsItWas() {
        val old = """{"id":"7","uri":"content://media/external/audio/media/7","title":"Old","artist":"A","durationMs":1000}"""
        val stored = Json.decodeFromString(StoredSong.serializer(), old)
        assertEquals("Old", stored.title)
        assertNull(stored.artworkUrl)
        assertFalse(stored.isOnline)
        val oldTrack = """{"id":"dQw4w9WgXcQ","title":"Track"}"""
        assertTrue(Json.decodeFromString(StoredSong.serializer(), oldTrack).isOnline)
    }

    @Test
    fun aTracksListeningEntryIsTheTrackItself() {
        val song = empty.resolveListened("dQw4w9WgXcQ", "Track", "Band", "Album", "https://cover")!!
        assertEquals("dQw4w9WgXcQ", song.videoId)
        assertEquals(listOf("Track", "Band", "Album", "https://cover"), listOf(song.title, song.artist, song.albumName, song.thumbnailUrl))
        assertNull(song.localUri)
        assertNull("an entry that never had a title can't be shown", empty.resolveListened("dQw4w9WgXcQ", "", ""))
    }
}
