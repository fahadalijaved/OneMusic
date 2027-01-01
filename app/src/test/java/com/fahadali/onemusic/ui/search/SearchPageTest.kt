package com.fahadali.onemusic.ui.search

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the search page looks like offline: one line when there is nothing, words alone for the recent searches, an arrow to the rest of a kind. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SearchPageTest {

    private fun search(query: String = "", seed: () -> Unit = {}, test: (MainActivity) -> Unit) {
        Screens.prepare()
        OnlineFakes.install(offline = true)
        LibraryScreens.seedSongs(many = true)
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(800)
                a.startSearch()
                Screens.settle(800)
                if (query.isNotEmpty()) {
                    a.showQuery(query)
                    Screens.settle(1500)
                }
                test(a)
            }
        }
    }

    private fun MainActivity.host(): View = findViewById(R.id.search_host)
    private fun MainActivity.list(): RecyclerView = host().findViewById(R.id.library_list)
    private fun View.windowTop() = IntArray(2).also(::getLocationInWindow)[1]

    @Test
    fun nothingFoundIsOneLineALittleOverTheMiddle() = search("qqqqzzzz") { a ->
        val line = a.host().findViewById<TextView>(R.id.search_line)
        assertTrue(line.isShown)
        assertEquals("No results", line.text.toString())
        assertFalse("and no list", a.list().isShown)
        assertFalse(a.host().findViewById<View>(R.id.search_empty).isShown)
        val page = line.parent as View
        // The parent already fits above the player and search field.
        assertEquals(a.pageBottomRoom.value, (page.parent as View).paddingBottom)
        assertEquals(0.47f, (line.windowTop() - page.windowTop()) / (page.height - line.height).toFloat(), 0.02f)
        assertTrue("clear of the sides", line.width <= page.width * 0.75f + 1)
    }

    @Test
    fun aRecentSearchIsItsWordsAndARoundCross() = search(seed = {
        runBlocking {
            val history = Screens.app().graph.searchHistory
            history.load()
            history.recordQuery("harbour")
        }
    }) { a ->
        val row = (a.list().findViewById<View>(R.id.recent_title).parent as View).parent as ViewGroup
        assertFalse("no picture for words", row.findViewById<View>(R.id.recent_art_box).isShown)
        assertFalse(row.findViewById<View>(R.id.recent_subtitle).isShown)
        val dp = a.resources.displayMetrics.density
        assertEquals("a whole finger wide", 48 * dp, row.findViewById<View>(R.id.recent_remove).width.toFloat(), 1f)
        assertEquals("Clear all", a.list().findViewById<TextView>(R.id.section_action).text.toString())
        assertFalse(a.list().findViewById<View>(R.id.section_more).isShown)
    }

    @Test
    fun aKindWithMoreHasAnArrowToTheRest() {
        // Some letter that more than three of the songs have.
        val letters = LibraryScreens.manySongs().map { it.title.first().lowercase() }.groupingBy { it }.eachCount()
        search(letters.maxByOrNull { it.value }!!.key) { a ->
            val more = a.list().findViewById<View>(R.id.section_more)
            assertTrue(more.isShown)
            assertTrue(more.contentDescription.toString(), more.contentDescription.startsWith("See all"))
            assertFalse("no word beside it", (more.parent as View).findViewById<View>(R.id.section_action).isShown)
            more.performClick()
            Screens.settle(1200)
            assertFalse("every one of them", a.list().findViewById<View?>(R.id.section_more)?.isShown == true)
        }
    }
}
