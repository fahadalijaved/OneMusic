package com.fahadali.onemusic.ui.player.lyrics

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.text.StaticLayout
import android.util.TypedValue
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.abs

/**
 * One lyric line: the lead vocal set large, the answering (backing) vocal smaller under it, each lit by the sweep (see [LyricSweep])
 * as it is sung. Draws only from its prepared [LineLayout]: binding it never measures text, and a frame redraws it only when its sweep
 * edge moved at least half a pixel, or its backing vocal opened or closed a little further.
 */
class LyricLineView(context: Context, frame: LyricsFrame) : LyricRowView(context, frame) {

    private var layout: LineLayout? = null

    /** Joined letters lie over each other: the row's own opacity goes onto the line as one picture, not onto each letter. */
    override fun hasOverlappingRendering(): Boolean = layout?.joined == true

    // When the backing vocal opens and closes (song ms), worked out once per bind.
    private var backingOpenAt = Long.MAX_VALUE
    private var backingCloseAt = Long.MAX_VALUE

    private val wordPath = Path()
    private val mainCut = SweepCut()
    private val backingCut = SweepCut()
    private val subCut = SweepCut()

    // What was drawn last, to tell whether a frame changed anything.
    private var drawnMain = -1
    private var drawnMainRow = -1
    private var drawnMainX = 0f
    private var drawnMainFeather = 0f
    private var drawnOpen = -1f
    private var drawnBacking = -1
    private var drawnBackingRow = -1
    private var drawnBackingX = 0f
    private var drawnSub = -1
    private var drawnSubRow = -1
    private var drawnSubX = 0f

