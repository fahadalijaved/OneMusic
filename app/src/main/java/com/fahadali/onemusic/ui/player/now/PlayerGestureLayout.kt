package com.fahadali.onemusic.ui.player.now

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Now Playing's root, which reads the two drags of the whole player, decided once as the finger passes the touch slop:
 * - **down** (more down than sideways): the player follows the finger toward the mini player ([Listener.onDismissDrag]) and on
 *   release closes or springs back ([Listener.onDismissEnd]). While the player is not fully open ([Listener.betweenEnds]) a drag
 *   up counts too, and the views inside get no touches at all;
 * - **sideways**, where [Listener.canSwipe] allows it: the cover's swipe to another song ([Listener.onSwipe]).
 *
 * Anything else (up, or a control that claims its own drag, as the seek bar does) is left to the views under the finger. A touch
 * that [Listener.takesTouch] refuses goes on to whatever is under the player. The finger is read in screen coordinates, so the
 * player moving under it takes nothing off the distance. [underlay] draws over the background and under the views.
 */
class PlayerGestureLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    interface Listener {
        /** Whether a sideways drag that began at ([x], [y]) in this layout is the cover's. */
        fun canSwipe(x: Float, y: Float): Boolean

        /** A swipe begins; false refuses it. */
        fun onSwipeStart(): Boolean

        /** The finger is [total] pixels sideways from where the swipe began. */
        fun onSwipe(total: Float)

        /** The swipe ended at [total] pixels, the finger moving at [velocity] pixels a second; [cancelled] when the system took the gesture. */
        fun onSwipeEnd(total: Float, velocity: Float, cancelled: Boolean)

        /** The player is pulled [offset] pixels down from where the drag began (negative: up). */
        fun onDismissDrag(offset: Float)

        /** The finger lifted, moving at [velocity] pixels a second (down positive). */
        fun onDismissEnd(velocity: Float)

        /** The player is on its way between the mini player and the full screen, or held there. */
        fun betweenEnds(): Boolean

        /** Whether a touch going down at ([x], [y]) is the player's; false lets it through to the screen under it. */
        fun takesTouch(x: Float, y: Float): Boolean

        /** A tap (no drag) while the player is [betweenEnds]. */
        fun onTapBetweenEnds()

