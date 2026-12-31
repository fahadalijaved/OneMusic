package com.fahadali.onemusic.ui.shelf

import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.OrientationHelper
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * Where a sideways list's cards come to rest: a card's start on the list's padded start (where the shelf's heading starts), in
 * either reading direction. At the end of the list nothing is pulled back: the last card may rest wherever the end leaves it.
 */
internal object StartAlign {

    fun distance(layout: RecyclerView.LayoutManager, target: View): IntArray {
        val out = IntArray(2)
        if (!layout.canScrollHorizontally()) return out
        val helper = OrientationHelper.createHorizontalHelper(layout)
        out[0] = if (layout.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            helper.getDecoratedEnd(target) - helper.endAfterPadding
        } else {
            helper.getDecoratedStart(target) - helper.startAfterPadding
        }
        return out
    }

    fun snapView(layout: RecyclerView.LayoutManager): View? {
        val linear = layout as? LinearLayoutManager ?: return null
        if (linear.childCount == 0) return null
        // At the very end: no snapping back from it.
        if (linear.findLastCompletelyVisibleItemPosition() == linear.itemCount - 1) return null
        val helper = OrientationHelper.createHorizontalHelper(layout)
        val rtl = layout.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var best: View? = null
        var bestDistance = Int.MAX_VALUE
        for (i in 0 until linear.childCount) {
            val child = linear.getChildAt(i) ?: continue
            val d = if (rtl) helper.getDecoratedEnd(child) - helper.endAfterPadding else helper.getDecoratedStart(child) - helper.startAfterPadding
            if (kotlin.math.abs(d) < bestDistance) {
                bestDistance = kotlin.math.abs(d)
                best = child
            }
        }
        return best
    }
}

/** Card shelves: a fling goes as far as its speed takes it, then a card's start settles on the shelf's start. */
class StartSnapHelper : LinearSnapHelper() {
    override fun calculateDistanceToFinalSnap(layoutManager: RecyclerView.LayoutManager, targetView: View): IntArray =
        StartAlign.distance(layoutManager, targetView)

    override fun findSnapView(layoutManager: RecyclerView.LayoutManager): View? = StartAlign.snapView(layoutManager)
}

/** Quick picks: one column (one page) per fling, its start on the shelf's start. */
class StartPagerSnapHelper : PagerSnapHelper() {
    override fun calculateDistanceToFinalSnap(layoutManager: RecyclerView.LayoutManager, targetView: View): IntArray =
        StartAlign.distance(layoutManager, targetView)

    override fun findSnapView(layoutManager: RecyclerView.LayoutManager): View? = StartAlign.snapView(layoutManager)
}
