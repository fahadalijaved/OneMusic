package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class PlaylistStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var now = 1_000L
    private val file get() = File(folder.root, PlaylistStore.FILE_NAME)

    @After
    fun tearDown() = scope.cancel()

    private fun store() = PlaylistStore(file, scope, clock = { now }, random = Random(7))

    private fun song(id: String) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = id,
        artist = "A",
        thumbnailUrl = null,
        localUri = "content://media/external/audio/media/$id",
        localId = id.hashCode().toLong(),
    )

    private suspend fun PlaylistStore.titles(id: String) = get(id)!!.entries.map { it.song.title }

    @Test
    fun createRenameDeleteAndRestore() = runBlocking {
        val store = store()
        val first = store.create("  Road trip  ")!!
        now = 2_000L
        val second = store.create("Gym", listOf(song("a")))!!
        assertTrue(first.startsWith(PlaylistStore.ID_PREFIX))
        assertNotEquals(first, second)
        // The newest is first in the custom order.
        assertEquals(listOf("Gym", "Road trip"), store.load().map { it.title })
        assertNull(store.create("   "))

        now = 3_000L
        assertTrue(store.rename(first, "Long drive"))
        assertEquals(3_000L, store.get(first)!!.modified)
        assertEquals(1_000L, store.get(first)!!.created)

        val removed = store.delete(listOf(second))
        assertEquals(listOf("Long drive"), store.load().map { it.title })
        store.restore(removed)
        assertEquals(listOf("Gym", "Long drive"), store.load().map { it.title })
        assertEquals(listOf("a"), store.titles(second))
    }

    @Test
    fun aSavedPlaylistKeepsItsOwnCoverAndOlderFilesHaveNone() = runBlocking {
        val first = store()
        val id = first.create("Saved", listOf(song("a")), source = "VLPLabc", cover = "https://yt3.googleusercontent.com/c")!!
        assertTrue(first.flush())
        assertEquals("https://yt3.googleusercontent.com/c", store().get(id)!!.cover)
        file.writeText(file.readText().replace(Regex(""","cover":"[^"]*""""), ""))
        assertEquals(listOf("VLPLabc", null), store().get(id)!!.let { listOf(it.source, it.cover) })
    }

    @Test
    fun addCountsSongsAlreadyThereUnlessDuplicatesAreAllowed() = runBlocking {
        val store = store()
        val id = store.create("Mix", listOf(song("a")))!!
        now = 5_000L
        assertEquals(AddResult(added = 2, alreadyThere = 1), store.add(id, listOf(song("a"), song("b"), song("c"))))
        assertEquals(listOf("a", "b", "c"), store.titles(id))
        assertEquals(5_000L, store.get(id)!!.modified)
        // The same song twice in one add is one song.
        assertEquals(AddResult(added = 1, alreadyThere = 1), store.add(id, listOf(song("d"), song("d"))))
        assertEquals(AddResult(added = 2, alreadyThere = 0), store.add(id, listOf(song("a"), song("a")), allowDuplicates = true))
        assertEquals(listOf("a", "b", "c", "d", "a", "a"), store.titles(id))
        val entryIds = store.get(id)!!.entries.map { it.entryId }
        assertEquals(entryIds.size, entryIds.toSet().size)
        assertTrue(entryIds.all { it.length == PlaylistStore.ENTRY_ID_LENGTH })
        assertEquals(AddResult(0, 0), store.add("pl_missing", listOf(song("a"))))
    }

    @Test
    fun removingThePickedEntryKeepsTheRestInOrder() = runBlocking {
        val store = store()
        val id = store.create("P", listOf(song("a"), song("b"), song("c")))!!
        val b = store.get(id)!!.entries[1].entryId
        val removed = store.removeEntries(id, listOf(b))
        assertEquals(listOf("a", "c"), store.titles(id))
        store.restoreEntries(id, removed)
        assertEquals(listOf("a", "b", "c"), store.titles(id))
    }

    @Test
    fun aSongHeldTwiceLosesOneCopy() = runBlocking {
        val store = store()
        val id = store.create("P")!!
        store.add(id, listOf(song("a"), song("b"), song("a")), allowDuplicates = true)
        assertTrue(store.removeSong(id, song("a")))
        assertEquals(listOf("b", "a"), store.titles(id))
    }

    @Test
    fun aSongNotOnThePlaylistChangesNothing() = runBlocking {
        val store = store()
        val id = store.create("P", listOf(song("a"), song("b")))!!
        val modified = store.get(id)!!.modified
        now = 9_000L
        assertEquals(false, store.removeSong(id, song("z")))
        assertTrue(store.removeEntries(id, listOf("nothere")).isEmpty())
        assertEquals(listOf("a", "b"), store.titles(id))
        assertEquals(modified, store.get(id)!!.modified)
    }

    @Test
    fun moveAndReplaceOrderAreKeptAcrossANewStore() = runBlocking {
        val store = store()
        val id = store.create("P", listOf(song("a"), song("b"), song("c"), song("d")))!!
        assertTrue(store.move(id, 0, 2))
        assertEquals(listOf("b", "c", "a", "d"), store.titles(id))
        val entries = store.get(id)!!.entries.associate { it.song.title to it.entryId }
        // Entries the order leaves out follow in their own order; unknown ids are passed over.
        store.replaceOrder(id, listOf(entries.getValue("d"), "gone", entries.getValue("b")))
        assertEquals(listOf("d", "b", "c", "a"), store.titles(id))
        assertTrue(store.flush())
        assertEquals(listOf("d", "b", "c", "a"), store().titles(id))
    }

    @Test
    fun playlistsReorderForTheCustomSort() = runBlocking {
        val store = store()
        val a = store.create("A")!!
        val b = store.create("B")!!
        val c = store.create("C")!!
        store.reorder(listOf(a, c))
        assertEquals(listOf(a, c, b), store.load().map { it.id })
    }

    @Test
    fun newPlaylistsAreNumbered() {
        assertEquals("Playlist 1", PlaylistStore.nextDefaultName(emptyList(), "Playlist"))
        assertEquals("Playlist 3", PlaylistStore.nextDefaultName(listOf("Playlist 1", "Playlist 2", "Gym"), "Playlist"))
        assertEquals("Playlist 2", PlaylistStore.nextDefaultName(listOf("Playlist 1", "Playlist 3"), "Playlist"))
    }

    @Test
    fun entriesFollowTheirSongsWithoutTouchingTheModifiedTime() = runBlocking {
        val store = store()
        val id = store.create("Mix", listOf(song("a"), song("b")))!!
        now = 5_000L
        val moved = song("901").copy(title = "a")
        val library = LibraryState.Ready(listOf(moved, song("b")), emptyList(), emptyList(), emptyList(), revision = 1, fromCache = false)
        assertTrue(store.follow(library))
        assertEquals(listOf(moved.storeKey, song("b").storeKey), store.get(id)!!.entries.map { it.song.key })
        assertEquals(1_000L, store.get(id)!!.modified)
        // Adding the moved song again now counts it as already there.
        assertEquals(AddResult(0, 1), store.add(id, listOf(moved)))
    }

    @Test
    fun spotifyRefreshPreservesEditsAndRejectsStalePreviews() = runBlocking {
        val db = store()
        val key = "AbCdEFghiJKlmno0123456"
        assertEquals(2, db.importSpotify(key, "Trip", null, listOf(song("a"), song("a"), song("b"))))
        val before = db.load().single()
        assertNull(db.importSpotify(key, "Trip", null, listOf(song("c"))))
        db.rename(before.id, "Local title")
        assertNull(db.importSpotify(key, "Trip", before, listOf(song("c"))))
        val edited = db.load().single()
        assertEquals(1, db.importSpotify(key, "Trip", edited, listOf(song("b"), song("c"))))
        assertTrue(db.flush())
        val restored = store().load().single()
        assertEquals(key, restored.spotifyId)
        assertEquals("Local title", restored.title)
        assertEquals(listOf("a", "b", "c"), restored.entries.map { it.song.title })
        assertEquals(edited.entries, restored.entries.take(2))
        assertEquals(0, db.importSpotify(key, "Trip", restored, listOf(song("a"))))
        db.delete(listOf(before.id))
        assertNull(db.importSpotify(key, "Trip", restored, listOf(song("d"))))
    }
}