        /**
         * Whether a drag down that began at ([x], [y]) belongs to a list under the finger that can still scroll back (the lyrics),
         * rather than to the player closing. False by default; at the top of such a list a drag down closes the player as anywhere.
         */
        fun claimsDownDrag(x: Float, y: Float): Boolean = false
    }

    var listener: Listener? = null

    /** Drawn over the background, under the views. */
    var underlay: ((Canvas) -> Unit)? = null

    /** Drawn under the background. */
    var ground: ((Canvas) -> Unit)? = null

    override fun draw(canvas: Canvas) {
        ground?.invoke(canvas)
        super.draw(canvas)
    }

    override fun dispatchDraw(canvas: Canvas) {
        underlay?.invoke(canvas)
        super.dispatchDraw(canvas)
    }

    /** Hears a finger come down (true) and leave (false), anywhere on the player. */
    var onTouching: ((Boolean) -> Unit)? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && listener?.takesTouch(event.x, event.y) == false) return false
        val taken = super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onTouching?.invoke(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onTouching?.invoke(false)
        }
        return taken
    }

    private enum class Mode { NONE, UNDECIDED, IGNORED, SWIPE, DISMISS }

    private val config = ViewConfiguration.get(context)
    private val slop = config.scaledTouchSlop.toFloat()
    private val maxVelocity = config.scaledMaximumFlingVelocity.toFloat()
    private var mode = Mode.NONE
    private var downX = 0f
    private var downY = 0f
    private var localX = 0f
    private var localY = 0f
    private var lastMoveTime = 0L
    private var tracker: VelocityTracker? = null

    override fun shouldDelayChildPressedState() = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        handle(event)
        return mode == Mode.SWIPE || mode == Mode.DISMISS || listener?.betweenEnds() == true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        handle(event)
        return mode != Mode.IGNORED && mode != Mode.NONE || event.actionMasked == MotionEvent.ACTION_DOWN
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // A child that claims the gesture (the seek bar) keeps it.
        if (disallowIntercept && mode == Mode.UNDECIDED) mode = Mode.IGNORED
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    private fun handle(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                localX = event.x
                localY = event.y
                lastMoveTime = event.eventTime
                mode = Mode.UNDECIDED
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addRaw(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.NONE || mode == Mode.IGNORED) return
                tracker?.addRaw(event)
                lastMoveTime = event.eventTime
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (mode == Mode.UNDECIDED) {
                    val l = listener
                    val between = l?.betweenEnds() == true
                    mode = decide(dx, dy, slop, l?.canSwipe(localX, localY) == true && !between, between)
                    // A list under the finger that can scroll back takes a drag down as its own (only with the player at rest).
                    if (mode == Mode.DISMISS && !between && dy > 0f && l?.claimsDownDrag(localX, localY) == true) mode = Mode.IGNORED
                    when (mode) {
                        Mode.SWIPE -> if (listener?.onSwipeStart() != true) mode = Mode.IGNORED
                        Mode.DISMISS -> Unit
                        else -> return
                    }
                    if (mode != Mode.IGNORED) parent?.requestDisallowInterceptTouchEvent(true)
                }
                when (mode) {
                    Mode.SWIPE -> listener?.onSwipe(dx)
                    Mode.DISMISS -> listener?.onDismissDrag(dy)
                    else -> Unit
                }
            }
            MotionEvent.ACTION_UP -> {
                tracker?.addRaw(event)
                val dx = event.rawX - downX
                when (mode) {
                    Mode.UNDECIDED -> if (listener?.betweenEnds() == true) listener?.onTapBetweenEnds()
                    Mode.SWIPE -> listener?.onSwipeEnd(dx, speed(event) { it.xVelocity }, cancelled = false)
                    Mode.DISMISS -> listener?.onDismissEnd(speed(event) { it.yVelocity })
                    else -> Unit
                }
                reset()
            }
            MotionEvent.ACTION_CANCEL -> {
                when (mode) {
                    Mode.SWIPE -> listener?.onSwipeEnd(0f, 0f, cancelled = true)
                    Mode.DISMISS -> listener?.onDismissEnd(0f)
                    else -> Unit
                }
                reset()
            }
        }
    }

    /** How fast the finger lifted, one way; a finger that had stopped before: not at all. */
    private fun speed(event: MotionEvent, way: (VelocityTracker) -> Float): Float {
        val tracker = tracker?.takeIf { event.eventTime - lastMoveTime <= VELOCITY_FRESH_MS } ?: return 0f
        tracker.computeCurrentVelocity(1000, maxVelocity)
        return way(tracker)
    }

    private fun reset() {
        mode = Mode.NONE
        tracker?.recycle()
        tracker = null
    }

    private fun VelocityTracker.addRaw(event: MotionEvent) {
        val copy = MotionEvent.obtain(event)
        copy.setLocation(event.rawX, event.rawY)
        addMovement(copy)
        copy.recycle()
    }

    private companion object {
        /** A lift more than this long after the last move is a finger that had stopped: no fling. */
        const val VELOCITY_FRESH_MS = 80L

        fun decide(dx: Float, dy: Float, slop: Float, canSwipe: Boolean, upToo: Boolean): Mode {
            if (hypot(dx, dy) < slop) return Mode.UNDECIDED
            if ((dy > 0f || upToo) && abs(dy) >= abs(dx)) return Mode.DISMISS
            if (abs(dx) > abs(dy) && canSwipe) return Mode.SWIPE
            return Mode.IGNORED
        }
    }
}
