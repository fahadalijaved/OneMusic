package com.fahadali.onemusic.ui.player.lyrics

import android.content.Context
import android.os.Build
import android.view.View

/**
 * A row of the lyrics list that takes part in the focus: its brightness, scale and blur follow its distance from the line being sung,
 * and hand over together on one curve when the line changes ([settle]). The values a hand-over runs between are kept on the row, so
 * the list's one animator moves every row by a fraction and nothing is made per frame.
 *
 * [hasOverlappingRendering] is false: the row's opacity goes straight onto its drawing, never through an offscreen layer.
 */
abstract class LyricRowView(context: Context, protected val frame: LyricsFrame) : View(context) {

    /** The line this row shows (its index in the list's lines); -1 when unbound. */
    var index = -1
        protected set

    private var fromAlpha = 1f
    private var toAlpha = 1f
    private var fromScale = 1f
    private var toScale = 1f
    private var fromBlur = 0f
    private var toBlur = 0f
    private var blurStep = 0

    /** The press dip, multiplied into the focus scale (see [LyricLineView]). */
    protected var pressScale = 1f
        set(value) {
            field = value
            applyScale(currentScale)
        }
    private var currentScale = 1f

    /** The stagger: how far this row trails the list while it moves to a new line (px). */
    var trail = 0f
        set(value) {
            if (field == value) return
            field = value
            translationY = value
        }

    /** The row's brightness from the focus, before [edgeAlpha]. */
    protected var focusAlpha = 1f
        private set

    /** Near the bottom edge the lyrics are cut at (the player's controls), the row fades out: 1 clear of it, 0 at it. */
    var edgeAlpha = 1f
        set(value) {
            if (field == value) return
            field = value
            alpha = focusAlpha * value
        }

    override fun hasOverlappingRendering(): Boolean = false

    /** Takes the row's targets for the current frame, either jumping to them or starting from where it is now. */
    fun aim(animate: Boolean) {
        if (index < 0) return
        val alpha = targetAlpha()
        val scale = frame.scaleOf(index)
        val blur = frame.blurOf(index)
        if (animate) {
            fromAlpha = focusAlpha
            fromScale = currentScale
            fromBlur = currentBlur
        } else {
            fromAlpha = alpha
            fromScale = scale
            fromBlur = blur
        }
        toAlpha = alpha
        toScale = scale
        toBlur = blur
        if (!animate) settle(1f)
    }

    /** The share of the hand-over done (0..1, already eased). */
    fun settle(fraction: Float) {
        focusAlpha = fromAlpha + (toAlpha - fromAlpha) * fraction
        alpha = focusAlpha * edgeAlpha
        applyScale(fromScale + (toScale - fromScale) * fraction)
        applyBlur(fromBlur + (toBlur - fromBlur) * fraction)
        onFocus()
    }

    /** [focusAlpha] may have changed. */
    protected open fun onFocus() = Unit

    protected open fun targetAlpha(): Float = frame.alphaOf(index)

    private var currentBlur = 0f

    private fun applyScale(scale: Float) {
        currentScale = scale
        val s = scale * pressScale
        scaleX = s
        scaleY = s
    }

    /** Sets the blur only when its 0.5 px step changes; blurs come from the list's table, made once per step. */
    private fun applyBlur(radiusPx: Float) {
        currentBlur = radiusPx
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val table = frame.blurs ?: return
        val step = table.stepOf(radiusPx)
        if (step == blurStep) return
        blurStep = step
        setRenderEffect(if (step == 0) null else table.effect(step))
    }

    /** The row's blur step (tests). */
    val blurStepNow: Int get() = blurStep

    /** The frame moved on: redraw only if what this row shows changed. */
    abstract fun onFrame()
}
