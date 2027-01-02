package com.fahadali.onemusic.ui.common

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import androidx.core.view.isVisible
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.fahadali.onemusic.R

/**
 * Shows this or hides it, as a page does with its parts while it loads: what comes fades in where it stands, so that songs never cut in
 * over the spinner; what goes is gone at once, something else has its place.
 */
fun View.present(on: Boolean) {
    if (on == isVisible) return
    animate().cancel()
    alpha = 1f
    isVisible = on
    if (!on || !isShown || !ValueAnimator.areAnimatorsEnabled()) return
    alpha = 0f
    animate().alpha(1f).setDuration(PRESENT_MS).start()
}

/** A YouTube Music page's spinner ([on]: it still loads): it fades out over the finished page, which is there at once under it. */
fun View.spinOver(on: Boolean) {
    animate().cancel()
    if (on || !isVisible || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
        alpha = 1f
        isVisible = on
        return
    }
    animate().alpha(0f).setDuration(PRESENT_MS).setInterpolator(LinearInterpolator()).withEndAction {
        isVisible = false
        alpha = 1f
    }.start()
}

/**
 * Two that stand in for each other: the one fades out while the other fades in, evenly, in [ms] on [curve]. [pop]: a floating bar, which
 * grows a little as it comes and shrinks as it goes. [away]: what a hidden one is; [gone] is told once it is.
 */
fun View.crossfade(
    on: Boolean, away: Int = View.GONE, ms: Long = BAR_MS, curve: Interpolator = LinearInterpolator(), pop: Boolean = false, gone: () -> Unit = {},
) {
    animate().cancel()
    if (!isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
        alpha = 1f
        // It may have gone in a movement, and be small still: power saving turns movements off at any time.
        if (pop) {
            stopPop()
            scaleX = 1f
            scaleY = 1f
        }
        visibility = if (on) View.VISIBLE else away
        if (!on) gone()
        return
    }
    if (on && !isVisible) {
        alpha = 0f
        if (pop) {
            scaleX = POP_FROM
            scaleY = POP_FROM
        }
    }
    if (on) isVisible = true
    if (!isVisible) return gone()
    if (pop) popTo(if (on) 1f else POP_FROM)
    val fade = animate().alpha(if (on) 1f else 0f).setDuration(ms).setInterpolator(curve)
    // An end that was cancelled is no end: the other way has begun.
    if (on) fade.withEndAction(null) else fade.withEndAction {
        visibility = away
        alpha = 1f
        gone()
    }
    fade.start()
}

/** One UI 9.5's spring for its floating bars: a little past the end and back. */
private fun View.popTo(scale: Float) {
    // One at a time: the spring of the other way, still running, would have its say about the size too.
    stopPop()
    setTag(R.id.bar_pop, listOf(DynamicAnimation.SCALE_X, DynamicAnimation.SCALE_Y).map { way ->
        SpringAnimation(this, way, scale).apply {
            spring = SpringForce(scale).setStiffness(BAR_STIFFNESS).setDampingRatio(BAR_DAMPING)
            minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
            start()
        }
    })
}

private fun View.stopPop() {
    (getTag(R.id.bar_pop) as? List<*>)?.forEach { (it as SpringAnimation).cancel() }
    setTag(R.id.bar_pop, null)
}

/** One UI 9.5's floating bars: their fade, their spring, and how small they come and go. */
const val BAR_MS = 150L
const val BAR_STIFFNESS = 650f
const val BAR_DAMPING = 0.65f
private const val POP_FROM = 0.94f

/** One UI's own for a page's content. */
private const val PRESENT_MS = 200L
