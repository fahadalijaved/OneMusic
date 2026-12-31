package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import dev.oneuiproject.oneui.widget.RoundedRecyclerView
import kotlin.math.abs

/**
 * A page's list that runs behind the header and the floating bar, with what One UI 9.5's lists do there and the library's do not yet:
 *
 * - Its go-to-top button stands [BUTTON_OVER_DP] over the bar, and the last row ends over the button ([setRooms]).
 * - A finger dragged on after a long press, to pick more rows, scrolls the list at the header and at the bar, not under them; only once it
 *   has been between the two, and not while it moves mostly sideways. Given up by the system, the drag ends as if the finger had left.
 * - A row half behind the header or the bar comes out as TalkBack goes to it.
 */
class MusicList @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : RoundedRecyclerView(context, attrs) {

    /** What the header and the floating bar take of the list, in pixels. */
    private var topRoom = 0
    private var bottomRoom = 0

    /** Rows are being picked by dragging on. */
    private var picking = false
    private var free = false
    private var fromX = 0f
    private var fromY = 0f
    private val edge = ThemeColors.dp(context, EDGE_DP)

    /** The header takes [top], the floating bar with what is under it [bottom]. */
    fun setRooms(top: Int, bottom: Int) {
        topRoom = top
        bottomRoom = bottom
        if (!picking) scrollAtTheBars(true)
    }

    /** A long press has begun to pick rows: the finger may go on over more of them. */
    fun startPicking() {
        picking = true
        free = false
        scrollAtTheBars(false)
        // The library keeps its state from the touch that started it; without one it has none to keep.
        runCatching { seslStartLongPressMultiSelection() }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fromX = ev.x
                fromY = ev.y
            }
            MotionEvent.ACTION_MOVE -> if (picking) {
                if (ev.y > topRoom + edge && ev.y < height - bottomRoom - edge) free = true
                scrollAtTheBars(free && abs(ev.x - fromX) <= 2 * abs(ev.y - fromY))
            }
            MotionEvent.ACTION_UP -> letGo()
            MotionEvent.ACTION_CANCEL -> if (picking) {
                letGo()
                val up = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_UP }
                super.dispatchTouchEvent(up)
                up.recycle()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun letGo() {
        if (!picking) return
        picking = false
        scrollAtTheBars(true)
    }

    private fun scrollAtTheBars(on: Boolean) {
        seslSetHoverTopPadding(if (on) topRoom else 0)
        seslSetHoverBottomPadding(if (on) bottomRoom else 0)
    }

    override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED && scrollState == SCROLL_STATE_IDLE) {
            val over = child.top - topRoom
            val under = child.bottom - (height - bottomRoom)
            val by = if (over < 0) over else if (under > 0) minOf(under, over) else 0
            if (by != 0) smoothScrollBy(0, by)
        }
        return super.onRequestSendAccessibilityEvent(child, event)
    }

    companion object {
        /** The button's foot over the bar, and the last row's end over the button's foot. */
        const val BUTTON_OVER_DP = 8f
        const val END_OVER_BUTTON_DP = 48f

        /** How near the header or the bar a dragging finger scrolls the list. */
        private const val EDGE_DP = 25f
    }
}
