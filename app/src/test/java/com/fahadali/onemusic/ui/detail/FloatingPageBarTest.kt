package com.fahadali.onemusic.ui.detail

import android.content.Intent
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.screens.DownloadsScreens
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Pages
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.find
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.SelectionTop
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.shell.FloatingHeader
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.TabPillStrip
import dev.oneuiproject.oneui.layout.ToolbarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The floating bar of an opened page: the list under it, the glass once something is there, and the bar still the library's own. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class FloatingPageBarTest {

    /** A playlist's page, of many songs: it has a header to open and close. */
    private fun page(check: (DetailFragment, ToolbarLayout, RecyclerView) -> Unit) = page({ LibraryScreens.longPlaylist() }, check)

    private fun page(key: () -> String, check: (DetailFragment, ToolbarLayout, RecyclerView) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(many = true)
        Pages.on<DetailFragment>(DetailFragment.page(key())) { a, page ->
            Screens.systemBars(a)
            val list = page.find<RecyclerView>(R.id.library_list)
            Screens.settleUntil { list.childCount > 3 }
            Screens.settle(500)
            check(page, page.frame, list)
        }
    }

    private fun View.top() = IntArray(2).also(::getLocationInWindow)[1]
    private fun ToolbarLayout.barEnd() = appBarLayout.top() + appBarLayout.height
    private fun DetailFragment.shown() = chrome.floatingBar!!.shown

    @Test
    fun theListStartsUnderTheClosedBarAndRunsUnderItToTheTop() = page { a, frame, list ->
        frame.setExpanded(false, false)
        Screens.settle(500)
        assertEquals("up to the top of the screen", 0, list.top())
        assertEquals("the first row right under the bar", frame.barEnd(), list.getChildAt(0).top())
        assertEquals("nothing is under the bar: no glass", 0f, a.shown(), 0f)
        list.scrollBy(0, 600)
        Screens.settle(300)
        assertEquals(1f, a.shown(), 0f)
        list.scrollBy(0, -5000)
        Screens.settle(300)
        assertEquals(0f, a.shown(), 0f)
    }

    /** Only the buttons stand in glass, and nothing of the bar moves. */
    @Test
    fun theNameGoesWhileSomethingIsUnderTheBar() = page { a, frame, list ->
        frame.setExpanded(false, false)
        Screens.settle(500)
        fun lines() = (0 until frame.toolbar.childCount).map(frame.toolbar::getChildAt).filterIsInstance<TextView>()
        val at = lines().map { it.left + it.translationX }
        assertTrue("a name", lines().isNotEmpty())
        assertTrue(lines().all { it.transitionAlpha == 1f })
        // With the finger, not in one go.
        list.scrollBy(0, (7 * list.resources.displayMetrics.density).toInt())
        Screens.settle(100)
        assertTrue("going", lines().all { it.transitionAlpha in 0.2f..0.8f })
        assertEquals("the glass is still to come", 0f, a.shown(), 0f)
        list.scrollBy(0, (8 * list.resources.displayMetrics.density).toInt())
        Screens.settle(100)
        assertTrue("coming", a.shown() in 0.2f..0.8f)
        list.scrollBy(0, 600)
        Screens.settle(400)
        assertTrue("gone", lines().all { it.transitionAlpha == 0f })
        assertEquals("and never moved", at, lines().map { it.left + it.translationX })
        list.scrollBy(0, -5000)
        Screens.settle(400)
        assertTrue("back", lines().all { it.transitionAlpha == 1f })
    }

    /** The room at the list's top once came while the page was being laid out, and the bar was deaf to every request after that. */
    @Test
    fun theHeaderStillOpensAndCloses() = page { _, frame, _ ->
        val open = frame.barEnd()
        repeat(2) {
            frame.setExpanded(false, false)
            Screens.settle(300)
            val closed = frame.barEnd()
            assertTrue("closed ($open to $closed)", closed < open / 2)
            frame.setExpanded(true, false)
            Screens.settle(300)
            assertEquals(open, frame.barEnd())
        }
    }

    private fun longArtist(): String {
        val artist = LibraryScreens.manySongs().groupingBy { it.artist }.eachCount().maxByOrNull { it.value }!!.key
        return LibraryGroups.artistKey(artist)
    }

    /** A genre, a folder, a playlist of the app's own: only the name, in the bar. */
    @Test
    fun aPageWithoutAHeaderHasItsNameInTheBarFromTheStart() = page({ LibraryGroups.genreKey("Indie Rock") }) { a, frame, list ->
        assertEquals(0, frame.appBarLayout.totalScrollRange)
        assertEquals("Indie Rock", frame.toolbar.title.toString())
        assertEquals("the list right under the bar", frame.barEnd(), list.getChildAt(0).top())
        assertEquals(0f, a.shown(), 0f)
        list.scrollBy(0, 600)
        Screens.settle(400)
        assertEquals(1f, a.shown(), 0f)
    }

    /** The row of the two tabs goes up with the songs; once it is level with the bar its names stand there, on glass, in the artist's place. */
    @Test
    fun anArtistsTabsGoIntoTheBarAndComeBack() = page(::longArtist) { a, frame, list ->
        val row = a.find<TabPillStrip>(R.id.artist_tabs)
        val held = a.chrome.floatingBar!!.tabs!!
        val name = frame.toolbar.title.toString()
        assertTrue("the artist's name", name.isNotEmpty())
        assertEquals("under the bar", frame.barEnd().toFloat(), row.top().toFloat(), 1f)
        assertTrue(row.isVisible)
        assertFalse(held.isVisible)
        list.scrollBy(0, 600)
        // Nothing is drawn here, so nothing asks for the next frame either.
        list.requestLayout()
        Screens.settle(500)
        assertFalse(row.isVisible)
        assertTrue(held.isVisible)
        assertEquals("", frame.toolbar.title.toString())
        list.scrollBy(0, -5000)
        // Nothing is drawn here, so nothing asks for the next frame either.
        list.requestLayout()
        Screens.settle(500)
        assertTrue(row.isVisible)
        assertFalse(held.isVisible)
        assertEquals(name, frame.toolbar.title.toString())
    }

    @Test
    fun theHeadersPictureIsGoneBeforeTheHeaderIsClosed() {
        assertEquals(1f, PageChrome.headerAlpha(0f), 0f)
        assertEquals(0.5f, PageChrome.headerAlpha(PageChrome.GONE_AT / 2), 0.001f)
        assertEquals(0f, PageChrome.headerAlpha(PageChrome.GONE_AT), 0f)
        assertEquals(0f, PageChrome.headerAlpha(1f), 0f)
    }

    /** A finger goes from [from] down or up to [to] and is let go at rest. */
    private fun Activity.drag(from: Float, to: Float) {
        val root = window.decorView
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, root.width / 2f, y, 0).let {
            root.dispatchTouchEvent(it)
            it.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from)
        for (i in 1..12) {
            Screens.settle(16)
            send(MotionEvent.ACTION_MOVE, from + (to - from) * i / 12)
        }
        repeat(8) {
            Screens.settle(16)
            send(MotionEvent.ACTION_MOVE, to)
        }
        send(MotionEvent.ACTION_UP, to)
        Screens.settle(1200)
    }

    @Test
    fun aFingerClosesTheHeaderAndTheBarStays() = page { a, frame, list ->
        val h = list.rootView.height.toFloat()
        a.requireActivity().drag(h * 0.8f, h * 0.2f)
        a.requireActivity().drag(h * 0.8f, h * 0.2f)
        assertTrue("scrolled", list.canScrollVertically(-1))
        assertEquals("the bar is still there", list.paddingTop, frame.barEnd())
        assertEquals(1f, a.shown(), 0f)
    }

    /** By that the library tells whether a short pull down opens the header; with the room taken there it sprang shut again. */
    @Test
    fun thePartThatScrollsBeginsWhereTheBarEnds() = page { a, frame, _ ->
        val part = a.find<View>(dev.oneuiproject.oneui.design.R.id.tbl_main_content_parent)
        for (open in listOf(false, true)) {
            frame.setExpanded(open, false)
            Screens.settle(400)
            assertEquals(frame.appBarLayout.bottom, part.top)
        }
    }

    @Test
    fun theHeaderIsNotPulledOpenOverAScrolledList() = page { a, frame, list ->
        frame.setExpanded(false, false)
        Screens.settle(400)
        list.scrollBy(0, 900)
        Screens.settle(300)
        val closed = frame.barEnd()
        a.requireActivity().drag(closed - 60f, closed + 700f)
        assertEquals(closed, frame.barEnd())
    }

    @Test
    fun theDownloadsBarStaysWhenAFingerScrolls() {
        Screens.prepare()
        DownloadsScreens.install(DownloadsScreens.donePort())
        Pages.on<DownloadsPageFragment>(DownloadsPageFragment.page()) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1200)
            val list = page.find<RecyclerView>(R.id.library_list)
            val h = a.window.decorView.height.toFloat()
            a.drag(h * 0.8f, h * 0.2f)
            a.drag(h * 0.8f, h * 0.2f)
            assertTrue("scrolled", list.canScrollVertically(-1))
            assertEquals(list.paddingTop, page.frame.barEnd())
        }
    }

    @Test
    fun whileItFindsTheBarIsSolid() = page { a, frame, list ->
        frame.setExpanded(false, false)
        Screens.settle(300)
        list.scrollBy(0, 600)
        Screens.settle(300)
        assertEquals(1f, a.shown(), 0f)
        assertTrue(frame.toolbar.menu.performIdentifierAction(R.id.menu_filter, 0))
        Screens.settle(500)
        assertTrue(frame.isSearchMode)
        assertEquals(0f, a.shown(), 0f)
        frame.endSearchMode()
        Screens.settle(500)
        assertFalse(frame.isSearchMode)
    }

    /** Selecting, the bar's own buttons and glass are away; the pill with the number is there while something is under it. */
    @Test
    fun whileItSelectsAPillStandsForTheBar() = page { a, frame, list ->
        frame.setExpanded(false, false)
        Screens.settle(300)
        (0 until list.childCount).map(list::getChildAt).first { it.findViewById<View>(R.id.row_more)?.isShown == true }.performLongClick()
        Screens.settle(600)
        assertTrue(frame.isActionMode)
        val top = SelectionTop.of(frame)!!
        val count = a.find<View>(R.id.selection_pill_count)
        assertFalse(top.pilled || count.isShown)
        list.scrollBy(0, 600)
        Screens.settle(400)
        assertTrue(top.pilled && count.isShown)
        assertEquals("the bar's own glass stays away", 0f, a.shown(), 0f)
        list.scrollBy(0, -5000)
        Screens.settle(400)
        assertFalse(top.pilled || count.isShown)
        a.requireActivity().onBackPressedDispatcher.onBackPressed()
        Screens.settle(400)
        assertFalse(frame.isActionMode)
        assertEquals("Back and the actions are there again", 1f, frame.toolbar.alpha, 0f)
    }

    /** A cover that came in under the resting bar was not seen by the glass, which kept the colour that stood there before it. */
    @Test
    fun theGlassSeesWhatIsDrawnAnewBehindIt() = page { a, frame, list ->
        frame.setExpanded(false, false)
        Screens.settle(300)
        list.scrollBy(0, 600)
        Screens.settle(1000)
        val glass = a.chrome.floatingBar!!.glass
        val root = a.requireActivity().window.decorView
        fun drawn() {
            root.viewTreeObserver.dispatchOnPreDraw()
            root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
        }
        // The first draw sets the scroll bar and the buttons up.
        drawn()
        repeat(3) {
            drawn()
            assertFalse("a resting page asks for nothing: no frame follows from the glass itself", glass.changed)
        }
        val rows = (0 until list.childCount).map(list::getChildAt)
        rows.last { it.top() > frame.barEnd() }.invalidate()
        assertFalse("a row further down", glass.changed)
        rows.first { it.top() < frame.barEnd() && it.top() + it.height > 0 }.invalidate()
        assertTrue("a row under the bar", glass.changed)
        drawn()
        assertFalse("seen", glass.changed)
    }

    /** The song's colour was laid solid over the mini player's glass on every opened page. The mini player there is the main screen's. */
    @Test
    fun theMiniPlayerUnderAnOpenedPageKnowsItsGlass() = page { a, _, _ ->
        val screen = a.requireActivity() as MainActivity
        val mini = screen.findViewById<MiniPlayerView>(R.id.mini_player)
        assertFalse("no blur here", mini.glass)
        screen.floatingGlass.onBlur!!.invoke(true)
        assertTrue(mini.glass)
    }

    @Test
    fun theMainScreensGlassSeesItToo() {
        Screens.prepare()
        LibraryScreens.seedSongs(many = true)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(2000)
                val root = a.window.decorView
                fun drawn() {
                    root.viewTreeObserver.dispatchOnPreDraw()
                    root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
                }
                repeat(2) { drawn() }
                assertFalse(a.floatingGlass.changed)
                a.findViewById<View>(R.id.tab_pager).invalidate()
                assertTrue("the mini player's", a.floatingGlass.changed)
                assertTrue("the header's", a.findViewById<FloatingHeader>(R.id.floating_header).glass.changed)
            }
        }
    }
}
