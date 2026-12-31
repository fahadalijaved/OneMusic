package com.fahadali.onemusic.ui.shell

import android.animation.ValueAnimator
import android.content.Intent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/** Selecting on a tab: another bar stands where the header's first row was and the mini player gives way, but nothing on the page moves up or down for it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SelectionMotionTest {

    @After
    fun tearDown() = frames(false)

    /** Animations on, and a frame only when the test asks for one. */
    private fun frames(byHand: Boolean) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, if (byHand) 1f else 0f)
        ShadowChoreographer.setPaused(byHand)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(if (byHand) 16 else 1))
    }

    private fun top(view: View) = IntArray(2).also(view::getLocationInWindow)[1]

    @Test
    fun theRowsAndTheHeaderStayWhereTheyAre() {
        Screens.watchdog("selection-motion")
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1, many = true)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(MainTab.TRACKS)
                Screens.settle(800)
                val list = a.supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.TRACKS))!!.requireView().findViewById<RecyclerView>(R.id.library_list)
                val header = a.findViewById<View>(R.id.floating_header)
                for (scrolled in listOf(0, 900)) {
                    list.scrollBy(0, scrolled)
                    Screens.settle(300)
                    val row = list.getChildAt(4)
                    val rowAt = top(row)
                    val headerAt = top(header)
                    frames(true)
                    row.performLongClick()
                    val starts = List(20) { Screens.stepFrames(1); top(row) to top(header) }
                    assertTrue(a.selectionBar.active)
                    assertEquals("selecting, $scrolled down", setOf(rowAt), starts.map { it.first }.toSet())
                    assertEquals("the header stays where it is", setOf(headerAt), starts.map { it.second }.toSet())
                    assertEquals("without its name and buttons", View.INVISIBLE, a.findViewById<View>(R.id.header_actions).visibility)
                    val bar = a.findViewById<View>(dev.oneuiproject.oneui.design.R.id.toolbarlayout_app_bar)
                    assertTrue("the bar is over the pages", bar.isShown && bar.alpha == 1f && bar.z > a.findViewById<View>(R.id.main_column).z)
                    a.onBackPressedDispatcher.onBackPressed()
                    val ends = List(20) { Screens.stepFrames(1); top(row) to top(header) }
                    assertEquals("and back", setOf(rowAt), ends.map { it.first }.toSet())
                    assertEquals(setOf(headerAt), ends.map { it.second }.toSet())
                    assertEquals(View.VISIBLE, a.findViewById<View>(R.id.header_actions).visibility)
                    assertEquals("and out of the header's way again", View.INVISIBLE to 0f, bar.visibility to bar.z)
                    assertEquals(View.VISIBLE, a.findViewById<View>(R.id.mini_player).visibility)
                    assertEquals(View.GONE, a.findViewById<View>(R.id.edit_bar).visibility)
                    frames(false)
                }
            }
        }
    }
}
