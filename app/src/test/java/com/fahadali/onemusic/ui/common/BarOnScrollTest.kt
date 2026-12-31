package com.fahadali.onemusic.ui.common

import android.content.Intent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The floating bar, with the round search button beside it, goes while a list is scrolled far down, and comes back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class BarOnScrollTest {

    @Test
    fun itGoesAfterFourHundredAndComesBackOnTheWayUpOrAtRest() = goesAndComes(circled = true)

    @Test
    fun soItDoesWithSearchAtTheTop() = goesAndComes(circled = false)

    private fun goesAndComes(circled: Boolean) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1, many = true)
        Screens.app().graph.settings[Keys.SEARCH_AT_BOTTOM] = circled
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(MainTab.TRACKS)
                Screens.settle(1500)
                val list = a.supportFragmentManager.fragments.first { it.isResumed && it.view?.findViewById<View>(R.id.library_list) != null }
                    .requireView().findViewById<RecyclerView>(R.id.library_list)
                val bar = a.findViewById<View>(R.id.floating_bottom)
                val dp = a.resources.displayMetrics.density
                val circle = a.findViewById<View?>(R.id.search_circle)
                assertEquals(circled, circle != null)
                assertEquals(View.VISIBLE, bar.visibility)
                if (circle != null) assertEquals(View.VISIBLE, circle.visibility)
                list.smoothScrollBy(0, (2400 * dp).toInt(), null, 4000)
                Screens.settleUntil { bar.visibility == View.INVISIBLE }
                assertEquals("gone on the way down", View.INVISIBLE, bar.visibility)
                if (circle != null) assertEquals("both of them", View.INVISIBLE, circle.visibility)
                Screens.settleUntil { bar.visibility == View.VISIBLE }
                Screens.settle(500)
                assertEquals("back at rest", View.VISIBLE, bar.visibility)
                if (circle != null) assertEquals("both of them", View.VISIBLE to 1f, circle.visibility to circle.alpha)
            }
        }
    }

    /** The page is left while its list still runs: the bar must not stay away with it. */
    @Test
    fun itComesBackWithAListThatLeaves() {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1, many = true)
        Screens.app().graph.settings[Keys.SEARCH_AT_BOTTOM] = true
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(MainTab.TRACKS)
                Screens.settle(1500)
                val list = a.supportFragmentManager.fragments.first { it.isResumed && it.view?.findViewById<View>(R.id.library_list) != null }
                    .requireView().findViewById<RecyclerView>(R.id.library_list)
                val bar = a.findViewById<View>(R.id.floating_bottom)
                val circle = a.findViewById<View>(R.id.search_circle)
                list.smoothScrollBy(0, (2400 * a.resources.displayMetrics.density).toInt(), null, 4000)
                Screens.settleUntil { bar.visibility == View.INVISIBLE }
                assertEquals(View.INVISIBLE to View.INVISIBLE, bar.visibility to circle.visibility)
                (list.parent as android.view.ViewGroup).removeView(list)
                Screens.settle(1000)
                assertEquals(View.VISIBLE to View.VISIBLE, bar.visibility to circle.visibility)
            }
        }
    }
}
