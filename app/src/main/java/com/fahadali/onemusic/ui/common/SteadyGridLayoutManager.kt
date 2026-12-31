package com.fahadali.onemusic.ui.common

import android.content.Context
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * A grid that stays where it is when it is laid out again under a header (a list with room at its top that its rows run behind).
 *
 * The library's own does not when a row ends exactly where that room does, as after a jump to a letter: it takes that row to hold on
 * to, then finds it is out of sight and brings it in, so the list goes back a row at every layout. A pixel's difference keeps it off
 * that line.
 */
class SteadyGridLayoutManager(context: Context, spanCount: Int) : GridLayoutManager(context, spanCount) {

    override fun onLayoutChildren(recycler: RecyclerView.Recycler, state: RecyclerView.State) {
        if (paddingTop > 0 && (0 until childCount).any { i -> getChildAt(i)?.let(::getDecoratedBottom) == paddingTop }) offsetChildrenVertical(-1)
        super.onLayoutChildren(recycler, state)
    }

    /** [leaveTopRoom] for [list]. */
    fun setTopRoom(list: RecyclerView, room: Int) = list.leaveTopRoom(room)
}

/**
 * Leaves [room] pixels free at the top of a list. A list at its top stays at its top, and one scrolled down keeps the same row the same
 * way below the room. A list with nothing laid out yet needs neither: a place asked for is measured from the new room.
 */
fun RecyclerView.leaveTopRoom(room: Int) {
    if (paddingTop == room) return
    val rows = layoutManager as? LinearLayoutManager
    val first = rows?.findFirstVisibleItemPosition()?.takeIf { it != RecyclerView.NO_POSITION }?.let(rows::findViewByPosition)
    val at = first?.let { rows.getPosition(it) to rows.getDecoratedTop(it) - paddingTop }
    val atTop = !canScrollVertically(-1)
    updatePadding(top = room)
    if (at != null) if (atTop) rows.scrollToPositionWithOffset(0, 0) else rows.scrollToPositionWithOffset(at.first, at.second)
}
