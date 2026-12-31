package com.fahadali.onemusic.ui.shelf

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Holds a sideways scroller (a carousel, the chips row) inside a page that itself moves sideways (the main screen's swipeable tabs)
 * and up and down (the page's list), so each gesture goes to the one it is meant for:
 *
 *  - when a finger comes down on the scroller, the containers above are asked not to take the gesture;
 *  - once it has moved past the touch slop, a mostly vertical gesture is handed back (the page scrolls), and so is a sideways one
 *    the scroller cannot follow any further that way (at its first or last card: the tabs swipe instead);
 *  - a sideways gesture the scroller can follow stays with it, so a carousel never turns the tab by accident.
 *
 * A gesture handed back is also kept from the scroller (it would otherwise start a sideways drag of its own on a diagonal move and
 * hold on to it): the guard takes it until a container above takes it over. The scroller is its only child.
 */
class NestedScrollGuard @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var decided = false
    private var handedBack = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                decided = false
                handedBack = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (!decided) decide(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> decided = false
        }
        return handedBack
    }

    // Only reached for a gesture handed back: held (nothing done with it) until the page or the tabs take it.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = handedBack

    private fun decide(e: MotionEvent) {
        val dx = e.x - downX
        val dy = e.y - downY
        if (abs(dx) <= slop && abs(dy) <= slop) return
        decided = true
        val child: View? = getChildAt(0)
        handedBack = when {
            child == null -> true
            // Up or down: the page's own scroll.
            abs(dy) > abs(dx) -> true
            // Sideways, as far as the scroller goes: the tabs. (The content moves the other way to the finger.)
            !child.canScrollHorizontally(if (dx < 0) 1 else -1) -> true
            else -> false
        }
        parent?.requestDisallowInterceptTouchEvent(!handedBack)
    }
}
