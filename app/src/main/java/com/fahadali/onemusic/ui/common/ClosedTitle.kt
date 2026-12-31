package com.fahadali.onemusic.ui.common

import android.view.ViewTreeObserver
import androidx.recyclerview.widget.RecyclerView
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * The page opens with its large title closed, as One UI's settings pages do; it can still be pulled open. While the rows of [list] are laid
 * out for the first time the title can open again, so it is closed after each of the first layouts, as long as the list is at its top.
 */
fun ToolbarLayout.opensClosed(list: RecyclerView) {
    setExpanded(false, false)
    var passes = 0
    list.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
        override fun onGlobalLayout() {
            val alive = list.isAttachedToWindow
            if (alive && !list.canScrollVertically(-1) && passes < CLOSED_PASSES) setExpanded(false, false)
            if (!alive || ++passes > CLOSED_PASSES) list.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(this)
        }
    })
}

/** How many of the first layouts the title is closed after. */
private const val CLOSED_PASSES = 3
