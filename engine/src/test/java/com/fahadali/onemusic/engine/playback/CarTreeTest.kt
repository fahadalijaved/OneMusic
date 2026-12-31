package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarTreeTest {

    private val songs = List(5) { Song(videoId = "id$it", title = "Song $it", artist = "Artist", thumbnailUrl = null) }
    private val tree = CarTree(object : CarLibrary {
        override suspend fun folders(id: String) = when (id) {
            "" -> listOf(CarLibrary.Folder("favourites", "Favourites"), CarLibrary.Folder("playlists", "Playlists"))
            "playlists" -> listOf(CarLibrary.Folder("list#1", "Drive", "5 songs"))
            else -> emptyList()
        }

        override suspend fun songs(id: String) = if (id == "favourites" || id == "list#1") songs else emptyList()
    })

    @Test
    fun theRootHasItsFoldersAndAFolderItsSongs() = runTest {
        val root = tree.children(SessionCallback.ROOT_ID, 0, Int.MAX_VALUE)
        assertEquals(listOf("Favourites", "Playlists"), root.map { it.mediaMetadata.title.toString() })
        assertTrue(root.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })
        val playlists = tree.children(root[1].mediaId, 0, Int.MAX_VALUE)
        assertEquals("5 songs", playlists.single().mediaMetadata.subtitle.toString())
        val inside = tree.children(playlists.single().mediaId, 0, Int.MAX_VALUE)
        assertEquals(5, inside.size)
        assertTrue(inside.all { it.mediaMetadata.isPlayable == true })
    }

    @Test
    fun aSongPlaysItsFolderFromWhereItStands() = runTest {
        val folder = tree.children(SessionCallback.ROOT_ID, 0, 50)[1].mediaId
        val list = tree.children(folder, 0, 50).single().mediaId
        val (all, at) = tree.context(tree.children(list, 0, 50)[3].mediaId)!!
        assertEquals(songs, all)
        assertEquals(3, at)
        assertNull(tree.context("content://media/1"))
        assertNull(tree.context("car:favourites#99"))
    }

    @Test
    fun pagesFollowOneAnother() = runTest {
        val id = tree.children(SessionCallback.ROOT_ID, 0, 50)[0].mediaId
        assertEquals(listOf("Song 2", "Song 3"), tree.children(id, 1, 2).map { it.mediaMetadata.title.toString() })
    }
}
