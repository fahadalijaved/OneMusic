package com.fahadali.onemusic.ui.shell

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.SeslFragmentTransactionAnimationSet
import androidx.lifecycle.Lifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.flow.StateFlow

/**
 * The pages opened over the main screen's tabs: an album, an artist, a playlist, a page of YouTube Music, the downloads. As in One UI 9.5's
 * own apps they are not screens of their own: they lie over the tabs (or over the search they were found with), under the floating bar and
 * the player's sheet and beside the side menu, which all stand still while a page comes and goes.
 *
 * The pages are fragments in [container], each a step of the fragment manager's back stack, so they are there again after a fold, a
 * turn or a restart. The One UI fragment library moves them (its own animations for a page that is opened and closed, and the back gesture
 * with the finger); what lies under the first page is no fragment and is moved to the same measure by [PageGround].
 */
class OpenedPages(
    private val activity: MainActivity,
    private val container: ViewGroup,
    private val ground: PageGround,
    val miniPlayer: MiniPlayerView,
    val editBar: BottomNavigationView,
    /** The room the floating bar takes of a page's foot. */
    val bottomRoom: StateFlow<Int>,
    private val screen: Screen,
) {
    /** What the main screen does about its pages. */
    interface Screen {
        /** A page is about to open: what cannot stay under it ends. */
        fun beforePage()

        /** Pages were opened or closed. */
        fun onPages()

        /** Another page shows, or the one that shows has songs to play now, or none any more. */
        fun onPlayable()

        /** On the page that shows, songs begin to be picked, or no longer are. */
        fun onSelecting(on: Boolean)

        /** The page that shows has come to rest. */
        fun onSettled()

        /** A page's frame was made, and the library has set the window up for it as for a screen of its own. */
        fun onFrameMade()
    }

    private val fm = activity.supportFragmentManager
    private val motion =
        if (activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) SeslFragmentTransactionAnimationSet.HorizontalForRTL
        else SeslFragmentTransactionAnimationSet.Horizontal

    /** How many pages lie over each other. */
    private val count: Int get() = fm.backStackEntryCount

    /** The page that shows; null: the tabs do. */
    val top: OpenedPage? get() = at(count - 1)

    val any: Boolean get() = count > 0

    val selecting: Boolean get() = top?.selecting == true

    /** Pages go without a movement now. */
    var still = false
        private set

    /** A page asked for while the screen was away (what it is of was still being looked up). */
    private var waiting: PageAddress? = null

    /** The back gesture has hold of the page. */
    private var held = false

    /** That page is the last: what lies under it moves with it. */
    private var last = false

    /** Back, on a page. It is asked before the search and the tabs are, and after the player's sheet, a selection on a tab and the side menu. */
    val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            val top = top ?: return
            held = !top.holdsBack && top.seslIsPredictiveBackEnabled()
            if (!held) return
            last = count == 1
            fm.seslHandleOnBackStarted(backEvent)
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            if (!held) return
            fm.seslHandleOnBackProgressed(backEvent)
            if (last) ground.follow(backEvent.progress)
        }

        override fun handleOnBackCancelled() {
            if (!held) return
            fm.seslHandleOnBackCancelled()
            held = false
            if (last) ground.goAgain()
            changed()
        }

        override fun handleOnBackPressed() {
            val top = top
            if (!held && top?.holdsBack == true) return top.onBack()
            if (!held) last = count == 1
            fm.seslHandleOnBackPressed()
            held = false
            changed()
            if (last) ground.comeBack(moves())
        }
    }

    init {
        // Over whatever the bar at the top of the frame lifts to, under the floating bar.
        container.translationZ = OVER_GROUND
        // The bar at the top of the main screen's frame takes every pull that begins where it stands, seen or not: not one on a page over it.
        (container.layoutParams as CoordinatorLayout.LayoutParams).behavior = object : CoordinatorLayout.Behavior<View>() {
            override fun blocksInteractionBelow(parent: CoordinatorLayout, child: View) = any
        }
        // The frame keeps clear of the status bar for its own toolbar; a page reaches up to the top of the screen.
        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).top
            if ((v.layoutParams as ViewGroup.MarginLayoutParams).topMargin != -top) v.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = -top }
            insets
        }
        fm.addOnBackStackChangedListener(::changed)
    }

    /** The screen is set up; made again (a fold, a restart) it has its pages already. */
    fun start() {
        if (!any) return
        ground.go(moves = false)
        changed()
    }

    private fun at(index: Int): OpenedPage? = if (index < 0) null else fm.findFragmentByTag(TAG + index) as? OpenedPage

    private fun moves() = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    /** Opens [page] over what shows. [alone]: the pages opened before close, unseen. */
    fun open(page: PageAddress, alone: Boolean = false) {
        if (fm.isStateSaved) {
            waiting = page
            return
        }
        screen.beforePage()
        if (alone && top?.address != page) closeAll(moves = false)
        fm.executePendingTransactions()
        val under = top
        if (under?.address == page) return
        val n = count
        val moves = moves()
        val come = if (moves) motion.enter else R.anim.none
        val go = if (moves) motion.exit else R.anim.none
        fm.beginTransaction().setReorderingAllowed(true).setCustomAnimations(come, go, motion.popEnter, motion.popExit).apply {
            if (under != null) hide(under).setMaxLifecycle(under, Lifecycle.State.STARTED)
            // Its view goes; closing this page makes it again, two pages before it is needed.
            at(n - 1 - KEPT_UNDER)?.let(::detach)
            add(container.id, page.fragment(), TAG + n)
        }.addToBackStack(null).commit()
        fm.executePendingTransactions()
        if (n == 0) ground.go(moves)
    }

    /** What was asked for while the screen was away. */
    fun openWaiting() {
        val page = waiting ?: return
        waiting = null
        open(page)
    }

    /** Closes [page], and whatever lies over it. It may be asked for in the middle of the fragments' own work, so it is done after that. */
    fun close(page: OpenedPage) {
        container.post {
            val index = (0 until count).firstOrNull { at(it) === page } ?: return@post
            closeFrom(index, moves())
        }
    }

    /** Back to the nearest page that is [wanted], through pages that are all [passed]; false: there is none. */
    fun backTo(wanted: (PageAddress) -> Boolean, passed: (PageAddress) -> Boolean): Boolean {
        for (index in count - 1 downTo 0) {
            val page = at(index)?.address ?: return false
            if (wanted(page)) {
                closeFrom(index + 1, moves())
                return true
            }
            if (!passed(page)) return false
        }
        return false
    }

    /** Back to what lies under the pages. */
    fun closeAll(moves: Boolean) = closeFrom(0, moves && moves())

    private fun closeFrom(index: Int, moves: Boolean) {
        if (index !in 0 until count || fm.isStateSaved) return
        still = !moves
        fm.popBackStackImmediate(fm.getBackStackEntryAt(index).id, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        still = false
        if (index == 0) ground.comeBack(moves)
    }

    private fun changed() {
        // While the gesture has hold of a page nothing is decided.
        if (held) return
        back.isEnabled = any
        screen.onPages()
        screen.onPlayable()
    }

    fun onPlayable() = screen.onPlayable()

    fun onSelecting(on: Boolean) = screen.onSelecting(on)

    fun onSettled() = screen.onSettled()

    fun onFrameMade() = screen.onFrameMade()

    companion object {
        /**
         * Whether the page follows the finger of the back gesture. The One UI fragment library can do it; One UI 9.5's music app has it off
         * on each of its pages: nothing moves until the finger is let go.
         */
        const val FOLLOWS_FINGER = false

        private const val TAG = "page:"

        /** So many pages under the one that shows keep their views. */
        private const val KEPT_UNDER = 2

        /** Over the bars at the top of the main screen's frame (three steps at most), and what floats over the pages one step more. */
        private const val OVER_GROUND = 4f
        const val OVER_PAGES = 5f
    }
}

/** Opens [page] on the main screen: over what is there; from another screen (the queue, the settings) by going back to the main one. */
fun Activity.openPage(page: PageAddress) {
    if (this is MainActivity) pages.open(page) else startActivity(page.intent(this))
}
