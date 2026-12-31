package com.fahadali.onemusic.ui.shell

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.core.view.children
import androidx.fragment.app.SeslFragmentTransitionHelper
import com.google.android.material.snackbar.Snackbar

/**
 * What lies under the first opened page: the tabs with their header, or the search page. It moves as the One UI fragment library moves a
 * page under another one ([SeslFragmentTransitionHelper], whose times these are): a third of the width to the side as the page comes,
 * gone from sight in the first moment of that, and back the same way. With the finger of the back gesture it goes evenly.
 *
 * While pages are open it is not drawn, not read out and takes no focus. [stage] holds it beside what stands still ([stays]).
 */
@SuppressLint("RestrictedApi")
class PageGround(private val stage: ViewGroup, private val stays: Set<Int>) {

    /** How far to the side it is, 1 a third of the width; and how much of it can be seen. */
    private var aside = 0f
    private var seen = 1f
    private var running: Animator? = null

    /** Its views while they are out of reach, each with what gives it back: a view may have been closed to TalkBack before. */
    private var away: List<() -> Unit> = emptyList()

    // A message at the foot of a tab is not of the tab's page: it stays until its time is over.
    private fun views(): List<View> = stage.children.filter { it.id !in stays && it !is Snackbar.SnackbarLayout }.toList()

    /** A page comes over it. */
    fun go(moves: Boolean) {
        reach(false)
        run(moves, 1f, 0f, SeslFragmentTransitionHelper.getDepthInDuration(), COMING)
    }

    /** The last page goes off it. */
    fun comeBack(moves: Boolean) {
        reach(true)
        run(moves, 0f, 1f, SeslFragmentTransitionHelper.getDepthOutDuration(), GOING)
    }

    /** The back gesture has gone [progress] of its way with the last page. */
    fun follow(progress: Float) {
        running?.cancel()
        at(way(progress) * SeslFragmentTransitionHelper.getDepthOutDuration())
    }

    /** The gesture was called off: back as it came, in the time it had come so far. */
    fun goAgain() {
        running?.cancel()
        val from = (1f - aside) * SeslFragmentTransitionHelper.getDepthOutDuration()
        running = ValueAnimator.ofFloat(from, 0f).apply {
            duration = from.toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { at(it.animatedValue as Float) }
            start()
        }
    }

    /** The way back [ms] after it began, at an even pace. */
    private fun at(ms: Float) = pose(1f - ms / SeslFragmentTransitionHelper.getDepthOutDuration(), (ms / SeslFragmentTransitionHelper.getAlphaDuration()).coerceIn(0f, 1f))

    private fun run(moves: Boolean, to: Float, shows: Float, ms: Int, curve: Interpolator) {
        running?.cancel()
        running = null
        if (!moves || !ValueAnimator.areAnimatorsEnabled()) return pose(to, shows)
        // As it stands before the first step: something of it may have been put in its place meanwhile.
        pose(aside, seen)
        running = AnimatorSet().apply {
            playTogether(
                ValueAnimator.ofFloat(aside, to).apply {
                    duration = ms.toLong()
                    interpolator = curve
                    addUpdateListener { pose(it.animatedValue as Float, seen) }
                },
                ValueAnimator.ofFloat(seen, shows).apply {
                    duration = SeslFragmentTransitionHelper.getAlphaDuration().toLong()
                    interpolator = LinearInterpolator()
                    addUpdateListener { pose(aside, it.animatedValue as Float) }
                },
            )
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (running === animation) running = null
                }
            })
            start()
        }
    }

    private fun pose(aside: Float, seen: Float) {
        this.aside = aside
        this.seen = seen
        val by = -SHARE * stage.width * aside * if (stage.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
        for (view in views()) {
            view.translationX = by
            view.alpha = seen
        }
    }

    private fun reach(on: Boolean) {
        away.forEach { giveBack -> giveBack() }
        away = if (on) emptyList() else views().map(::putAway)
    }

    /** Takes [view] out of reach; what is returned gives it back. */
    private fun putAway(view: View): () -> Unit {
        val read = view.importantForAccessibility
        val group = view as? ViewGroup
        val focus = group?.descendantFocusability ?: 0
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.clearFocus()
        group?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        return {
            view.importantForAccessibility = read
            group?.descendantFocusability = focus
        }
    }

    companion object {
        private const val SHARE = 0.33f
        private val COMING = PathInterpolator(0.22f, 0.5f, 0f, 1f)
        private val GOING = PathInterpolator(0.22f, 0.25f, 0f, 1f)

        /** How far a page has come for so much of the gesture: evenly to the middle, and then only little more. */
        fun way(progress: Float): Float {
            val gone = progress.coerceIn(0f, 1f)
            return if (gone <= HALF) gone else HALF + (gone - HALF) / HALF * (MOST - HALF)
        }

        private const val HALF = 0.5f
        private const val MOST = 0.6f
    }
}
