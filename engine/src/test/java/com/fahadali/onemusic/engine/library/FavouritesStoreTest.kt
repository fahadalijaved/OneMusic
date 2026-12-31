package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FavouritesStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var now = 1L
    private val file get() = File(folder.root, FavouritesStore.FILE_NAME)

    @After
    fun tearDown() = scope.cancel()

    private fun store() = FavouritesStore(file, scope, clock = { now++ })

    private fun song(id: String) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = id,
        artist = "A",
        thumbnailUrl = null,
        localUri = "content://media/external/audio/media/$id",
    )

    private suspend fun FavouritesStore.titles() = load().map { it.song.title }

    @Test
    fun toggleAddsNewestFirstAndTakesOut() = runBlocking {
        val store = store()
        assertEquals(true, store.toggle(song("a")))
        assertEquals(true, store.toggle(song("b")))
        assertEquals(listOf("b", "a"), store.titles())
        assertEquals(false, store.toggle(song("a")))
        assertEquals(listOf("b"), store.titles())
        // The keys follow the file a moment later, so wait for the final set, not for any one-key set ({a} comes first).
        store.ids.first { it == setOf(song("b").storeKey) }
        assertTrue(store.isFavourite(song("b")))
        assertFalse(store.isFavourite(song("a")))
    }

    @Test
    fun removeThenRestorePutsThemBackInPlace() = runBlocking {
        val store = store()
        listOf("a", "b", "c", "d").forEach { store.toggle(song(it)) }
        assertEquals(listOf("d", "c", "b", "a"), store.titles())
        val removed = store.remove(listOf(song("c").storeKey, song("a").storeKey))
        assertEquals(listOf("d", "b"), store.titles())
        store.restore(removed)
        assertEquals(listOf("d", "c", "b", "a"), store.titles())
    }

    @Test
    fun addingSeveralSkipsThoseThere() = runBlocking {
        val store = store()
        store.toggle(song("a"))
        assertEquals(2, store.add(listOf(song("b"), song("a"), song("c"))))
        assertEquals(listOf("b", "c", "a"), store.titles())
    }

    @Test
    fun favouritesSurviveANewStore() = runBlocking {
        val store = store()
        store.toggle(song("a"))
        store.toggle(song("b"))
        assertTrue(store.flush())
        assertEquals(listOf("b", "a"), store().titles())
    }

    @Test
    fun favouritesFollowTheirSongsToNewUris() = runBlocking {
        val store = store()
        store.toggle(song("a"))
        store.toggle(song("b"))
        store.toggle(song("c"))
        // MediaStore renumbered: "a" is now 901 (found by title), "c" is gone; "b" also kept again under its new id 902.
        val a = song("901").copy(title = "a")
        val b = song("902").copy(title = "b")
        store.toggle(b)
        val library = LibraryState.Ready(listOf(a, b), emptyList(), emptyList(), emptyList(), revision = 1, fromCache = false)
        assertTrue(store.follow(library))
        assertEquals(listOf(b.storeKey, song("c").storeKey, a.storeKey), store.load().map { it.key })
        store.ids.first { it == setOf(a.storeKey, b.storeKey, song("c").storeKey) }
        assertTrue(store.isFavourite(a))
        assertFalse("nothing more to follow", store.follow(library))
    }
}
