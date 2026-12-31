package com.fahadali.onemusic.engine.youtube.releases

import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** What counts as a new release of a followed artist, and that nothing is told twice. */
class NewReleasesTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file: File = Files.createTempDirectory("releases").resolve("r.json").toFile()
    private var today = LocalDate.of(2026, 6, 10)
    private val pages = HashMap<String, ArtistPage?>()
    private val asked = ArrayList<String>()

    @After
    fun tearDown() = scope.cancel()

    private fun releases() = NewReleases(
        file, scope, page = { asked += it; pages[it] }, clock = { today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }, zone = { ZoneOffset.UTC }, gapMs = 0,
    )

    private fun page(name: String, vararg items: Pair<String, String>) = ArtistPage(
        songs = emptyList(), moreSongsBrowseId = null, name = name,
        sections = listOf(HomeShelf("Albums", items.map { (id, line) -> ShelfItem("Title $id", line, null, null, id) })),
    )

    private suspend fun NewReleases.titles(vararg ids: String): List<String> {
        val all = ArrayList<Release>()
        check(ids.associateWith { it }) { all += it }
        return all.map { "${it.artist}: ${it.title}" }
    }

    @Test
    fun onlyWhatCameSinceTheLastLookAndIsOfThisYearIsNew() = runBlocking {
        val watch = releases()
        pages["UC1"] = page("Ada", "MPREb_a" to "Album • 2026", "VLPL1" to "Playlist")
        assertEquals("the first look only remembers", emptyList<String>(), watch.titles("UC1"))
        pages["UC1"] = page("Ada", "MPREb_b" to "Single • 2026", "MPREb_old" to "2011", "MPREb_c" to "EP", "MPREb_a" to "Album • 2026", "VLPL2" to "2026")
        assertEquals("not an old album moved in, nor one without a year, nor a playlist", listOf("Ada: Title MPREb_b"), watch.titles("UC1"))
        assertEquals("told once", emptyList<String>(), watch.titles("UC1"))
        assertEquals("also after a restart", listOf("MPREb_b"), releases().found().map { it.id })
    }

    @Test
    fun aReleaseOfTwoFollowedArtistsIsToldOnceAndNumbersOfAnyScriptAreRead() = runBlocking {
        val watch = releases()
        for (id in listOf("UC1", "UC2")) pages[id] = page(id)
        watch.titles("UC1", "UC2")
        for (id in listOf("UC1", "UC2")) pages[id] = page(id, "MPREb_x" to "سنگل • ۲۰۲۶")
        assertEquals(1, watch.titles("UC1", "UC2").size)
    }

    @Test
    fun inJanuaryTheLastYearStillCounts() = runBlocking {
        val watch = releases()
        pages["UC1"] = page("Ada")
        watch.titles("UC1")
        today = LocalDate.of(2027, 1, 2)
        pages["UC1"] = page("Ada", "MPREb_n" to "Single • 2026")
        assertEquals(1, watch.titles("UC1").size)
        today = LocalDate.of(2027, 2, 2)
        pages["UC1"] = page("Ada", "MPREb_m" to "Single • 2026")
        assertEquals(0, watch.titles("UC1").size)
    }

    @Test
    fun artistsMissingFromAnUnsureListAreNotForgotten() = runBlocking {
        val watch = releases()
        for (id in listOf("UC1", "UC2")) pages[id] = page(id)
        watch.titles("UC1", "UC2")
        // The account's library did not come: only one of the two is known to be followed.
        watch.check(mapOf("UC1" to "UC1"), whole = false) { }
        pages["UC2"] = page("UC2", "MPREb_n" to "Album • 2026")
        assertEquals(1, watch.titles("UC1", "UC2").size)
    }

    @Test
    fun pagesThatNeverComeDoNotHoldUpTheOthers() = runBlocking {
        val watch = releases()
        for (id in listOf("UC7", "UC8")) pages[id] = page(id)
        val ids = arrayOf("gone1", "gone2", "gone3", "UC7", "UC8")
        watch.titles(*ids)
        assertEquals(listOf("gone1", "gone2", "gone3"), asked)
        asked.clear()
        watch.titles(*ids)
        assertEquals("the others are first now", listOf("UC7", "UC8"), asked.take(2))
        // One that answers for the first time only then is remembered, not told.
        pages["gone1"] = page("gone1", "MPREb_g" to "Album • 2026")
        assertEquals(emptyList<String>(), watch.titles("gone1"))
    }

    @Test
    fun withoutAnswersItStopsAndTheLongestWaitingComeFirstNextTime() = runBlocking {
        val watch = releases()
        val ids = (1..6).map { "UC$it" }.toTypedArray()
        watch.titles(*ids)
        assertEquals("three without an answer are enough", listOf("UC1", "UC2", "UC3"), asked)
        asked.clear()
        for (id in ids.take(3)) pages[id] = page(id)
        watch.titles(*ids.take(3).toTypedArray())
        asked.clear()
        for (id in ids) pages[id] = page(id)
        watch.titles(*ids)
        assertEquals(listOf("UC4", "UC5", "UC6"), asked.take(3))
    }
}
