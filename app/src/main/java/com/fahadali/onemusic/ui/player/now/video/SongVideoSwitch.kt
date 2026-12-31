package com.fahadali.onemusic.ui.player.now.video

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.fahadali.onemusic.R
import kotlin.math.ceil
import kotlin.math.max

/**
 * Now Playing's Song / Video switch: a small One UI segmented control, a capsule with the two words in it and a thumb that slides
 * under the one chosen. A tap on either half chooses it ([onChoose]); the thumb slides at once, the service follows.
 *
 * It draws everything itself in the page's colours ([setColors]): the track is the page's glass, the thumb the text colour, and the
 * chosen word is cut out of the thumb in the page's own tone.
 */
class SongVideoSwitch(context: Context) : View(context) {

    /** Called with true for Video, false for Song, when the listener taps the other half. */
    var onChoose: ((Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val labels = arrayOf(context.getString(R.string.now_playing_song), context.getString(R.string.now_playing_video))
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TEXT_SP * resources.displayMetrics.scaledDensity
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, density * EDGE_DP)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var trackColor = 0x33FFFFFF
    private var edgeColor = 0x22FFFFFF
    private var thumbColor = 0xFFFFFFFF.toInt()
    private var onThumb = 0xFF000000.toInt()
    private var offThumb = 0x99FFFFFF.toInt()

    /** Where the thumb is: 0 under Song, 1 under Video. */
    private var position = 0f
    private var animator: ValueAnimator? = null

    /** Whether Video is chosen. */
    var video: Boolean = false
        private set

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.now_playing_song_video)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** The page's colours: [glass] and [glassEdge] for the track, [ink] for the thumb (the text colour), [dark] for the page tone. */
    fun setColors(glass: Int, glassEdge: Int, ink: Int, secondary: Int, dark: Boolean) {
        trackColor = glass
        edgeColor = glassEdge
        thumbColor = ink
        // The chosen word reads in the page's own tone, cut out of the thumb.
        onThumb = if (dark) ColorUtils.setAlphaComponent(0xFF000000.toInt(), 0xDE) else 0xFFFFFFFF.toInt()
        offThumb = secondary
        invalidate()
    }

    /** Puts the thumb under Video ([on]) or Song, sliding there when [animate]. */
    fun set(on: Boolean, animate: Boolean) {
        if (on == video && animator == null && position == (if (on) 1f else 0f)) return
        video = on
        val target = if (on) 1f else 0f
        animator?.cancel()
        animator = null
        if (!animate || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            position = target
            invalidate()
        } else {
            animator = ValueAnimator.ofFloat(position, target).apply {
                duration = SLIDE_MS
                interpolator = PathInterpolator(0.22f, 0.25f, 0f, 1f)
                addUpdateListener {
                    position = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (animator === animation) animator = null
                    }
                })
                start()
            }
        }
        ViewCompat.setStateDescription(this, labels[if (on) 1 else 0])
    }

    private fun segmentWidth(): Float {
        val widest = labels.maxOf { text.measureText(it) }
        return ceil(widest + 2 * PAD_DP * density)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (2 * segmentWidth() + 2 * INSET_DP * density).toInt()
        val h = (TOUCH_DP * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = HEIGHT_DP * density
        // Drawn smaller than it is to touch.
        canvas.translate(0f, (height - h) / 2)
        val inset = INSET_DP * density
        val r = h / 2
        rect.set(0f, 0f, w, h)
        fill.color = trackColor
        canvas.drawRoundRect(rect, r, r, fill)
        edge.color = edgeColor
        rect.inset(edge.strokeWidth / 2, edge.strokeWidth / 2)
        canvas.drawRoundRect(rect, r, r, edge)

        val segment = (w - 2 * inset) / 2
        val left = inset + segment * position
        rect.set(left, inset, left + segment, h - inset)
        thumbPaint.color = thumbColor
        val tr = (h - 2 * inset) / 2
        canvas.drawRoundRect(rect, tr, tr, thumbPaint)

        val baseline = h / 2 - (text.descent() + text.ascent()) / 2
        for (i in 0..1) {
            // How much of the thumb is under this word: its colour crosses over as the thumb slides.
            val under = 1f - kotlin.math.abs(position - i)
            text.color = ColorUtils.blendARGB(offThumb, onThumb, under.coerceIn(0f, 1f))
            canvas.drawText(labels[i], inset + segment * i + segment / 2, baseline, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                return true
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                val wantVideo = event.x >= width / 2f
                if (wantVideo != video) choose(wantVideo)
                return true
            }
            MotionEvent.ACTION_CANCEL -> isPressed = false
        }
        return super.onTouchEvent(event)
    }

    /** TalkBack and keyboards: a click goes to the other side. */
    override fun performClick(): Boolean {
        super.performClick()
        choose(!video)
        return true
    }

    private fun choose(wantVideo: Boolean) {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        set(wantVideo, animate = true)
        onChoose?.invoke(wantVideo)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Switch::class.java.name
        info.isCheckable = true
        info.isChecked = video
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        position = if (video) 1f else 0f
        super.onDetachedFromWindow()
    }

    companion object {
        const val HEIGHT_DP = 30f
        const val TOUCH_DP = 44f
        private const val INSET_DP = 3f
        private const val PAD_DP = 14f
        private const val TEXT_SP = 13f
        private const val EDGE_DP = 0.75f
        private const val SLIDE_MS = 300L
    }
}
