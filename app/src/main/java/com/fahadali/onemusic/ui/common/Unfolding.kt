package com.fahadali.onemusic.ui.common

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import com.fahadali.onemusic.ui.player.motion.Ease

/**
 * Parts of a page that come and go in their own height, fading, while the rest makes way for them evenly: what is over or under them never
 * hops. A part that is turned round in the middle goes on from where it is.
 */
class Unfolding(private val ms: Long = 250) {
    /** Whether they move now; else they are simply there or not. */
    var moves = false

    private class Part(val margin: Int, var shown: Boolean, var open: Float) {
        var going: ValueAnimator? = null
    }

    private val parts = HashMap<View, Part>()

    fun show(view: View, shown: Boolean) {
        val lp = view.layoutParams as ViewGroup.MarginLayoutParams
        val part = parts.getOrPut(view) { Part(lp.topMargin, view.isVisible, if (view.isVisible) 1f else 0f) }
        if (part.shown == shown) return
        part.shown = shown
        val running = part.going
        part.going = null
        running?.cancel()
        val parent = view.parent as? View
        if (!moves || parent == null || !parent.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return rest(view, part)
        val whole = heightOf(view, parent)
        view.isVisible = true
        part.going = ValueAnimator.ofFloat(part.open, if (shown) 1f else 0f).apply {
            duration = ms
            interpolator = Ease.SOFT
            addUpdateListener {
                part.open = it.animatedValue as Float
                lp.height = (whole * part.open).toInt()
                lp.topMargin = (part.margin * part.open).toInt()
                view.alpha = part.open
                view.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (part.going !== animation) return
                    part.going = null
                    rest(view, part)
                }
            })
            // Its first moment at once: made visible it would be there whole for a frame.
            setCurrentFraction(0f)
            start()
        }
    }

    private fun rest(view: View, part: Part) {
        part.open = if (part.shown) 1f else 0f
        val lp = view.layoutParams as ViewGroup.MarginLayoutParams
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        lp.topMargin = part.margin
        view.alpha = 1f
        view.isVisible = part.shown
        view.requestLayout()
    }

    /** As high as it is with all it holds. */
    private fun heightOf(view: View, parent: View): Int {
        val lp = view.layoutParams as ViewGroup.MarginLayoutParams
        val room = parent.width - parent.paddingLeft - parent.paddingRight - lp.leftMargin - lp.rightMargin
        val kept = lp.height
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
        view.measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        lp.height = kept
        return view.measuredHeight
    }
}
