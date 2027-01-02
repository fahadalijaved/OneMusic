package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import androidx.core.content.withStyledAttributes
import com.fahadali.onemusic.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * One line of live text that never asks for a layout: its height is the font's line height whatever it says, and its text is drawn
 * here, so a figure that changes four times a second only redraws it. A new kind of message (a phase change, [setText] with another
 * key) crossfades in, rising a little, over the old one; a figure within the same kind changes in place, in figures of one width.
 *
 * It sends no accessibility event for its text: the owner sets a short description (the phase) and, if it should be heard, makes it
 * a live region, so TalkBack speaks when the phase changes and never reads the numbers out.
 */
@SuppressLint("ResourceType") // Its two attributes are read by their places in a list of its own.
class StatusLineView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private val oldPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private var gravity = Gravity.CENTER_HORIZONTAL

    private var text: String? = null
    private var key = Int.MIN_VALUE
    private var shown: CharSequence = ""
    private var shownFor: String? = null
    private var shownWidth = -1
    private var old: CharSequence = ""
    private var fade = 1f
    private var animator: ValueAnimator? = null
    private val fm = android.graphics.Paint.FontMetrics()

    /** The style's own text size. Declared before init, which sets it. */
    private var ownSize = 0f

    init {
        var appearance = R.style.TextAppearance_OneMusic_StreamStatus
        context.withStyledAttributes(attrs, intArrayOf(android.R.attr.textAppearance, android.R.attr.gravity)) {
            appearance = getResourceId(0, appearance)
            gravity = getInt(1, gravity)
        }
        // The text appearance as a TextView reads it (size, family, features), once.
        paint.set(TextView(context).apply { setTextAppearance(appearance) }.paint)
        paint.isAntiAlias = true
        oldPaint.set(paint)
        ownSize = paint.textSize
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** A smaller line, for the card player's narrow pill (null: the style's own size). */
    var sizeSp: Float? = null
        set(value) {
            if (field == value) return
            field = value
            val size = value?.let { TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, it, resources.displayMetrics) } ?: ownSize
            paint.textSize = size
            oldPaint.textSize = size
            shownFor = null
            requestLayout()
            invalidate()
        }

    /** The text's colour. */
    var color: Int
        get() = paint.color
        set(value) {
            if (paint.color == value) return
            paint.color = value
            oldPaint.color = value
            invalidate()
        }

    /**
     * The height of the line of text this one stands beside, in pixels: the text is level with it, at the view's top, however much
     * further down the view takes a tap. 0: in the middle of the view.
     */
    var lineHeight = 0
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** The text now. */
    val currentText: String? get() = text

    /**
     * Shows [value] (null: nothing). A different [kind] than the last crossfades when [animate]; the same kind changes in place.
     */
    fun setText(value: String?, kind: Int, animate: Boolean) {
        if (value == text && kind == key) return
        val crossfade = animate && kind != key && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()
        if (crossfade) {
            old = shown
            animator?.cancel()
            fade = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = CROSSFADE_MS
                interpolator = LinearInterpolator()
                addUpdateListener {
                    fade = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else if (kind != key) {
            animator?.cancel()
            fade = 1f
        }
        text = value
        key = kind
        shownFor = null
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.getFontMetrics(fm)
        val line = ceil(fm.descent - fm.ascent).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(line, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val width = width - paddingLeft - paddingRight
        if (width <= 0) return
        if (shownFor != text || shownWidth != width) {
            shown = text?.let { TextUtils.ellipsize(it, paint, width.toFloat(), TextUtils.TruncateAt.END) } ?: ""
            shownFor = text
            shownWidth = width
        }
        paint.getFontMetrics(fm)
        val room = if (lineHeight > 0) lineHeight else height - paddingTop - paddingBottom
        val baseline = paddingTop + (room - (fm.descent - fm.ascent)) / 2f - fm.ascent
        val a = paint.alpha
        if (fade < 1f && old.isNotEmpty()) {
            oldPaint.color = paint.color
            oldPaint.alpha = (a * (1f - 2f * fade).coerceAtLeast(0f)).roundToInt()
            drawLine(canvas, old, oldPaint, baseline, width)
        }
        if (shown.isNotEmpty()) {
            val keep = paint.alpha
            paint.alpha = (keep * (2f * fade - 1f).coerceAtLeast(0f)).roundToInt()
            drawLine(canvas, shown, paint, baseline, width)
            paint.alpha = keep
        }
    }

    private fun drawLine(canvas: Canvas, line: CharSequence, p: TextPaint, baseline: Float, width: Int) {
        val w = p.measureText(line, 0, line.length)
        val horizontal = Gravity.getAbsoluteGravity(gravity, layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK
        val x = when (horizontal) {
            Gravity.CENTER_HORIZONTAL -> paddingLeft + (width - w) / 2f
            Gravity.RIGHT -> paddingLeft + width - w
            else -> paddingLeft.toFloat()
        }
        canvas.drawText(line, 0, line.length, x, baseline, p)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        fade = 1f
        super.onDetachedFromWindow()
    }

    private companion object {
        /** The old words out in half of it, the new ones in in the other, as One UI 9.5 changes a song's name. */
        const val CROSSFADE_MS = 250L
    }
}
