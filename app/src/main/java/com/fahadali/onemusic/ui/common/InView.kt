package com.fahadali.onemusic.ui.common

import android.view.View
import android.view.ViewTreeObserver
import androidx.core.view.isVisible

/**
 * Keeps what a page shows in its list's place (a message, the spinner) where it belongs ([EmptyStateView.DOWN]) in what can be seen of the page:
 * between the foot of [bar], which moves as a large header opens and closes, and the top of [floor], the mini player. The page's content
 * keeps its height under an open header and is pushed down by it, so the content's own middle can lie behind the mini player. Where the room
 * is too small (large text, a phone on its side), [close] is asked once to close the header.
 */
fun View.standBetween(bar: View, floor: View, close: () -> Unit) {
    val here = IntArray(2)
    fun top(view: View): Int {
        view.getLocationInWindow(here)
        return here[1]
    }
    var asked = false
    val place = ViewTreeObserver.OnPreDrawListener {
        val page = parent as? View
        if (page != null && isVisible && height > 0) {
            val top = top(page)
            val from = maxOf(top, if (bar.isShown) top(bar) + bar.height else top)
            val to = if (floor.isShown && floor.height > 0) top(floor) else rootView.height
            val room = to - from
            if (room < height && !asked) {
                asked = true
                close()
            }
            val y = (from + ((room - height) * EmptyStateView.DOWN).toInt().coerceAtLeast(0) - top - this.top).toFloat()
            if (translationY != y) translationY = y
        }
        true
    }
    if (isAttachedToWindow) viewTreeObserver.addOnPreDrawListener(place)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnPreDrawListener(place)
        override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnPreDrawListener(place)
    })
}
