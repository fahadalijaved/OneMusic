package com.fahadali.onemusic.ui.shell

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.DownloadsScreens
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.downloads.DownloadsFragment
import com.fahadali.onemusic.ui.downloads.DownloadsTabFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Downloads tab: off until turned on in Manage tabs (an install that had none gets it off, after Explore), with a
 * row of its own in the side menu, and once on it holds the Downloads page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class MainTabTest {

    @Test
    fun downloadsStartsOffAfterExplore() {
        assertFalse(MainTab.DOWNLOADS.visibleByDefault)
        assertEquals("downloads", MainTab.DOWNLOADS.id)
        assertEquals(R.string.downloads_title, MainTab.DOWNLOADS.labelRes)
        assertEquals(dev.oneuiproject.oneui.R.drawable.ic_oui_download, MainTab.DOWNLOADS.iconRes)
        assertFalse(TabArrangement.DEFAULT.isOn(MainTab.DOWNLOADS))
        // An arrangement stored before the tab existed: it joins after Explore, off.
        val stored = TabArrangement.resolve(listOf("youtube_music", "tracks", "explore", "albums"), emptyList())
        assertEquals(stored.order.indexOf(MainTab.EXPLORE) + 1, stored.order.indexOf(MainTab.DOWNLOADS))
        assertFalse(stored.isOn(MainTab.DOWNLOADS))
    }

    @Test
    fun turnedOnItHoldsTheDownloadsPage() {
        Screens.watchdog("main-tab-downloads")
        Screens.prepare()
        OnlineFakes.install()
        DownloadsScreens.install(DownloadsScreens.FakePort(DownloadSnapshot(loaded = true)))
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        settings[Keys.HIDDEN_TABS] = emptyList()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(600)
                a.selectTab(MainTab.DOWNLOADS)
                Screens.settle(1200)
                assertEquals(MainTab.DOWNLOADS, a.currentTab)
                val tab = a.supportFragmentManager.fragments.filterIsInstance<DownloadsTabFragment>().singleOrNull()
                assertNotNull("the tab's page", tab)
                assertTrue(tab!!.childFragmentManager.fragments.any { it is DownloadsFragment })
            }
        }
    }
}
