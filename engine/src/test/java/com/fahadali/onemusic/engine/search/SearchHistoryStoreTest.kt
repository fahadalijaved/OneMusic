package com.fahadali.onemusic.engine.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SearchHistoryStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var now = 0L
    private var enabled = true
    private val file get() = File(folder.root, SearchHistoryStore.FILE_NAME)

    @After
    fun tearDown() = scope.cancel()

    private fun store() = SearchHistoryStore(file, scope, enabled = { enabled }, clock = { ++now })

    private suspend fun SearchHistoryStore.keys() = load().map { it.key }

    @Test
    fun aTrackEntryPlaysItsSong() {
        val entry = SearchEntry(SearchKind.TRACK, "content://media/external/audio/media/5", "Test Song", "Test Artist", "art")
        assertEquals(SearchTarget.Song("content://media/external/audio/media/5"), entry.target())
    }

    @Test
    fun pagesOpenAndWordsSearchAgainWithoutPlaying() {
        assertEquals(SearchTarget.Page("lib:album:x:y"), SearchEntry(SearchKind.ALBUM, "lib:album:x:y", "X").target())
        assertEquals(SearchTarget.Page("lib:artist:x"), SearchEntry(SearchKind.ARTIST, "lib:artist:x", "X").target())
        assertEquals(SearchTarget.Page("lib:folder:%2Fx"), SearchEntry(SearchKind.FOLDER, "lib:folder:%2Fx", "x").target())
        assertEquals(SearchTarget.Playlist("pl_1"), SearchEntry(SearchKind.PLAYLIST, "pl_1", "Gym").target())
        assertEquals(SearchTarget.Query("some search"), SearchEntry(SearchKind.QUERY, "some search", "some search").target())
    }

    @Test
    fun newestFirstWithRepeatsMovedUpWhateverTheirCase() = runBlocking {
        val store = store()
        store.recordQuery("queen")
        store.recordQuery("abba")
        store.recordQuery("  QUEEN ")
        assertEquals(listOf("QUEEN", "abba"), store.keys())
        // The same key of another kind is another entry.
        store.record(SearchEntry(SearchKind.ARTIST, "queen", "Queen"))
        assertEquals(3, store.load().size)
        assertFalse(store.recordQuery("   "))
    }

    @Test
    fun keepsTwentyAtMost() = runBlocking {
        val store = store()
        repeat(25) { store.recordQuery("q$it") }
        assertEquals(SearchHistoryStore.MAX_ENTRIES, store.load().size)
        assertEquals("q24", store.keys().first())
        assertEquals("q5", store.keys().last())
    }

    @Test
    fun switchedOffNothingNewIsKept() = runBlocking {
        val store = store()
        store.recordQuery("kept")
        enabled = false
        assertFalse(store.recordQuery("not kept"))
        assertEquals(listOf("kept"), store.keys())
    }

    @Test
    fun removeClearAndReload() = runBlocking {
        val store = store()
        store.recordQuery("a")
        store.recordQuery("b")
        store.recordQuery("c")
        store.remove(SearchKind.QUERY, "B")
        assertEquals(listOf("c", "a"), store.keys())
        assertTrue(store.flush())
        assertEquals(listOf("c", "a"), store().keys())
        store.clear()
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun anOnlinePageOpensByItsBrowseId() {
        assertEquals(SearchTarget.Online("MPREb_synthetic0001"), SearchEntry(SearchKind.BROWSE, "MPREb_synthetic0001", "First Album").target())
    }

    @Test
    fun aVersionOneFileReadsAsItWasAndAPageEntryIsKept() = runBlocking {
        file.writeText("""{"schemaVersion":1,"entries":[{"kind":"QUERY","key":"old","title":"old","at":1}]}""")
        val store = store()
        assertEquals(listOf("old"), store.keys())
        store.record(SearchEntry(SearchKind.BROWSE, "UC0000000000000000000001", "Synthetic Artist One", "Artist"))
        assertTrue(store.flush())
        assertTrue(file.readText().contains(""""schemaVersion":${SearchHistoryStore.SCHEMA_VERSION}"""))
        val reread = store().load()
        assertEquals(listOf(SearchKind.BROWSE, SearchKind.QUERY), reread.map { it.kind })
        assertEquals(2, SearchHistoryStore.SCHEMA_VERSION)
    }

    @Test
    fun aPageKeptAsATrackIsReadAsAPage() = runBlocking {
        file.writeText("""{"schemaVersion":1,"entries":[{"kind":"TRACK","key":"MPSPsyntheticShow0000000001","title":"A Show","at":1}]}""")
        assertEquals(SearchKind.BROWSE, store().load().single().kind)
    }
}
