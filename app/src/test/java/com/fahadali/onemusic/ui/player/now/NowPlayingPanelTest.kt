package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.TabPillStrip
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Now Playing in the main screen's window: the mini player's tap, its pull, the drag down on the player, Back and predictive back,
 * the main screen kept out of reach while it is up, the mini player bound the moment the player lands, and the open state kept
 * through rotation, folding and unfolding.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class NowPlayingPanelTest {

    private fun launch(animations: Boolean = false, playing: Boolean = true, test: (ActivityScenario<MainActivity>) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1, playing = playing)
        if (animations) {
            android.provider.Settings.Global.putFloat(Screens.app().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, 1f)
        }
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settleUntil { !a.mini().state.idle }
                Screens.settle(300)
            }
            test(sc)
        }
    }

    /** [ms] of the app's clock pass with the finger still down (frames run, nothing else moves). */
    private fun holdFor(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun MainActivity.mini() = findViewById<MiniPlayerView>(R.id.mini_player)
    private fun MainActivity.main() = findViewById<View>(R.id.shell_frame)
    private fun MainActivity.sheet() = panel.sheet

    private fun MainActivity.assertOpen() {
        assertTrue("open", panel.isOpen)
        assertTrue(panel.motion.expanded)
        assertEquals(View.VISIBLE, sheet().visibility)
        assertTrue("the mini player lends its row", mini().lent)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, main().importantForAccessibility)
        assertEquals(0f, main().alpha)
    }

    private fun MainActivity.assertClosed() {
        assertFalse("closed", panel.isOpen)
        assertTrue(panel.motion.collapsed)
        assertEquals(View.INVISIBLE, sheet().visibility)
        assertMiniInPlace()
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, main().importantForAccessibility)
        assertEquals(1f, main().alpha)
    }

    /** The mini player draws its own row again, cover in place and the song bound: no empty pill. */
    private fun MainActivity.assertMiniInPlace() {
        assertFalse(mini().lent)
        assertEquals(1f, mini().cover.alpha)
        assertEquals(LibraryScreens.songs()[1].title, mini().findViewById<TextView>(R.id.mini_title).text.toString())
    }

    /** A vertical drag on the player from 30% of its height, [distance] pixels down over [ms]. */
    private fun MainActivity.dragSheet(distance: Float, ms: Long) {
        val s = sheet()
        val x = s.width / 2f
        val y0 = s.height * 0.3f
        val t0 = SystemClock.uptimeMillis()
        fun ev(action: Int, t: Long, y: Float) = MotionEvent.obtain(t0, t, action, x, y, 0).also { s.dispatchTouchEvent(it); it.recycle() }
        ev(MotionEvent.ACTION_DOWN, t0, y0)
        val steps = 12
        for (i in 1..steps) ev(MotionEvent.ACTION_MOVE, t0 + ms * i / steps, y0 + distance * i / steps)
        ev(MotionEvent.ACTION_UP, t0 + ms + 5, y0 + distance)
        // By the app's own clock: a busy server gives Screens.settle a frame or two in this time.
        holdFor(300)
        Screens.settle(100)
    }

    /** How far the finger takes the sheet all the way: from the mini player's top to under the status bar and a bar of buttons. */
    private fun MainActivity.travel(): Float {
        val a = IntArray(2).also { mini().getLocationInWindow(it) }
        val b = IntArray(2).also { sheet().getLocationInWindow(it) }
        val status = androidx.core.view.ViewCompat.getRootWindowInsets(sheet())!!
            .getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top
        return (a[1] - b[1] - status - panel.page.barHeight).toFloat()
    }

    @Test
    fun reorderedActionsShareEqualSlotsAndLineUpWithPlayback() = launch { sc ->
        sc.onActivity { a ->
            val settings = a.graph.settings
            settings[Keys.PLAYER_ORDER] = listOf("progress", "playback", "actions", "volume")
            settings[Keys.PLAYER_VOLUME] = false
            a.mini().performClick()
            Screens.settle(500)
            val page = a.sheet().findViewById<PlayerPageLayout>(R.id.np_column)
            val row = page.findViewById<View>(R.id.np_options)
            val transport = listOf(R.id.np_shuffle, R.id.np_previous, R.id.np_play, R.id.np_next, R.id.np_repeat)
            val actions = listOf(PlayerAction.LYRICS, PlayerAction.DOWNLOAD, PlayerAction.OUTPUT, PlayerAction.QUEUE, PlayerAction.FAVOURITE, PlayerAction.ADD)
            for (count in 1..PlayerAction.LIMIT) {
                val selected = actions.take(count)
                settings[Keys.PLAYER_SHORTCUTS] = selected.map { it.key }
                Screens.settle(300)
                val slot = row.width.toFloat() / count
                assertTrue(slot > 0)
                selected.forEachIndexed { index, action ->
                    val button = page.findViewById<PlayerButton>(action.id)
                    assertEquals(View.VISIBLE, button.visibility)
                    if (action == PlayerAction.ADD) {
                        assertEquals(dev.oneuiproject.oneui.R.drawable.ic_oui_list_add, shadowOf(button.drawable).createdFromResId)
                    }
                    assertEquals(slot, button.width.toFloat(), 1f)
                    val centre = button.x + button.width / 2f
                    assertEquals(slot * (index + 0.5f), centre, 2f)
                    if (count == transport.size) {
                        val above = page.findViewById<View>(transport[index])
                        assertEquals(above.x + above.width / 2f, centre, 0.5f)
                    }
                }
                if (count == transport.size && System.getProperty("screens.out") != null) Screens.shot(a, "player-actions-aligned")
            }
        }
    }

    @Test
    fun customisationUpdatesTheOpenPlayerAndCanBeUndone() = launch { sc ->
        sc.onActivity { a ->
            a.mini().performClick()
            Screens.settle(500)
            val page = a.sheet().findViewById<PlayerPageLayout>(R.id.np_column)
            val settings = a.graph.settings
            assertFalse(settings[Keys.PLAYER_ROUNDED])
            for (on in listOf(false, true, false)) {
                settings[Keys.PLAYER_ROUNDED] = on
                settings[Keys.PLAYER_ORDER] = if (on) emptyList() else listOf("progress", "playback", "actions", "volume")
                for (key in Keys.playerSwitches + Keys.PLAYER_VOLUME + Keys.PLAYER_FAVOURITE) settings[key] = on
                Screens.settle(300)
                for (id in listOf(R.id.info_title, R.id.np_head_title)) {
                    val face = page.findViewById<android.widget.TextView>(id).typeface ?: android.graphics.Typeface.DEFAULT
                    assertEquals(if (on) 700 else 400, face.weight)
                }
                assertEquals(on, page.withVolume)
                assertEquals(on, page.places!!.options.top < page.places!!.transport.top)
                for (id in listOf(R.id.np_favourite, R.id.np_shuffle, R.id.np_repeat, R.id.np_switch_slot)) {
                    assertEquals(on, page.findViewById<View>(id).visibility == View.VISIBLE)
                }
                for (id in listOf(R.id.np_previous, R.id.np_play, R.id.np_next, R.id.np_shuffle, R.id.np_repeat)) {
                    val ripple = page.findViewById<View>(id).background as android.graphics.drawable.RippleDrawable
                    val disc = ripple.findDrawableByLayerId(R.id.player_transport_disc)
                    assertEquals(on && id != R.id.np_shuffle && id != R.id.np_repeat, disc != null)
                }
                val play = page.findViewById<View>(R.id.np_play)
                assertEquals((play.parent as View).width / 2f, play.x + play.width / 2f, 2f)
                if (!on) assertEquals(View.GONE, page.findViewById<View>(R.id.np_volume).visibility)
                if (System.getProperty("screens.out") != null) Screens.shot(a, "player-controls-$on")
            }
        }
    }

    @Test
    fun aTapOnTheMiniPlayerOpensItAndBackClosesIt() = launch { sc ->
        sc.onActivity { a ->
            a.assertClosed()
            assertTrue(a.mini().performClick())
            Screens.settle(100)
            a.assertOpen()
            a.onBackPressedDispatcher.onBackPressed()
            Screens.settle(100)
            a.assertClosed()
            assertFalse("Back is the main screen's own again", a.panel.isOpen)
        }
    }

    @Test
    fun theCloseButtonClosesIt() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(100)
            a.assertOpen()
            assertTrue(a.sheet().findViewById<View>(R.id.np_close).performClick())
            Screens.settle(100)
            a.assertClosed()
        }
    }

    @Test
    fun theMainScreenUnderItTakesNoTouches() = launch { sc ->
        sc.onActivity { a ->
            val strip = a.findViewById<TabPillStrip>(R.id.tab_strip)
            val before = a.currentTab
            a.panel.expand()
            Screens.settle(100)
            val tab = strip.tabAt(1)!!
            val at = IntArray(2).also { tab.getLocationInWindow(it) }
            val x = at[0] + tab.width / 2f
            val y = at[1] + tab.height / 2f
            val t = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0)
            a.window.decorView.dispatchTouchEvent(down)
            a.window.decorView.dispatchTouchEvent(up)
            Screens.settle(300)
            assertEquals("the tab under the player was not selected", before, a.currentTab)
            assertEquals(ViewGroupFocus.BLOCKED, ViewGroupFocus.of(a.main()))
        }
    }

    @Test
    fun aSlowDragDownPastAQuarterClosesItAndAShortOneGoesBackUp() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(100)
            val travel = a.travel()
            a.dragSheet(travel * 0.2f, ms = 1500)
            a.assertOpen()
            a.dragSheet(travel * 0.3f, ms = 3000)
            a.assertClosed()
        }
    }

    @Test
    fun aFlickDownClosesItFromAnywhere() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            holdFor(300)
            Screens.settle(100)
            // Well over 5000 pixels a second.
            a.dragSheet(a.travel() * 0.2f, ms = 40)
            a.assertClosed()
        }
    }

    @Test
    fun thePullOnTheMiniPlayerFollowsTheFingerAndOpensPastAQuarterOrOnAFlick() = launch { sc ->
        sc.onActivity { a ->
            val pull = a.mini().gestures.pull!!
            val travel = a.travel()
            // Held a fifth of the way: the sheet is there, between the two, a little behind the finger.
            pull.drag(-travel * 0.2f)
            assertEquals(0.2f, a.panel.motion.way, 0.01f)
            assertEquals(PlayerSheetMotion.soft(0.2f), a.panel.motion.progress, 0.01f)
            assertEquals(View.VISIBLE, a.sheet().visibility)
            // Slowly let go short of a quarter: back into the mini player.
            holdFor(1000)
            pull.release(0f)
            Screens.settle(100)
            a.assertClosed()
            // Past a quarter: open.
            pull.drag(-travel * 0.3f)
            holdFor(1000)
            pull.release(0f)
            Screens.settle(100)
            a.assertOpen()
            a.panel.collapse(animate = false)
            // A short flick up: open.
            pull.drag(-travel * 0.1f)
            pull.release(-6000f)
            Screens.settle(100)
            a.assertOpen()
        }
    }

    @Test
    fun itDoesNotFollowTheBackGestureAndClosesOnceThatIsDone() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(100)
            val d = a.onBackPressedDispatcher
            d.dispatchOnBackStarted(BackEventCompat(10f, 500f, 0f, BackEventCompat.EDGE_LEFT))
            d.dispatchOnBackProgressed(BackEventCompat(200f, 500f, 0.5f, BackEventCompat.EDGE_LEFT))
            assertEquals(1f, a.panel.motion.progress, 0f)
            d.dispatchOnBackCancelled()
            Screens.settle(100)
            a.assertOpen()
            d.onBackPressed()
            Screens.settle(600)
            a.assertClosed()
        }
    }

    @Test
    fun theQueueButtonPutsTheQueueInTheCoversPlaceAndBack() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(800)
            val button = a.sheet().findViewById<View>(R.id.np_queue)
            val art = a.sheet().findViewById<View>(R.id.np_art_box)
            assertTrue(button.performClick())
            Screens.settle(800)
            val rows = a.sheet().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.np_queue_list)
            assertTrue(rows.isShown)
            assertEquals("the cover is out of sight", 0f, art.alpha)
            assertEquals("and so is the song's name", View.INVISIBLE, a.sheet().findViewById<View>(R.id.np_info).visibility)
            // The whole queue, from the song playing now on.
            val shown = (rows.adapter as com.fahadali.onemusic.ui.player.queue.QueueAdapter).shown
            assertTrue(shown.any { it is com.fahadali.onemusic.ui.player.queue.QueueItem.Row && it.place == com.fahadali.onemusic.ui.player.queue.RowPlace.NOW })
            assertEquals("2/${LibraryScreens.songs().size}", a.sheet().findViewById<TextView>(R.id.np_queue_count).text.toString())
            // Lyrics take its place, and it takes theirs.
            a.sheet().findViewById<View>(R.id.np_lyrics).performClick()
            Screens.settle(800)
            assertFalse(rows.isShown)
            button.performClick()
            Screens.settle(800)
            assertTrue(rows.isShown)
            assertFalse(a.panel.page.lyrics.on)
            // Folded into the mini player, the next open shows the cover.
            a.panel.collapse(animate = false)
            Screens.settle(300)
            a.panel.expand(animate = false)
            Screens.settle(300)
            assertFalse(rows.isShown)
            assertTrue(art.alpha == 1f && art.scaleX == 1f && art.translationY == 0f)
        }
    }

    @Test
    fun whileTheSongIsPausedTheCoverIsSmallerAndLowerAndItsNameComesAlong() = launch(playing = false) { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(800)
            val page = a.sheet().findViewById<PlayerPageLayout>(R.id.np_column)
            val art = a.sheet().findViewById<View>(R.id.np_art_box)
            val info = a.sheet().findViewById<View>(R.id.np_info)
            val places = page.places!!
            assertEquals(places.coverPaused.width / places.cover.width, art.scaleX, 0.01f)
            assertEquals(places.coverPaused.top, art.top + art.translationY + art.height * (1 - art.scaleY) / 2f, 1.5f)
            assertEquals(places.infoPaused.top, info.top + info.translationY, 1.5f)
        }
    }

    @Test
    fun heldTheSeekBarSaysTheTimeOverTheFingerAndHowToGoSlower() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(500)
            fun part(id: Int) = a.sheet().findViewById<View>(id)
            val seek = part(R.id.np_seek)
            val time = part(R.id.np_scrub_time) as TextView
            val hint = part(R.id.np_scrub_hint) as TextView
            val t0 = SystemClock.uptimeMillis()
            fun touch(action: Int, x: Float, y: Float) =
                MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, y, 0).also { seek.dispatchTouchEvent(it); it.recycle() }
            val density = a.resources.displayMetrics.density
            touch(MotionEvent.ACTION_DOWN, seek.width * 0.3f, seek.height / 2f)
            touch(MotionEvent.ACTION_MOVE, seek.width * 0.5f, seek.height / 2f)
            assertEquals(1f, time.alpha)
            assertEquals("the small times and buttons make way", 0f, part(R.id.np_elapsed).alpha + part(R.id.np_remaining).alpha + part(R.id.np_options).alpha)
            assertEquals("over the finger", seek.width * 0.5f, time.left - seek.left + time.translationX + time.width / 2f, 1.5f)
            assertEquals("it says nothing yet", 0f, hint.alpha)
            holdFor(SeekHold.HINT_AFTER_MS + 50)
            assertEquals(1f, hint.alpha)
            assertEquals(a.getString(R.string.seek_slower_hint), hint.text.toString())
            touch(MotionEvent.ACTION_MOVE, seek.width * 0.5f, -30f * density)
            assertEquals(a.getString(R.string.seek_half), hint.text.toString())
            touch(MotionEvent.ACTION_MOVE, seek.width * 0.5f, -90f * density)
            assertEquals(a.getString(R.string.seek_quarter), hint.text.toString())
            touch(MotionEvent.ACTION_UP, seek.width * 0.5f, -90f * density)
            assertEquals(0f, time.alpha + hint.alpha)
            assertEquals(1f, part(R.id.np_options).alpha)
            assertTrue("the sheet stayed", a.panel.motion.expanded)
        }
    }

    @Test
    fun itsMenuHasWhatHasNoButtonOnThePageAndWhatItIsSetTo() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(300)
            fun menu(only: NowPlayingMenu.Group? = null) = com.fahadali.onemusic.ui.oneui95.PopupMenu(a, a.sheet().findViewById(R.id.np_more)).menu.also {
                a.menuInflater.inflate(R.menu.now_playing, it)
                a.panel.page.menu.fill(it, LibraryScreens.songs()[1], only)
            }
            fun shown(menu: android.view.Menu) = (0 until menu.size()).map(menu::getItem).filter { it.isVisible }.map { it.itemId }
            var menu = menu()
            assertTrue(R.id.np_menu_customise in shown(menu))
            assertFalse(R.id.np_menu_settings in shown(menu))
            assertFalse(R.id.np_menu_details in shown(menu))
            a.graph.settings[Keys.PLAYER_SHORTCUTS] = listOf("settings", "timer", "settings", "unknown")
            Screens.settle(250)
            val selected = shown(menu())
            assertFalse(R.id.np_menu_sleep_timer in selected)
            assertTrue(R.id.np_queue in selected)
            assertTrue(R.id.np_favourite in selected)
            assertTrue(a.sheet().findViewById<View>(R.id.np_menu_settings).isShown)
            a.graph.settings.reset(Keys.PLAYER_SHORTCUTS)
            Screens.settle(250)
            assertTrue(menu.findItem(R.id.np_menu_sleep_timer).isVisible)
            assertEquals("nothing set, nothing said", a.getString(R.string.menu_sleep_timer), menu.findItem(R.id.np_menu_sleep_timer).title.toString())
            assertFalse(menu.findItem(R.id.np_menu_lyrics_timing).isVisible)
            assertFalse(menu.findItem(R.id.np_menu_queue_open).isVisible)
            assertTrue("the song's pages are behind one item", R.id.np_menu_go in shown(menu) && R.id.np_menu_album !in shown(menu) && R.id.np_menu_artist !in shown(menu))
            assertFalse("no lyrics, no item for them", R.id.np_menu_lyrics in shown(menu))
            assertTrue(shown(menu(NowPlayingMenu.Group.GO)).toString(), shown(menu(NowPlayingMenu.Group.GO)).let { it.containsAll(listOf(R.id.np_menu_album, R.id.np_menu_artist)) && NowPlayingMenu.Group.GO.items.containsAll(it) })
            a.graph.sleepTimer.start(30)
            a.sheet().findViewById<View>(R.id.np_queue).performClick()
            Screens.settle(500)
            menu = menu()
            assertTrue(menu.findItem(R.id.np_menu_sleep_timer).title.toString().startsWith(a.getString(R.string.menu_sleep_timer) + "   "))
            assertTrue(menu.findItem(R.id.np_menu_queue_open).isVisible)
            a.graph.sleepTimer.cancel()
        }
    }

    @Test
    fun aLongPressOnTheQueueButtonOpensItsPage() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(800)
            val button = a.sheet().findViewById<View>(R.id.np_queue)
            fun started() = org.robolectric.Shadows.shadowOf(a).nextStartedActivity?.component?.className
            val page = com.fahadali.onemusic.ui.player.queue.QueueActivity::class.java.name
            assertTrue(button.performLongClick())
            assertEquals(page, started())
        }
    }

    @Test
    fun itStaysOpenThroughRotationFoldingAndUnfolding() = launch { sc ->
        sc.onActivity { a ->
            a.panel.expand()
            Screens.settle(100)
        }
        RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
        sc.recreate()
        sc.onActivity { a ->
            Screens.settle(800)
            a.assertOpen()
            val queue = a.sheet().findViewById<View>(R.id.np_queue_slot)
            assertTrue("unfolded the queue stands beside the player", queue.left == 0 && queue.right <= a.sheet().findViewById<View>(R.id.np_controls).left)
            a.panel.collapse(animate = false)
        }
        sc.recreate()
        sc.onActivity { a ->
            Screens.settle(500)
            assertFalse("closed stays closed", a.panel.isOpen)
            a.panel.expand()
            Screens.settle(100)
        }
        RuntimeEnvironment.setQualifiers(Screens.FOLD_COVER)
        sc.recreate()
        sc.onActivity { a ->
            Screens.settle(800)
            a.assertOpen()
            assertFalse("folded it is at its button", a.sheet().findViewById<View>(R.id.np_queue).isSelected)
            assertEquals("and the page is one column", 0, a.sheet().findViewById<View>(R.id.np_controls).left)
        }
    }

    /**
     * With the phone's animations on, frame by frame: the open moves from its first frame, nothing is laid out while it moves, and on
     * the way back the mini player's row is drawn by the sheet until the frame the sheet lands, when the bar has it back, bound.
     *
     * "Laid out" is a view asking for layout, checked every frame before the frame's layout would run. Window passes the system
     * bars cause (their icons turn light or dark as the sheet covers them) measure no view and do not count.
     */
    @Test
    fun theMotionNeverLaysOutAndLandsOnABoundMiniPlayer() = launch(animations = true) { sc ->
        sc.onActivity { a ->
            // The first tab's page has settled into its empty state (it fills in from a load on its own threads, which could land
            // mid-motion on a busy machine and be counted as the motion's layout).
            Screens.settleUntil(5_000) { a.findViewById<View>(R.id.empty_title)?.isShown == true }
            Screens.settle(300)
            val before = layoutRequests(a.window.decorView).toSet()
            val asked = LinkedHashSet<String>()
            // Checked once per frame, from the frame's animation step (before its layout would run). Posted again for each step
            // rather than re-posting itself: a callback that keeps re-posting never lets the paused looper run out of work.
            val watch = Choreographer.FrameCallback {
                for (v in layoutRequests(a.window.decorView)) if (v !in before) asked += describe(v)
            }
            fun step() {
                Choreographer.getInstance().postFrameCallback(watch)
                Screens.stepFrames(1)
            }
            a.panel.expand()
            for (v in layoutRequests(a.window.decorView)) if (v !in before) asked += describe(v)
            assertTrue(a.panel.motion.moving)
            step()
            assertTrue("the first frame moved: ${a.panel.motion.progress}", a.panel.motion.progress > 0f)
            var frames = 0
            while (!a.panel.motion.expanded && frames < 120) {
                step()
                frames++
            }
            a.assertOpen()
            a.panel.collapse()
            frames = 0
            while (!a.panel.motion.collapsed && frames < 120) {
                assertTrue("lent while it moves", a.mini().lent)
                step()
                frames++
            }
            a.assertClosed()
            assertEquals("views that asked for layout while the sheet moved", emptySet<String>(), asked)
        }
    }

    /** The views under [root] waiting for layout (the deepest of each branch; hidden views keep theirs, so they are left out). */
    private fun layoutRequests(root: View): List<View> {
        val out = ArrayList<View>()
        fun walk(v: View) {
            if (v.visibility == View.GONE) return
            val kids = (v as? ViewGroup)?.let { g -> (0 until g.childCount).map(g::getChildAt) } ?: emptyList()
            if (v.isLayoutRequested && kids.none { it.visibility != View.GONE && it.isLayoutRequested }) out += v
            kids.forEach(::walk)
        }
        walk(root)
        return out
    }

    private fun describe(v: View): String {
        val name = runCatching { v.resources.getResourceEntryName(v.id) }.getOrNull()
        return "${v.javaClass.simpleName}${name?.let { " $it" } ?: ""}"
    }

    /** Whether a view group lets its children take focus. */
    private enum class ViewGroupFocus {
        BLOCKED, ALLOWED;

        companion object {
            fun of(v: View) =
                if ((v as android.view.ViewGroup).descendantFocusability == android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS) BLOCKED else ALLOWED
        }
    }
}
