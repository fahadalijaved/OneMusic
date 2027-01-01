package com.fahadali.onemusic.screens

import android.app.Activity
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.viewpager2.widget.ViewPager2
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.ManageTabsActivity
import com.fahadali.onemusic.ui.shell.TabPagerAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** The shell's screens, shared by the phone, dark and unfolded picture classes. */
object ShellScreens {

    /** Tabs stored as the user could set them in Manage tabs: Tracks first, Folders and YouTube Music turned off. */
    fun seedArranged() {
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = listOf("tracks", "albums", "artists", "favorites", "playlists", "folders", "youtube_music")
        settings[Keys.HIDDEN_TABS] = listOf("folders", "youtube_music")
    }

    /** Android was asked for the music permission before and refused it for good: it shows no prompt any more. */
    fun seedMusicRefused() {
        Screens.app().graph.device[DeviceKeys.MUSIC_ACCESS.refusedForGood] = true
    }

    /** The main screen on [tab]; without [musicAccess] the phone's music may not be read. */
    fun main(name: String, tab: MainTab, seed: () -> Unit = {}, musicAccess: Boolean = true) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare(musicAccess = musicAccess)
        // The YouTube Music tab is a page of the pager: made-up shelves, signed out, never the network.
        OnlineFakes.install()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(tab)
                Screens.settle(1200)
                assertEquals(tab, a.currentTab)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    /**
     * The main screen on [tab] with its list scrolled down by [by] of its height: the toolbar and the tab row stay where they were, the list
     * passes under the tab row.
     */
    fun scrolled(name: String, tab: MainTab, seed: () -> Unit = {}, by: Float = 1.2f) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        OnlineFakes.install()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(tab)
                // A second set of shelves replaces the initial YouTube Music placeholders.
                if (tab == MainTab.YOUTUBE_MUSIC) Screens.settle(1200)
                val list = scrollableList(a, tab)
                list.scrollBy(0, (list.height * by).toInt())
                Screens.settle(800)
                assertTrue("the list scrolled", list.computeVerticalScrollOffset() > 0)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    /** Wait for the page to resume and its asynchronous rows to be laid out before sending a scroll. */
    fun scrollableList(activity: MainActivity, tab: MainTab): RecyclerView {
        val tag = TabPagerAdapter.fragmentTag(tab)
        fun ready() = activity.supportFragmentManager.findFragmentByTag(tag)
            ?.takeIf { it.isResumed }?.view?.let(::lists)
            ?.firstOrNull { it.isShown && it.height > 0 && it.canScrollVertically(1) }
        assertTrue("a scrollable list on $tab", Screens.settleUntil { ready() != null })
        return requireNotNull(ready())
    }

    private fun lists(v: View): List<RecyclerView> = when {
        v is RecyclerView && v.layoutManager?.canScrollVertically() == true -> listOf(v)
        v is ViewGroup -> (0 until v.childCount).flatMap { lists(v.getChildAt(it)) }
        else -> emptyList()
    }

    /**
     * The main screen on [tab] with the pages dragged half way to the next tab and held there: the tab row half way through the
     * cross-over (two labels at the middle size and colour). [rtl]: the window right to left, as an RTL locale lays it out (Robolectric
     * leaves out the ldrtl qualifier).
     */
    fun midSwipe(name: String, tab: MainTab, rtl: Boolean = false) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        OnlineFakes.install()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                if (rtl) a.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(tab)
                Screens.settle(1200)
                val pager = a.findViewById<ViewPager2>(R.id.tab_pager)
                assertTrue(pager.beginFakeDrag())
                pager.fakeDragBy((if (rtl) 1 else -1) * pager.width / 2f)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
                pager.endFakeDrag()
            }
        }
    }

    fun <A : Activity> page(name: String, intent: Intent, seed: () -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<A>(intent).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1500)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    fun manageTabs(name: String, seed: () -> Unit = {}) =
        page<ManageTabsActivity>(name, Intent(Screens.app(), ManageTabsActivity::class.java), seed)
}
