package com.fahadali.onemusic.ui.player

import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pulling the mini player up into the full player, which the host owns: the player follows the finger the whole way and on release
 * goes on to whichever end the gesture meant.
 */
interface MiniPlayerPull {
    /** The finger moved this far, in pixels (negative is up). */
    fun drag(delta: Float)

    /** The finger lifted, moving this fast in pixels a second (negative is up). */
    fun release(velocity: Float)
}

/**
 * The mini player's two drags, decided once, by the way the finger is heading as it passes the touch slop:
 * - **sideways**: a track swipe, left to the next song and right to the previous one, judged when the finger lifts (at least
 *   [SWIPE_THRESHOLD_DP]), so one long gesture never skips twice;
 * - **up**, steeper than about 34 degrees ([PULL_BIAS]): a pull into the full player ([pull]). The bar itself rises with the finger,
 *   less and less ([pullLift]), and springs home when it lets go.
 *
 * A drag that is neither (down, or up with no player to pull) is left alone: a short one still ends in the tap of whatever it began
 * on. The finger is read in screen coordinates, so the rising bar takes nothing off the distance it follows.
 */
class MiniPlayerGestures(
    private val bar: View,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    /** A sideways drag is [dragged] pixels from where it began; 0 when it is over. */
    private val onSwipe: (dragged: Float, over: Boolean) -> Unit = { _, _ -> },
) {
    /** The full player to pull, or null while there is none: upward drags are then left alone. */
    var pull: MiniPlayerPull? = null

    /** Whether the bar itself rises under a pull. Off when the full player grows out of the bar and covers it anyway. */
    var liftsBar = true

    private val density = bar.resources.displayMetrics.density
    private val config = ViewConfiguration.get(bar.context)
    private val slop = config.scaledTouchSlop.toFloat()
    private val maxVelocity = config.scaledMaximumFlingVelocity.toFloat()
    private val swipeThreshold = SWIPE_THRESHOLD_DP * density
    private val liftEase = PULL_LIFT_EASE_DP * density

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var pulled = 0f
    private var mode = Mode.NONE
    private var tracker: VelocityTracker? = null
    private var settle: SpringAnimation? = null

    /** What the current gesture turned out to be. */
    enum class Mode { NONE, UNDECIDED, IGNORED, SWIPE, PULL }

    /** The current gesture is one of the bar's drags (a tap it began as no longer counts). */
    val dragging: Boolean get() = mode == Mode.SWIPE || mode == Mode.PULL

    /** For onInterceptTouchEvent: true once the gesture is the bar's (the child under the finger then gets a cancel). */
    fun intercept(event: MotionEvent): Boolean {
        handle(event)
        return mode == Mode.SWIPE || mode == Mode.PULL
    }

    /** For onTouchEvent: the bar keeps every gesture that starts on it, unless it turns out to be neither drag. */
    fun touch(event: MotionEvent): Boolean {
        handle(event)
        return mode != Mode.IGNORED
    }

    private fun handle(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastY = event.rawY
                pulled = 0f
                mode = Mode.UNDECIDED
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addRaw(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.NONE || mode == Mode.IGNORED) return
                tracker?.addRaw(event)
                if (mode == Mode.UNDECIDED) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    mode = decide(dx, dy, slop, pull != null)
                    when (mode) {
                        Mode.SWIPE -> bar.parent?.requestDisallowInterceptTouchEvent(true)
                        Mode.PULL -> {
                            bar.parent?.requestDisallowInterceptTouchEvent(true)
                            settle?.cancel()
                            // The player gets all of it from the touch down, slop included, so it starts level with the finger; the bar
                            // starts rising from here.
                            pull?.drag(dy)
                            lastY = event.rawY
                        }
                        else -> Unit
                    }
                    return
                }
                if (mode == Mode.SWIPE) onSwipe(event.rawX - downX, false)
                if (mode == Mode.PULL) {
                    val delta = event.rawY - lastY
                    lastY = event.rawY
                    pulled -= delta
                    pull?.drag(delta)
                    if (liftsBar) bar.translationY = -pullLift(pulled, liftEase)
                }
            }
            MotionEvent.ACTION_UP -> {
                tracker?.addRaw(event)
                when (mode) {
                    Mode.SWIPE -> {
                        val outcome = swipe(event.rawX - downX, swipeThreshold)
                        if (outcome == Swipe.NONE) onSwipe(0f, true)
                        when (outcome) {
                            Swipe.NEXT -> onNext()
                            Swipe.PREVIOUS -> onPrevious()
                            Swipe.NONE -> Unit
                        }
                    }
                    Mode.PULL -> {
                        val velocity = tracker?.let {
                            it.computeCurrentVelocity(1000, maxVelocity)
                            it.yVelocity.coerceIn(-maxVelocity, maxVelocity)
                        } ?: 0f
                        endPull(velocity)
                    }
                    else -> Unit
                }
                reset()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.PULL) endPull(0f)
                if (mode == Mode.SWIPE) onSwipe(0f, true)
                reset()
            }
        }
    }

    private fun endPull(velocity: Float) {
        pull?.release(velocity)
        if (!liftsBar) return
        // Let go, the bar springs home: under the player on its way up, or in full view if the pull fell short.
        settle = SpringAnimation(bar, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring = SpringForce(0f).setDampingRatio(HOME_DAMPING).setStiffness(HOME_STIFFNESS)
            start()
        }
    }

    private fun reset() {
        mode = Mode.NONE
        tracker?.recycle()
        tracker = null
    }

    /** Velocity in screen coordinates: the bar moves under the finger while it pulls. */
    private fun VelocityTracker.addRaw(event: MotionEvent) {
        val copy = MotionEvent.obtain(event)
        copy.setLocation(event.rawX, event.rawY)
        addMovement(copy)
        copy.recycle()
    }

    /** A sideways drag's outcome. */
    enum class Swipe { NONE, NEXT, PREVIOUS }

    companion object {
        /** A sideways drag at least this long changes the song. */
        const val SWIPE_THRESHOLD_DP = 72f

        /**
         * How much further a drag may go sideways than up and still be a pull: a thumb swiping up from the bottom travels on an arc,
         * and judged level a good share of real pulls came out sideways. Steeper than about 34 degrees counts as a pull.
         */
        const val PULL_BIAS = 1.5f

        /** The bar's rise per pixel of finger as a pull starts. */
        const val PULL_LIFT_RATE = 0.5f

        /** The finger distance over which the bar's rise slows to about half its starting rate. */
        const val PULL_LIFT_EASE_DP = 72f

        /** The bar's way home after a pull: a little bounce. */
        const val HOME_DAMPING = 0.65f
        const val HOME_STIFFNESS = 400f

        /**
         * What a drag of [dx], [dy] from the touch down is, once it has passed [slop]: up and steep enough is a pull (only with a player
         * to pull), more sideways than up or down is a swipe, anything else is not the bar's.
         */
        fun decide(dx: Float, dy: Float, slop: Float, canPull: Boolean): Mode {
            if (hypot(dx, dy) < slop) return Mode.UNDECIDED
            val vertical = dy < 0f && abs(dx) < -dy * PULL_BIAS
            if (vertical) return if (canPull) Mode.PULL else Mode.IGNORED
            return if (abs(dx) < abs(dy)) Mode.IGNORED else Mode.SWIPE
        }

        /** A sideways drag of [dragged] pixels when the finger lifts: left goes to the next song, right to the previous one. */
        fun swipe(dragged: Float, threshold: Float): Swipe = when {
            dragged <= -threshold -> Swipe.NEXT
            dragged >= threshold -> Swipe.PREVIOUS
            else -> Swipe.NONE
        }

        /**
         * How far the bar rises for [pulled] pixels of finger: [PULL_LIFT_RATE] of the finger to begin with, slowing the further it
         * goes (its rate is RATE / sqrt(1 + pulled / ease)), with no ceiling.
         */
        fun pullLift(pulled: Float, ease: Float): Float =
            if (pulled <= 0f || ease <= 0f) 0f else PULL_LIFT_RATE * 2f * ease * (sqrt(1f + pulled / ease) - 1f)
    }
}
