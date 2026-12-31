package com.fahadali.onemusic.ui.shell

import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** How far a tab's list is from its top, as far as the header over it cares. */
object PageTop {

    /** The pixels [list] is scrolled from its top; [range] once that is more, or its first row is long gone. */
    fun offsetOf(list: RecyclerView, range: Int): Int {
        if (range <= 0 || list.childCount == 0) return 0
        val first = list.findViewHolderForAdapterPosition(0)?.itemView ?: return range
        val top = list.layoutManager?.getDecoratedTop(first) ?: return range
        return (list.paddingTop - top).coerceIn(0, range)
    }
}

/** Pulled to refresh, the spinner comes out from under a header [room] pixels high. */
fun SwipeRefreshLayout.keepUnder(room: Int) {
    val out = (SPINNER_REST_DP * resources.displayMetrics.density).toInt()
    setProgressViewOffset(false, room - progressCircleDiameter, room + out)
}

/** How far under the header the spinner rests while it turns. */
private const val SPINNER_REST_DP = 24
