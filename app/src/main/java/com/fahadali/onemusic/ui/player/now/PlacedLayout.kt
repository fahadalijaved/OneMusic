package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

/** Lays each of its children out exactly where it is told to ([put]); one that has no place is not laid out at all. */
open class PlacedLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {

    /** Where a child stands in this layout. */
    private class Place(val at: Rect = Rect()) : LayoutParams(0, 0)

    /** [child] stands at [box], seen from this layout's own place on the page ([left], [top]). */
    fun put(child: View, box: Box?, left: Float = 0f, top: Float = 0f) {
        val at = (child.layoutParams as Place).at
        val l = ((box?.left ?: 0f) - left).roundToInt()
        val t = ((box?.top ?: 0f) - top).roundToInt()
        val r = ((box?.right ?: 0f) - left).roundToInt()
        val b = ((box?.bottom ?: 0f) - top).roundToInt()
        if (at.left == l && at.top == t && at.right == r && at.bottom == b) return
        at.set(l, t, r, b)
        // Within a pass that lays the page out: this layout's own size may be what it was, its children's places are not.
        forceLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val at = (child.layoutParams as Place).at
            child.measure(exactly(at.width()), exactly(at.height()))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val at = (child.layoutParams as Place).at
            child.layout(at.left, at.top, at.right, at.bottom)
        }
    }

    protected fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

    override fun shouldDelayChildPressedState() = false
    override fun checkLayoutParams(p: LayoutParams?) = p is Place
    override fun generateDefaultLayoutParams(): LayoutParams = Place()
    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams = Place()
    override fun generateLayoutParams(p: LayoutParams?): LayoutParams = Place()
}
