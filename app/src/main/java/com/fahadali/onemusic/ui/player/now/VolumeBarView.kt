package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.animation.PathInterpolatorCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Haptics
import kotlin.math.abs

/**
 * Now Playing's volume bar, drawn as One UI 9's media volume slider: a speaker at each end (quiet at the start, loud at the end; the
 * muted speaker at the start while the volume is 0) and a thick rounded track between them, its played part in the page's text
 * colour and the rest a faint wash of it ([setColors]), with no thumb. Under the player's buttons it is a size smaller ([quietly]).
 *
 * The bar follows the finger smoothly and the volume is the nearest of the stream's steps ([VolumeSteps]); each new step ticks
 * ([Haptics.tick]) and goes to [listener] at once. A tap on a speaker is one step less or more. Let go, the bar settles on the step. [setStep] shows a step set elsewhere (the volume
 * keys, another app) unless the finger is on the bar. A press claims the gesture from the sheet (as the seek bar does).
 *
 * TalkBack reads it as a "Volume" range in percent; swipe up or down (scroll forward or backward) moves it a step, as do the arrow
 * keys. It draws only: nothing is laid out or allocated as it moves.
 */
class VolumeBarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** Hears steps the user chose (by touch, TalkBack or keys). */
    fun interface Listener {
        fun onStep(step: Int)
    }

    var listener: Listener? = null

    /** The stream's range and its step now. */
    var min = 0
        private set
    var max = 1
        private set
    var step = 0
        private set

    /** Where the bar's played part ends, 0..1 (between steps while the finger moves it). */
    var fraction = 0f
        private set

    /** Whether a finger is on the bar. */
    var dragging = false
        private set

    private val density = resources.displayMetrics.density
    private val iconSize get() = ((if (quietly) QUIET_ICON_DP else ICON_DP) * density).toInt()
    private val gap = GAP_DP * density
    private val thickness get() = (if (quietly) QUIET_TRACK_DP else TRACK_DP) * density

    /** Drawn smaller, where it is not what the page is about (under the player's buttons). */
    var quietly = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            onSizeChanged(width, height, width, height)
            invalidate()
        }

    private val quiet: Drawable = ContextCompat.getDrawable(context, R.drawable.ic_volume_low)!!.mutate()
    private val loud: Drawable = ContextCompat.getDrawable(context, dev.oneuiproject.oneui.R.drawable.ic_oui_volume)!!.mutate()
    private val mute: Drawable = ContextCompat.getDrawable(context, dev.oneuiproject.oneui.R.drawable.ic_oui_sound_mute_outline)!!.mutate()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    private val level = RectF()

    private val settle = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = SETTLE_MS
        interpolator = PathInterpolatorCompat.create(0.22f, 0.25f, 0f, 1f)
        addUpdateListener {
            fraction = settleFrom + (settleTo - settleFrom) * it.animatedFraction
            invalidate()
        }
    }
    private var settleFrom = 0f
    private var settleTo = 0f

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.now_playing_volume)
        setColors(0xFF000000.toInt())
    }

    /** The played part in [color], the rest of the track a faint wash of it, the speakers in [color] too. */
    fun setColors(color: Int) {
        levelPaint.color = color
        trackPaint.color = ColorUtils.setAlphaComponent(color, TRACK_ALPHA)
        quiet.setTint(color)
        loud.setTint(color)
        mute.setTint(color)
        invalidate()
    }

    /** The stream's steps, [min] to [max]. */
    fun setRange(min: Int, max: Int) {
        if (this.min == min && this.max == max) return
        this.min = min
        this.max = max.coerceAtLeast(min)
        showStep(step.coerceIn(this.min, this.max), animate = false)
    }

    /** The volume is [value] (changed elsewhere): shown, unless the finger is on the bar. */
    fun setStep(value: Int, animate: Boolean = false) {
        if (dragging) return
        showStep(value.coerceIn(min, max), animate)
    }

    private fun showStep(value: Int, animate: Boolean) {
        step = value
        val to = VolumeSteps.fractionOf(value, min, max)
        settle.cancel()
        if (animate && isAttachedToWindow && to != fraction) {
            settleFrom = fraction
            settleTo = to
            settle.start()
        } else {
            fraction = to
            invalidate()
        }
        ViewCompat.setStateDescription(this, percentText())
    }

    private fun percentText() = context.getString(R.string.now_playing_volume_percent, VolumeSteps.percent(step, min, max))

    private fun rtl() = layoutDirection == LAYOUT_DIRECTION_RTL

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val top = (h - iconSize) / 2
        val startLeft = if (rtl()) w - paddingEnd - iconSize else paddingStart
        val endLeft = if (rtl()) paddingEnd else w - paddingEnd - iconSize
        quiet.setBounds(startLeft, top, startLeft + iconSize, top + iconSize)
        mute.setBounds(startLeft, top, startLeft + iconSize, top + iconSize)
        loud.setBounds(endLeft, top, endLeft + iconSize, top + iconSize)
        val left = minOf(startLeft, endLeft) + iconSize + gap
        val right = maxOf(startLeft, endLeft) - gap
        track.set(left, (h - thickness) / 2f, right.coerceAtLeast(left), (h + thickness) / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        (if (step <= 0) mute else quiet).draw(canvas)
        loud.draw(canvas)
        val r = thickness / 2f
        canvas.drawRoundRect(track, r, r, trackPaint)
        if (fraction <= 0f) return
        // The played part is never shorter than its own round ends.
        val length = maxOf(track.width() * fraction, thickness)
        if (rtl()) level.set(track.right - length, track.top, track.right, track.bottom)
        else level.set(track.left, track.top, track.left + length, track.bottom)
        canvas.drawRoundRect(level, r, r, levelPaint)
    }

    // Touch: the bar's played part follows the finger along the track.

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                before = step
                speaker = speakerAt(event.x)
                // Nothing changes yet: the finger may be on its way home or to the recent apps, and the bar is close to that edge.
                // A tap counts as it ends, on a speaker for one step more or less; a drag from where the finger moves along the bar.
                waiting = true
                isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (waiting) {
                    val along = abs(event.x - downX)
                    val across = abs(event.y - downY)
                    if (across > slop && across > along) letGo()
                    else if (along > slop) {
                        waiting = false
                        startDrag(event.x)
                    }
                }
                if (dragging) follow(event.x)
            }
            MotionEvent.ACTION_UP -> when {
                waiting && speaker != 0 -> {
                    if (nudge(speaker)) Haptics.tick(this)
                    letGo()
                }
                waiting || dragging -> {
                    if (waiting) startDrag(event.x) else follow(event.x)
                    dragging = false
                    letGo()
                    showStep(step, animate = true)
                    performClick()
                }
            }
            // The phone took the swipe for itself: the volume is as it was.
            MotionEvent.ACTION_CANCEL -> {
                val moved = dragging && step != before
                if (dragging) {
                    dragging = false
                    showStep(before, animate = true)
                }
                letGo()
                if (moved) listener?.onStep(before)
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private var downX = 0f
    private var downY = 0f

    /** The step as the finger went down. */
    private var before = 0

    /** A finger is down and has neither been lifted nor drawn along the bar. */
    private var waiting = false

    private fun letGo() {
        waiting = false
        speaker = 0
        isPressed = false
    }

    /** The speaker the finger went down on: -1 the quiet one, 1 the loud one, 0 neither. */
    private var speaker = 0
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private fun speakerAt(x: Float): Int = when {
        x < track.left - gap / 2 -> if (rtl()) 1 else -1
        x > track.right + gap / 2 -> if (rtl()) -1 else 1
        else -> 0
    }

    private fun startDrag(x: Float) {
        dragging = true
        settle.cancel()
        follow(x)
    }

    private fun follow(x: Float) {
        val along = if (track.width() <= 0f) 0f else ((x - track.left) / track.width()).coerceIn(0f, 1f)
        fraction = if (rtl()) 1f - along else along
        invalidate()
        val next = VolumeSteps.stepAt(fraction, min, max)
        if (next != step) {
            step = next
            Haptics.tick(this)
            ViewCompat.setStateDescription(this, percentText())
            listener?.onStep(next)
        }
    }

    /** A step up or down by TalkBack or the keys. */
    private fun nudge(by: Int): Boolean {
        val next = (step + by).coerceIn(min, max)
        if (next == step || !isEnabled) return false
        showStep(next, animate = true)
        listener?.onStep(next)
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val forward = if (rtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val backward = if (rtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        return when (keyCode) {
            forward -> {
                nudge(1)
                true
            }
            backward -> {
                nudge(-1)
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    // TalkBack: a range it can read and move.

    override fun getAccessibilityClassName(): CharSequence = "android.widget.SeekBar"

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, min.toFloat(), max.toFloat(), step.toFloat())
        if (isEnabled) {
            if (step < max) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            if (step > min) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> return nudge(1)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> return nudge(-1)
            android.R.id.accessibilityActionSetProgress -> {
                val value = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                return nudge(value.toInt().coerceIn(min, max) - step)
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    override fun onDetachedFromWindow() {
        settle.cancel()
        dragging = false
        super.onDetachedFromWindow()
    }

    private companion object {
        const val ICON_DP = 24
        const val GAP_DP = 12f
        const val TRACK_DP = 10f
        const val QUIET_ICON_DP = 20
        const val QUIET_TRACK_DP = 6f

        /** The unplayed track: the played colour at about 18%. */
        const val TRACK_ALPHA = 46

        const val SETTLE_MS = 200L
    }
}
