package com.fahadali.onemusic.ui.shell

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.viewpager2.widget.ViewPager2
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.account.FakeAccounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The main screen's tab row ([TabPillStrip]), with every tab shown: words of one size, the pill round the open one, sliding with the
 * pager from word to word, and the open tab kept in view.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class TabPillStripTest {

    private fun launch(check: (MainActivity) -> Unit) {
        Screens.watchdog("tab-pill-strip")
        Screens.prepare()
        OnlineFakes.install(account = FakeAccounts.signedIn())
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        settings[Keys.HIDDEN_TABS] = emptyList()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(800)
                check(a)
            }
        }
    }

    private fun MainActivity.strip(): TabPillStrip = findViewById(R.id.tab_strip)
    private fun MainActivity.pager(): ViewPager2 = findViewById(R.id.tab_pager)

    /** The pill is round tab [i] and no other, whose word has the text's colour. */
    private fun TabPillStrip.assertOpen(i: Int, at: String) {
        val tab = tabAt(i)!!
        assertEquals("$at: the pill starts at tab $i", tab.left.toFloat(), pillBounds.left, 1f)
        assertEquals("$at: the pill ends at tab $i", tab.right.toFloat(), pillBounds.right, 1f)
        for (j in 0 until tabCount) {
            assertEquals("$at: colour of tab $j", if (j == i) primaryColor else secondaryColor, labelAt(j)!!.currentTextColor)
        }
        // In view, whole.
        val left = (tab.parent as View).left + tab.left - scrollX
        assertTrue("$at: tab $i in view ($left)", left >= -1 && left + tab.width <= width + 1)
    }

    @Test
    fun thePillIsRoundTheOpenTab() = launch { a ->
        val strip = a.strip()
        assertEquals(MainTab.entries.size, strip.tabCount)
        val height = strip.height
        val widths = (0 until strip.tabCount).map { strip.tabAt(it)!!.width }
        for (i in MainTab.entries.indices) {
            a.pager().setCurrentItem(i, false)
            Screens.settle(200)
            strip.assertOpen(i, "on tab $i")
            assertEquals("height on tab $i", height, strip.height)
            assertEquals("no tab changes its width", widths, (0 until strip.tabCount).map { strip.tabAt(it)!!.width })
            for (j in MainTab.entries.indices) assertEquals("tab $j selected on tab $i", j == i, strip.tabAt(j)!!.isSelected)
            for (j in MainTab.entries.indices) assertEquals("tab $j semi-bold on tab $i", j == i, strip.isSemiBold(j))
            assertEquals(MainTab.entries[i], a.currentTab)
        }
    }

    @Test
    fun everyWordStandsInTheMiddleOfItsTab() = launch { a ->
        val strip = a.strip()
        for (i in 0 until strip.tabCount) {
            val tab = strip.tabAt(i)!!
            val picture = Bitmap.createBitmap(tab.width, tab.height, Bitmap.Config.ARGB_8888)
            // As the row draws it: less the scrolling a single line has in its own view.
            tab.draw(Canvas(picture).apply { translate(-tab.scrollX.toFloat(), -tab.scrollY.toFloat()) })
            val inked = (0 until tab.width).filter { x -> (0 until tab.height).any { y -> Color.alpha(picture.getPixel(x, y)) > 128 } }
            assertTrue("tab $i has its word", inked.size > tab.width / 5)
            assertEquals("tab $i", tab.width / 2f, (inked.first() + inked.last()) / 2f, 4f)
        }
    }

    @Test
    fun thePillIsSolid() = launch { a -> assertEquals(0xFFE4E4E7.toInt(), a.strip().pillColor) }

    @Test
    @Config(qualifiers = Screens.PHONE_NIGHT)
    fun inDarkThePillIsLighterThanThePage() = launch { a -> assertEquals(0xFF2D2D30.toInt(), a.strip().pillColor) }

    /** The whole height of the row takes the taps, and the pill stands in its middle. */
    @Test
    fun thePillStandsInTheMiddleOfTheRow() = launch { a ->
        val strip = a.strip()
        val dp = a.resources.displayMetrics.density
        assertEquals(56 * dp, strip.tabAt(0)!!.height.toFloat(), 1f)
        assertEquals(40 * dp, strip.pillBounds.height(), 1f)
        assertEquals(strip.height / 2f, strip.pillBounds.centerY(), 1f)
    }

    /** A finger that comes down on a word and leaves it changes nothing; the row stays where it was. */
    @Test
    fun aFingerThatSlipsOffAWordOpensNothing() = launch { a ->
        val strip = a.strip()
        val tab = strip.tabAt(1)!!
        val t0 = android.os.SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) = android.view.MotionEvent.obtain(t0, t0 + 50, action, tab.width / 2f, y, 0).let {
            tab.dispatchTouchEvent(it)
            it.recycle()
        }
        touch(android.view.MotionEvent.ACTION_DOWN, tab.height / 2f)
        Screens.settle(200)
        strip.assertOpen(0, "pressed")
        touch(android.view.MotionEvent.ACTION_MOVE, tab.height * 4f)
        touch(android.view.MotionEvent.ACTION_UP, tab.height * 4f)
        Screens.settle(500)
        assertEquals(MainTab.entries[0], a.currentTab)
        strip.assertOpen(0, "let go beside it")
    }

    @Test
    fun whileTheRowTakesNoTapsItsWordsAreGrey() = launch { a ->
        val strip = a.strip()
        strip.setTabsEnabled(false)
        for (i in 0 until strip.tabCount) assertEquals("tab $i", strip.disabledColor, strip.labelAt(i)!!.currentTextColor)
        assertFalse(strip.tabAt(2)!!.isEnabled)
        strip.setTabsEnabled(true)
        strip.assertOpen(0, "back")
    }

    @Test
    fun aSwipeSlidesThePill() = launch { a ->
        val strip = a.strip()
        val pager = a.pager()
        pager.setCurrentItem(1, false)
        Screens.settle(200)
        val one = strip.tabAt(1)!!
        val two = strip.tabAt(2)!!
        assertTrue(pager.beginFakeDrag())
        pager.fakeDragBy(-pager.width / 2f)
        assertEquals("the pill is half way", (one.left + two.left) / 2f, strip.pillBounds.left, two.width * 0.15f)
        assertEquals("the pill is half way", (one.right + two.right) / 2f, strip.pillBounds.right, two.width * 0.15f)
        pager.fakeDragBy(pager.width / 2f)
        pager.endFakeDrag()
        Screens.settle(400)
        assertEquals(1, pager.currentItem)
        strip.assertOpen(1, "after the drag")
    }

    @Test
    fun aTapOpensTheTabAndATapOnTheOpenOneDoesNot() = launch { a ->
        val strip = a.strip()
        for (to in listOf(5, 4)) { // Far away, then the next one.
            assertTrue(strip.tabAt(to)!!.performClick())
            Screens.settle(1200)
            assertEquals(MainTab.entries[to], a.currentTab)
            strip.assertOpen(to, "after a tap on $to")
        }
        assertTrue(strip.tabAt(4)!!.performClick())
        Screens.settle(300)
        assertEquals(MainTab.entries[4], a.currentTab)
        strip.assertOpen(4, "after a second tap")
    }

    @Test
    fun manageTabsRebuildsTheRowAndKeepsTheOpenTab() = launch { a ->
        val strip = a.strip()
        a.pager().setCurrentItem(MainTab.ALBUMS.ordinal, false)
        Screens.settle(200)
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = listOf("albums", "tracks", "artists", "favorites", "playlists", "folders", "youtube_music", "explore")
        settings[Keys.HIDDEN_TABS] = listOf("folders", "explore")
        Screens.settle(600)
        assertEquals(7, strip.tabCount)
        assertEquals(a.getString(MainTab.ALBUMS.labelRes), strip.labelAt(0)!!.text.toString())
        assertEquals(a.getString(MainTab.TRACKS.labelRes), strip.labelAt(1)!!.text.toString())
        assertEquals(MainTab.ALBUMS, a.currentTab)
        strip.assertOpen(0, "rearranged")
    }

    @Test
    fun tabsReadAsTabs() = launch { a ->
        val strip = a.strip()
        val tab = strip.tabAt(0)!!
        val info = android.view.accessibility.AccessibilityNodeInfo.obtain()
        tab.onInitializeAccessibilityNodeInfo(info)
        assertEquals(a.getString(MainTab.entries[0].labelRes), info.text.toString())
        assertTrue(info.isSelected)
        assertEquals(0, info.collectionItemInfo.columnIndex)
        val other = android.view.accessibility.AccessibilityNodeInfo.obtain()
        strip.tabAt(2)!!.onInitializeAccessibilityNodeInfo(other)
        assertFalse(other.isSelected)
        assertTrue(other.isClickable)
    }

    @Test
    fun rightToLeftRunsFromTheRight() = launch { a ->
        val strip = a.strip()
        // Robolectric leaves out the ldrtl qualifier: the window is turned right to left instead, as an RTL locale would.
        a.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        Screens.settle(200)
        a.pager().setCurrentItem(2, false)
        Screens.settle(200)
        assertTrue("tab 0 is right of tab 1", strip.tabAt(0)!!.left > strip.tabAt(1)!!.left)
        strip.assertOpen(2, "rtl")
    }

    @Test
    @Config(fontScale = 1.3f)
    fun aLargeFontFits() = launch { a ->
        val strip = a.strip()
        val label = strip.labelAt(0)!!
        assertTrue("the word fits the pill", label.lineHeight <= strip.height)
        assertTrue("no word is cut", (0 until strip.tabCount).none { strip.labelAt(it)!!.layout.getEllipsisCount(0) > 0 })
        strip.assertOpen(0, "font scale 1.3")
    }
}
