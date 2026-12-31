package com.fahadali.onemusic.ui.player.queue

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.QueueScreens
import com.fahadali.onemusic.screens.PopupMenus
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.library.AddToPlaylistActivity
import com.fahadali.onemusic.ui.library.list.PlayingMark
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.oneuiproject.oneui.layout.ToolbarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The queue page against a player that keeps its queue (two played, the current song at 2, two added by the user at 3 and 4, the Tracks
 * tab after them): what a tap, a move, a removal and an undo send to playback.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class QueueActivityTest {

    private fun run(showHistory: Boolean = false, playing: Boolean = true, queue: List<Song> = QueueScreens.queue(), test: (QueueActivity, QueueScreens.LivePlayer) -> Unit) {
        Screens.prepare()
        val player = QueueScreens.LivePlayer(queue, 2, playing)
        QueueScreens.usePlayer(player)
        Screens.app().graph.settings[Keys.SHOW_QUEUE_HISTORY] = showHistory
        ActivityScenario.launch<QueueActivity>(Intent(Screens.app(), QueueActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected }
                Screens.settle(300)
                test(a, player)
            }
        }
    }

    private fun QueueActivity.list(): RecyclerView = findViewById(R.id.queue_list)

    private fun QueueActivity.row(title: String): View {
        val list = list()
        for (i in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(i)) as? QueueAdapter.RowHolder ?: continue
            if (holder.row?.track?.song?.title == title) return holder.itemView
        }
        error("no row $title on screen")
    }

    private fun action(view: View, label: String): Boolean {
        val info = AccessibilityNodeInfoCompat.obtain()
        ViewCompat.onInitializeAccessibilityNodeInfo(view, info)
        val id = info.actionList.firstOrNull { it.label == label }?.id ?: return false
        return ViewCompat.performAccessibilityAction(view, id, null)
    }

    private val songs get() = QueueScreens.queue()

    @Test
    fun theSongsStandUnderOneLineWithTheOrderAndTheCount() = run { a, _ ->
        val texts = Screens.texts(a.window.decorView)
        assertTrue(texts.toString(), texts.containsAll(listOf("In order", "3/${songs.size}")))
        assertTrue("no headings", texts.none { it in listOf("Now playing", "Next in queue", "Next from Tracks", "Clear", "Previously played") })
        assertTrue(texts.toString(), texts.any { it.first().isDigit() && it.endsWith(" min left") })
    }

    /** As in every other list: the mark lies on the cover, and the title keeps its colour. */
    @Test
    fun theSongPlayingNowIsMarkedOnItsCover() = run { a, _ ->
        val now = a.row(songs[2].title)
        val next = a.row(songs[3].title)
        assertTrue(now.findViewById<View>(R.id.queue_art_box).foreground is PlayingMark)
        assertFalse(next.findViewById<View>(R.id.queue_art_box).foreground is PlayingMark)
        assertEquals(
            next.findViewById<TextView>(R.id.queue_title).currentTextColor, now.findViewById<TextView>(R.id.queue_title).currentTextColor,
        )
    }

    @Test
    fun tappingALaterRowJumpsToIt() = run { a, player ->
        a.row(songs[6].title).performClick()
        Screens.settle(200)
        assertEquals(listOf("seek 6"), player.log)
    }

    @Test
    fun pausedATappedRowPlays() = run(playing = false) { a, player ->
        a.row(songs[6].title).performClick()
        Screens.settle(200)
        assertEquals(listOf("seek 6", "play"), player.log)
    }

    @Test
    fun pausedATappedPlayedRowPlaysToo() = run(showHistory = true, playing = false) { a, player ->
        a.list().scrollToPosition(0)
        Screens.settle(300)
        a.row(songs[0].title).performClick()
        Screens.settle(200)
        assertEquals(listOf("command QUEUE_REPLAY_HISTORY", "play"), player.log)
    }

    @Test
    fun tappingAPlayedRowPlaysItAgain() = run(showHistory = true) { a, player ->
        // The page opens at the song playing now; the songs played before are above it.
        assertTrue(Screens.texts(a.window.decorView).contains(songs[2].title))
        assertFalse(Screens.texts(a.window.decorView).contains(songs[0].title))
        a.list().scrollToPosition(0)
        Screens.settle(300)
        a.row(songs[0].title).performClick()
        Screens.settle(200)
        assertEquals(listOf("command QUEUE_REPLAY_HISTORY"), player.log)
    }

    @Test
    fun movingARowSendsOneMove() = run { a, player ->
        assertTrue(action(a.row(songs[3].title), "Move down"))
        Screens.settle(200)
        assertEquals(listOf("move 3 4"), player.log)
        // The rows follow the player: the two added songs swapped places.
        val user = (a.list().adapter as QueueAdapter).rowsOf(RowPlace.USER).map { it.song.title }
        assertEquals(listOf(songs[4].title, songs[3].title), user)
    }

    @Test
    fun theCurrentSongCannotBeRemovedOrMovedButOthersCan() = run { a, _ ->
        val now = a.row(songs[2].title)
        assertFalse(action(now, "Remove"))
        assertFalse(action(now, "Move down"))
        val other = a.row(songs[5].title)
        fun View.shows(id: Int) = findViewById<View>(id).isShown
        assertTrue("More, and no handle", other.shows(R.id.queue_more) && !other.shows(R.id.queue_handle))
        a.edit()
        assertTrue("edited, the handle and a check box", !other.shows(R.id.queue_more) && other.shows(R.id.queue_handle) && other.shows(R.id.queue_check))
        assertFalse("not for the song playing now", now.shows(R.id.queue_handle) || now.shows(R.id.queue_check))
    }

    private fun QueueActivity.edit() {
        assertTrue(findViewById<ToolbarLayout>(R.id.queue_frame).toolbar.menu.performIdentifierAction(R.id.queue_menu_edit, 0))
        Screens.settle(700)
    }

    /** A long press edits the queue with that song picked; a tap picks more; Remove takes them all out with one undo. */
    @Test
    fun pickedSongsAreRemovedTogether() = run { a, player ->
        assertTrue(a.row(songs[4].title).performLongClick())
        Screens.settle(700)
        val frame = a.findViewById<ToolbarLayout>(R.id.queue_frame)
        val actions = a.findViewById<BottomNavigationView>(R.id.edit_bar)
        assertTrue(frame.isActionMode && actions.isShown)
        a.row(songs[6].title).performClick()
        a.row(songs[2].title).performClick()
        Screens.settle(300)
        assertTrue("picked, not played", player.log.isEmpty())
        assertEquals(setOf(songs[4].title, songs[6].title), songs.map { it.title }.filter { t -> runCatching { a.row(t).isActivated }.getOrDefault(false) }.toSet())
        assertTrue(actions.menu.performIdentifierAction(R.id.edit_remove, 0) || actions.findViewById<View>(R.id.edit_remove).performClick())
        Screens.settle(500)
        assertEquals(listOf("command QUEUE_REMOVE_ENTRIES_WITH_UNDO"), player.log)
        val sent = player.sent.single()
        assertEquals(listOf(songs[4].videoId, songs[6].videoId), sent.getStringArrayList(SessionCommands.EXTRA_QUEUE_BULK_MEDIA_IDS))
        assertEquals(listOf("entry-4", "entry-6"), sent.getStringArrayList(SessionCommands.EXTRA_QUEUE_BULK_ENTRY_IDS))
        assertFalse("and the editing is over", frame.isActionMode)
    }

    @Test
    fun pickedSongsAreAddedOnAPageOfTheirOwn() = run { a, _ ->
        assertTrue(a.row(songs[4].title).performLongClick())
        Screens.settle(700)
        val actions = a.findViewById<BottomNavigationView>(R.id.edit_bar)
        assertTrue(actions.menu.performIdentifierAction(R.id.edit_add_to_playlist, 0) || actions.findViewById<View>(R.id.edit_add_to_playlist).performClick())
        Screens.settle(500)
        val next = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertEquals(AddToPlaylistActivity::class.java.name, next.component!!.className)
        assertFalse("and the editing is over", a.findViewById<ToolbarLayout>(R.id.queue_frame).isActionMode)
    }

    @Test
    fun backEndsTheEditingFirst() = run { a, _ ->
        a.edit()
        assertFalse("nothing is picked: no actions", a.findViewById<View>(R.id.edit_bar).isShown)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(500)
        assertFalse(a.isFinishing)
        assertFalse(a.findViewById<ToolbarLayout>(R.id.queue_frame).isActionMode)
        assertTrue(a.row(songs[5].title).findViewById<View>(R.id.queue_more).isShown)
    }

    @Test
    fun withNothingQueuedItSaysSoAndLeadsToTheSongs() = run(queue = emptyList()) { a, _ ->
        assertFalse(a.isFinishing)
        assertTrue(Screens.texts(a.window.decorView).containsAll(listOf("No songs in the queue", "Add songs")))
        assertFalse(a.list().isShown)
        a.findViewById<View>(R.id.queue_add_songs).performClick()
        val next = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertEquals(MainActivity::class.java.name, next.component!!.className)
        assertEquals(MainTab.TRACKS.id, next.getStringExtra(MainActivity.EXTRA_TAB))
        assertTrue(a.isFinishing)
    }

    /** Unfolded, the full player keeps its own queue ready under the page: it leaves the word to the page that is seen. */
    @Test
    @Config(sdk = [36], qualifiers = Screens.UNFOLDED)
    fun unfoldedTheUndoStandsRightOverTheMiniPlayer() = run { a, _ ->
        a.graph.runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice("t1", "${songs[5].title} removed")
        Screens.settle(900)
        fun top(view: View) = IntArray(2).also(view::getLocationInWindow)[1]
        val said = a.window.decorView.findViewById<View>(com.google.android.material.R.id.snackbar_content_layout)
        val gap = top(a.findViewById(R.id.mini_player)) - (top(said) + said.height)
        assertTrue("$gap px over the mini player", gap in 0..(40 * a.resources.displayMetrics.density).toInt())
    }

    @Test
    fun removingARowOffersUndoUntilThePlayerWithdrawsIt() = run { a, player ->
        assertTrue(action(a.row(songs[5].title), "Remove"))
        Screens.settle(200)
        assertEquals(listOf("command QUEUE_REMOVE_WITH_UNDO"), player.log)
        a.graph.runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice("t1", "${songs[5].title} removed")
        Screens.settle(500)
        val undo = a.window.decorView.findViewById<TextView>(com.google.android.material.R.id.snackbar_action)
        assertEquals("Undo", undo.text.toString())
        undo.performClick()
        Screens.settle(200)
        assertEquals("command QUEUE_UNDO", player.log.last())
        a.graph.runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = null
        Screens.settle(800)
        assertFalse(Screens.texts(a.window.decorView).contains("${songs[5].title} removed"))
    }

    @Test
    fun theMenuClearsTheSongsTheUserAdded() = run { a, player ->
        val menu = a.findViewById<ToolbarLayout>(R.id.queue_frame).toolbar.menu
        assertTrue(menu.findItem(R.id.queue_menu_clear_added).isVisible)
        assertTrue(menu.performIdentifierAction(R.id.queue_menu_clear_added, 0))
        Screens.settle(200)
        assertEquals(listOf("command QUEUE_CLEAR_WITH_UNDO"), player.log)
    }

    @Test
    fun theToolbarMenuHoldsShuffleHistoryAndClear() = run { a, _ ->
        val menu = a.findViewById<ToolbarLayout>(R.id.queue_frame).toolbar.menu
        assertNotNull("Shuffle", menu.findItem(R.id.queue_menu_shuffle))
        val history = menu.findItem(R.id.queue_menu_history)
        assertEquals("Show played songs", history?.title.toString())
        assertTrue("Clear queue, with songs after the current one", menu.findItem(R.id.queue_menu_clear).isEnabled)
    }

    @Test
    fun talkBackCanPutARowOfTheListIntoNextInQueue() = run { a, player ->
        val label = if (a.graph.settings[Keys.SWIPE_TO_PLAY_NEXT]) "Play next" else "Add to queue"
        // A row the user added is in Next in queue already.
        assertFalse(action(a.row(songs[3].title), label))
        assertTrue(action(a.row(songs[5].title), label))
        Screens.settle(200)
        assertEquals(listOf("command QUEUE_MOVE_TO_USER"), player.log)
    }

    // A row's menu.

    private fun QueueActivity.menuOf(title: String): List<String> {
        assertTrue(row(title).findViewById<View>(R.id.queue_more).performClick())
        Screens.settle(800)
        return PopupMenus.labels()
    }

    private fun QueueActivity.said() = window.decorView.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.text?.toString()

    @Test
    fun aRowsMenuNamesOnlyTheMovesThereAre() = run { a, _ ->
        fun moves(i: Int): List<String> {
            return a.menuOf(songs[i].title).filter { it == "Play next" || it == "Add to queue" || it == "Move to end" }.also { PopupMenus.close() }
        }
        assertEquals("next already", listOf("Move to end"), moves(3))
        assertEquals("last of Next in queue", listOf("Play next"), moves(4))
        assertEquals("the Tracks tab's", listOf("Play next", "Add to queue"), moves(5))
        assertEquals("once more", listOf("Play next", "Add to queue"), moves(2))
    }

    @Test
    fun aSongOnThePhoneLeadsToItsPagesInOneUisOrderAndIsRemoved() = run { a, player ->
        val labels = a.menuOf(songs[5].title)
        assertEquals(listOf("Add to playlist", "Remove from queue", "Share", "Details", "Go to album", "Go to artist"), labels.filter { it in labels.take(6) })
        assertTrue("what only this app can do comes after: $labels", labels.drop(6).containsAll(listOf("Start radio", "Play next", "Add to queue")))
        PopupMenus.pick("Remove from queue")
        assertEquals(listOf("command QUEUE_REMOVE_WITH_UNDO"), player.log)
    }

    /** By name alone the first of two copies was moved. */
    @Test
    fun theMenuMovesItsOwnRowThoughTheSongIsQueuedTwice() = movesTheSecondOfTwo(noDuplicates = true)

    /** Without "No duplicates in queue" a third copy was added. */
    @Test
    fun itMovesItWithDuplicatesAllowedToo() = movesTheSecondOfTwo(noDuplicates = false)

    private fun movesTheSecondOfTwo(noDuplicates: Boolean) {
        val twice = songs.toMutableList().also { it[6] = it[4].copy(queueEntryId = "entry-6", queueTier = QueueTier.CONTEXT, title = "The second one") }
        run(queue = twice) { a, player ->
            a.graph.settings[Keys.NO_DUPLICATES_IN_QUEUE] = noDuplicates
            a.menuOf("The second one")
            PopupMenus.pick("Play next")
            assertEquals(listOf("command QUEUE_MOVE_TO_USER"), player.log)
            val args = player.sent.single()
            assertEquals(6, args.getInt(SessionCommands.EXTRA_QUEUE_MOVE_INDEX))
            assertEquals("entry-6", args.getString(SessionCommands.EXTRA_QUEUE_MOVE_ENTRY))
            assertTrue(args.getBoolean(SessionCommands.EXTRA_QUEUE_MOVE_NEXT))
            assertEquals("Plays next", a.said())
            assertFalse("this is the queue", a.window.decorView.findViewById<View>(com.google.android.material.R.id.snackbar_action).isShown)
        }
    }

    @Test
    fun moveToEndSaysSo() = run { a, player ->
        a.menuOf(songs[3].title)
        PopupMenus.pick("Move to end")
        assertFalse(player.sent.single().getBoolean(SessionCommands.EXTRA_QUEUE_MOVE_NEXT, true))
        assertEquals("Moved to the end", a.said())
    }

    /** The row under the handle must not take a finger resting on it for a long press of its own. */
    @Test
    fun aHandleHeldStillDragsAndPicksNothing() = run { a, player ->
        a.edit()
        val handle = a.row(songs[5].title).findViewById<View>(R.id.queue_handle)
        val at = IntArray(2).also(handle::getLocationInWindow)
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0] + handle.width / 2f, at[1] + handle.height / 2f, 0)
            .also { a.window.decorView.dispatchTouchEvent(it); it.recycle() }
        touch(MotionEvent.ACTION_DOWN)
        Screens.settle(1500)
        assertTrue("no menu", PopupMenus.labels().isEmpty())
        touch(MotionEvent.ACTION_UP)
        Screens.settle(500)
        assertTrue(PopupMenus.labels().isEmpty())
        assertEquals("nothing played, nothing moved", emptyList<String>(), player.log)
        assertFalse("nor picked", a.row(songs[5].title).isActivated)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(500)
        // Let go, the row is a row again.
        assertTrue(a.menuOf(songs[5].title).isNotEmpty())
    }
}