    // The pick check, made once.
    private val checkSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, LyricsMotion.PICK_CHECK_DP, resources.displayMetrics)
    private val checkRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = checkSize / 11f
    }
    private val checkFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val checkTick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = checkSize / 9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tick = Path().apply {
        // A tick on a unit square, scaled when drawn.
        moveTo(0.28f, 0.52f)
        lineTo(0.44f, 0.67f)
        lineTo(0.73f, 0.36f)
    }

    private var pressAnimator: ValueAnimator? = null
    private var pressFrom = 1f
    private var pressTo = 1f

    init {
        isClickable = true
        isLongClickable = true
        isFocusable = true
    }

    val lineLayout: LineLayout? get() = layout

    /** Shows line [index] as laid out in [layout] (null until its layout is built). [nextStart]: when the next line starts. */
    fun bind(index: Int, layout: LineLayout?, nextStart: Long) {
        this.index = index
        val changedHeight = this.layout?.height != layout?.height
        this.layout = layout
        contentDescription = layout?.line?.text
        isSelected = frame.isPicked(index)
        val line = layout?.line
        val back = line?.background
        if (line == null || back == null) {
            backingOpenAt = Long.MAX_VALUE
            backingCloseAt = Long.MAX_VALUE
        } else if (back.isWordSynced) {
            backingOpenAt = back.timeMs - LyricsMotion.BACKING_LEAD_MS
            backingCloseAt = back.endMs
        } else {
            // A backing line with no timings of its own opens with its lead, and folds away when the next line starts.
            backingOpenAt = line.timeMs - LyricsMotion.BACKING_LEAD_MS
            backingCloseAt = if (nextStart != Long.MAX_VALUE) nextStart else if (line.hasKnownEnd) line.endMs else Long.MAX_VALUE
        }
        if (layout != null) {
            pivotX = layout.pivotX
            pivotY = layout.height / 2f
        }
        drawnMain = -1
        if (changedHeight) requestLayout()
        invalidate()
        aim(animate = false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), layout?.heightAt(frame.subOpen) ?: 0)
    }

    /** The lines under the lyrics opened or closed a step: the row takes its new height when it has one to change. */
    fun onSubOpen() {
        val l = layout ?: return
        if (l.sub == null) return
        if (measuredHeight != l.heightAt(frame.subOpen)) requestLayout()
        invalidate()
    }

    /** Picking began, ended or moved a step: the checks and the step back are redrawn. */
    fun onPickChanged() {
        isSelected = frame.isPicked(index)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotY = h / 2f
    }

    override fun setPressed(pressed: Boolean) {
        if (pressed == isPressed) return super.setPressed(pressed)
        super.setPressed(pressed)
        if (frame.reduceMotion || !ValueAnimator.areAnimatorsEnabled()) {
            pressScale = if (pressed) LyricsMotion.PRESSED_SCALE else 1f
            return
        }
        val animator = pressAnimator ?: ValueAnimator().apply {
            duration = LyricsMotion.PRESS_MS
            interpolator = EASING
            setFloatValues(0f, 1f)
            addUpdateListener { pressScale = pressFrom + (pressTo - pressFrom) * it.animatedFraction }
        }.also { pressAnimator = it }
        animator.cancel()
        pressFrom = pressScale
        pressTo = if (pressed) LyricsMotion.PRESSED_SCALE else 1f
        animator.start()
    }

    override fun onFrame() {
        val l = layout ?: return
        val main = voiceState(l.mainTiming, l.mainGeometry, mainCut, main = true)
        var changed = main != drawnMain ||
            (main == CUT && (mainCut.row != drawnMainRow || abs(mainCut.x - drawnMainX) >= LyricsMotion.SWEEP_STEP_PX ||
                abs(mainCut.feather - drawnMainFeather) >= LyricsMotion.SWEEP_STEP_PX))
        val subTiming = l.subTiming
        val subGeometry = l.subGeometry
        if (!changed && subTiming != null && subGeometry != null && frame.subOpen > 0f) {
            val sub = voiceState(subTiming, subGeometry, subCut, main = true)
            changed = sub != drawnSub || (sub == CUT && (subCut.row != drawnSubRow || abs(subCut.x - drawnSubX) >= LyricsMotion.SWEEP_STEP_PX))
        }
        val timing = l.backingTiming
        val geometry = l.backingGeometry
        if (!changed && timing != null && geometry != null) {
            val open = backingOpen()
            if (abs(open - drawnOpen) >= OPEN_STEP || (open > 0f) != (drawnOpen > 0f)) {
                changed = true
            } else if (open > 0f) {
                val backing = voiceState(timing, geometry, backingCut, main = false)
                changed = backing != drawnBacking ||
                    (backing == CUT && (backingCut.row != drawnBackingRow || abs(backingCut.x - drawnBackingX) >= LyricsMotion.SWEEP_STEP_PX))
            }
        }
        if (changed) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout ?: return
        val pick = frame.pickAmount
        if (pick <= 0f) {
            drawLine(canvas, l)
            return
        }
        // Picking: the line steps back from its far edge, and a check takes the room it leaves at the start.
        val scale = 1f - (1f - LyricsMotion.PICK_SCALE) * pick
        val far = l.textLeft + l.main.width
        val cy = height / 2f
        canvas.save()
        canvas.scale(scale, scale, far, cy)
        drawLine(canvas, l)
        canvas.restore()
        val g = l.mainGeometry
        val rowMiddle = l.mainTop + (g.rowTop[0] + g.rowBottom[0]) / 2f
        drawCheck(canvas, l.textLeft + checkSize / 2f, cy + (rowMiddle - cy) * scale, pick, frame.isPicked(index))
    }

    private fun drawCheck(canvas: Canvas, cx: Float, cy: Float, amount: Float, picked: Boolean) {
        val r = checkSize / 2f
        val a = (255 * amount).toInt()
        if (picked) {
            checkFill.color = frame.checkFill
            checkFill.alpha = a
            canvas.drawCircle(cx, cy, r, checkFill)
            checkTick.color = frame.checkTick
            checkTick.alpha = a
            canvas.save()
            canvas.translate(cx - r, cy - r)
            canvas.scale(checkSize, checkSize)
            checkTick.strokeWidth = 1f / 9f
            canvas.drawPath(tick, checkTick)
            canvas.restore()
        } else {
            checkRing.color = frame.color
            checkRing.alpha = (a * CHECK_RING_ALPHA).toInt()
            canvas.drawCircle(cx, cy, r - checkRing.strokeWidth / 2f, checkRing)
        }
    }

    private fun drawLine(canvas: Canvas, l: LineLayout) {
        val painter = frame.painter
        painter.setColor(frame.color)
        val main = voiceState(l.mainTiming, l.mainGeometry, mainCut, main = true)
        canvas.save()
        canvas.translate(l.textLeft, l.mainTop)
        drawGlow(canvas, l, main)
        drawVoice(canvas, painter, l.main, l.mainGeometry, l.mainTiming, mainCut, main, 1f)
        canvas.restore()
        drawnMain = main
        drawnMainRow = mainCut.row
        drawnMainX = mainCut.x
        drawnMainFeather = mainCut.feather

        // The translation or pronunciation: it opens out of the line above, sliding down from behind it and fading up.
        val open = frame.subOpen
        val sub = l.sub
        val subTiming = l.subTiming
        val subGeometry = l.subGeometry
        if (sub != null && subTiming != null && subGeometry != null && open > 0f) {
            val state = voiceState(subTiming, subGeometry, subCut, main = true)
            drawnSub = state
            drawnSubRow = subCut.row
            drawnSubX = subCut.x
            canvas.save()
            canvas.translate(l.textLeft, l.subTop - sub.height * (1f - open) * LyricsMotion.SUB_SLIDE)
            drawVoice(canvas, painter, sub, subGeometry, subTiming, subCut, state, LyricsMotion.SUB_ALPHA * open * open)
            canvas.restore()
        }
        val subShift = if (sub != null) l.subRoom * open else 0f

        val backing = l.backing ?: return
        val timing = l.backingTiming ?: return
        val geometry = l.backingGeometry ?: return
        val opened = backingOpen()
        drawnOpen = opened
        if (opened <= 0f) return
        val state = voiceState(timing, geometry, backingCut, main = false)
        drawnBacking = state
        drawnBackingRow = backingCut.row
        drawnBackingX = backingCut.x
        // It fades in a little ahead of opening, and rises the last few pixels into place from a hair smaller, from its own edge.
        val fade = (opened * LyricsMotion.BACKING_FADE_LEAD).coerceAtMost(1f)
        val grow = LyricsMotion.BACKING_REST_SCALE + (1f - LyricsMotion.BACKING_REST_SCALE) * opened
        canvas.save()
        canvas.translate(l.textLeft, l.backingTop + subShift + frame.backingRisePx * (1f - opened))
        canvas.scale(grow, grow, if (l.alignRight) backing.width.toFloat() else 0f, 0f)
        drawVoice(canvas, painter, backing, geometry, timing, backingCut, state, LyricsMotion.BACKING_ALPHA * fade)
        canvas.restore()
    }

    private var glow: WordGlow? = null
    private var drawnGlow = 0f

    /** How much of its glow the line has: all of it while it is sung, coming and going as its brightness does. */
    private fun glowNow(): Float {
        if (!frame.glowOn || frame.glowColor == 0 || !frame.synced || frame.picking || frame.browsing) return 0f
        val rest = LyricsMotion.FALLOFF_ALPHA_PHONE[0]
        if (frame.reduceMotion || rest >= 1f) return if (frame.isActive(index)) 1f else 0f
        return ((focusAlpha - rest) / (1f - rest)).coerceIn(0f, 1f)
    }

    override fun onFocus() {
        if (kotlin.math.abs(glowNow() - drawnGlow) >= GLOW_STEP || (glowNow() == 0f) != (drawnGlow == 0f)) invalidate()
    }

    private fun drawGlow(canvas: Canvas, l: LineLayout, state: Int) {
        val strength = glowNow()
        drawnGlow = strength
        if (strength <= 0f || state == UNSUNG || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canvas.isHardwareAccelerated) return
        val glow = glow ?: WordGlow(resources.displayMetrics.density).also { glow = it }
        frame.glowPainter.setColor(frame.glowColor, unsung = 0f)
        glow.draw(canvas, l.main.width, l.main.height, strength) {
            drawVoice(it, frame.glowPainter, l.main, l.mainGeometry, l.mainTiming, mainCut, state, 1f)
        }
    }

    private fun drawVoice(canvas: Canvas, painter: SweepPainter, layout: StaticLayout, g: SweepGeometry, timing: LineTiming, cut: SweepCut, state: Int, alpha: Float) {
        when (state) {
            SUNG -> painter.drawWhole(canvas, layout, sung = true, alpha = alpha, g.joined)
            UNSUNG -> painter.drawWhole(canvas, layout, sung = false, alpha = alpha, g.joined)
            CUT -> painter.drawCut(canvas, layout, g, cut, alpha)
            else -> {
                // Use the shaped layout for both colours. This keeps wrapping, joined scripts and bidi runs intact.
                val word = state - WORD
                layout.getSelectionPath(timing.wordStart(word), timing.wordEnd(word), wordPath)
                canvas.save()
                canvas.clipOutPath(wordPath)
                painter.drawWhole(canvas, layout, sung = false, alpha, g.joined)
                canvas.restore()
                canvas.save()
                canvas.clipPath(wordPath)
                painter.drawWhole(canvas, layout, sung = true, alpha, g.joined)
                canvas.restore()
            }
        }
    }

    /**
     * Whether a voice is all sung, all to come, or cut by the sweep at this frame ([cut] filled then). Unsynced text is all lit; a line
     * the list has left is all lit; a line without word times lights whole while it is being sung.
     */
    private fun voiceState(timing: LineTiming, g: SweepGeometry, cut: SweepCut, main: Boolean): Int {
        // Picking: the picked lines lit whole, the others in the unsung colour, wherever the song is.
        if (frame.picking) return if (frame.isPicked(index)) SUNG else UNSUNG
        if (!frame.synced || frame.isSung(index)) return SUNG
        if (!timing.wordSynced || (frame.currentWordOnly && !timing.hasOwnWords)) {
            if (main) return if (frame.isActive(index)) SUNG else UNSUNG
            return if (frame.isActive(index) || frame.positionMs >= timing.startMs) SUNG else UNSUNG
        }
        val pos = frame.positionMs
        if (frame.currentWordOnly) {
            if (pos >= timing.sungAtMs) return SUNG
            val word = timing.wordAt(pos)
            return if (word == -1) UNSUNG else WORD + word
        }
        val chars = if (frame.reduceMotion) timing.steppedChars(pos) else timing.revealedChars(pos)
        if (chars <= 0f) return UNSUNG
        if (chars >= timing.textLength) return SUNG
        LyricSweep.cut(g, chars, timing.pieceStart, timing.pieceEnd, if (frame.reduceMotion) 0f else frame.featherPx, cut)
        return CUT
    }

    /** How far open the backing vocal is (0..1) at this frame. */
    private fun backingOpen(): Float {
        if (!frame.synced) return 1f
        val pos = frame.positionMs
        if (pos < backingOpenAt) return 0f
        if (frame.reduceMotion) return if (pos < backingCloseAt) 1f else 0f
        val peak = EASING.getInterpolation(((backingCloseAt - backingOpenAt).toFloat() / LyricsMotion.BACKING_OPEN_MS).coerceIn(0f, 1f))
        if (pos < backingCloseAt) return EASING.getInterpolation(((pos - backingOpenAt).toFloat() / LyricsMotion.BACKING_OPEN_MS).coerceAtMost(1f))
        val closing = (pos - backingCloseAt).toFloat() / LyricsMotion.BACKING_CLOSE_MS
        if (closing >= 1f) return 0f
        return peak * (1f - CLOSE.getInterpolation(closing))
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val SUNG = 0
        private const val UNSUNG = 1
        private const val CUT = 2
        private const val WORD = 3 // WORD + index changes only when a different word is sung.

        /** A backing vocal redraws when its opening moved this much. */
        private const val OPEN_STEP = 0.004f
        private const val GLOW_STEP = 0.02f

        private val EASING = LyricsMotion.easing()
        private val CLOSE = FastOutSlowInInterpolator()

        /** An unpicked line's empty check ring, against the text colour. */
        private const val CHECK_RING_ALPHA = 0.6f
    }
}
