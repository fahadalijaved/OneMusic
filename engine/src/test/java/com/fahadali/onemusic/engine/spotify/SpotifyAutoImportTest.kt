package com.fahadali.onemusic.engine.spotify

import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpotifyAutoImportTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy { PlaylistStore(folder.root.resolve(PlaylistStore.FILE_NAME), scope) }
    private val list = SpotifyPlaylist("liked", "Liked Songs", listOf(Target("Blue Light", "Example")), false, 0)
    private val song = Song("example0001", "Blue Light", "Example", null)

    @After fun tearDown() = scope.cancel()

    @Test fun repeatsAreAddOnlyAndTheSameRecordingIsSearchedOnce() = runBlocking {
        var searches = 0
        val importer = SpotifyAutoImport(store) { searches++; listOf(song) }
        assertTrue(importer.import(list) { _, _ -> })
        val other = list.copy(id = "A".repeat(22), title = "Other", tracks = list.tracks + list.tracks)
        assertTrue(importer.import(other) { _, _ -> })
        assertEquals(1, searches)
        assertEquals(2, importer.added)
        assertEquals(2, store.load().size)
        val repeat = SpotifyAutoImport(store) { error("Already matched") }
        assertTrue(repeat.import(list) { _, _ -> })
        assertEquals(0, repeat.added)
    }

    @Test fun approximateTitlesOtherArtistsAndRemixesNeedReview() = runBlocking {
        val importer = SpotifyAutoImport(store) {
            listOf(song.copy(title = "Blue Light Again"), song.copy(artist = "Unrelated"), song.copy(title = "Blue Light (Remix)"))
        }
        assertTrue(importer.import(list) { _, _ -> })
        assertTrue(store.load().isEmpty())
        assertEquals(list.tracks, importer.review.single().tracks)
        assertEquals(1, importer.unmatched)
    }

    @Test fun runsPastThePreviewLimitAndSavesInOrder() = runBlocking {
        val all = (1..64).map { Target("Song number $it", "Example") }
        val importer = SpotifyAutoImport(store) { query ->
            val number = Regex("[0-9]+").find(query)!!.value
            listOf(song.copy(videoId = number.padStart(11, '0'), title = "Song number $number"))
        }
        assertTrue(importer.import(list.copy(tracks = all)) { _, _ -> })
        assertEquals(all.map { it.title }, store.load().single().entries.map { it.song.title })
    }

    @Test fun concurrentLocalEditsWin() = runBlocking {
        store.importSpotify(list.id, list.title, null, listOf(song.copy(title = "Earlier", videoId = "example0000")))
        val importer = SpotifyAutoImport(store) {
            store.rename(store.load().single().id, "Edited")
            listOf(song)
        }
        assertFalse(importer.import(list) { _, _ -> })
        assertEquals("Edited", store.load().single().title)
        assertEquals("Earlier", store.load().single().entries.single().song.title)
    }
}
