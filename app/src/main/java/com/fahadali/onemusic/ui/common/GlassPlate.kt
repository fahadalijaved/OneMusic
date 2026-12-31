package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR

/**
 * The glass behind a floating bar's content, as One UI 9.5 draws it: what is behind the bar blurred and lightly toned ([CanvasBlur]),
 * the light along its upper edge ([EdgeLight]), in the shape of a pill. Where the phone can't blur it is the page's own colour, nearly
 * solid. The bar's content is a sibling above it, so the plate alone can fade in and out ([setAlpha]).
 *
 * The blur is set up while the plate shows and taken off while it doesn't, and [redraw] makes it look again at what is behind it
 * ([FloatingGlass] calls it while the page moves).
 */
class GlassPlate @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val solid = solidColor(context)
    private var showing = false

    /** The clearer glass of a header ([FloatingGlass.CLEAR_LIGHT]) instead of a floating bar's. Its shadow is [PillShadow]'s. */
    var clear = false

    /** Whether the plate is Samsung's glass now (else nearly solid). */
    var blurred = false
        private set

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        outlineProvider = Pill
        clipToOutline = true
        foreground = EdgeLight(context)
        setBackgroundColor(solid)
        visibility = INVISIBLE
        alpha = 0f
    }

    private var setUpAtNight = false

    /** Whether it is set up for how things are now ([FloatingGlass.Glass.current]). */
    val current: Boolean
        get() = !showing || blurred == CanvasBlur.available(context) && (!blurred || setUpAtNight == CanvasBlur.night(context))

    /** How far the plate has come in ([0, 1]). */
    fun show(amount: Float) {
        val on = amount > 0f
        if (alpha != amount) alpha = amount
        if (on == showing) return
        showing = on
        visibility = if (on) VISIBLE else INVISIBLE
        if (on) rearm() else unblur()
    }

    /** Sets the blur up again on what is behind the plate now. Whether it is on. */
    fun rearm(): Boolean {
        if (!showing) return false
        val night = CanvasBlur.night(context)
        val on = CanvasBlur.apply(
            this,
            if (clear) (if (night) FloatingGlass.CLEAR_DARK else FloatingGlass.CLEAR_LIGHT) else if (night) FloatingGlass.PILL_DARK else FloatingGlass.PILL_LIGHT,
        )
        setUpAtNight = night
        if (on != blurred) {
            blurred = on
            setBackgroundColor(if (on) Color.TRANSPARENT else solid)
        }
        return on
    }

    private fun unblur() {
        if (!blurred) return
        blurred = false
        CanvasBlur.clear(this)
        setBackgroundColor(solid)
    }

    fun redraw() {
        if (blurred && showing) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    /** Several plates kept live as one. */
    class Together(private val plates: List<GlassPlate>) : FloatingGlass.Glass {
        override fun redraw() = plates.forEach(GlassPlate::redraw)
        override fun rearm(): Boolean = plates.map(GlassPlate::rearm).any { it }
        override val blurred: Boolean get() = plates.any(GlassPlate::blurred)
        override val current: Boolean get() = plates.all(GlassPlate::current)
    }

    companion object {
        /** Without blur: the page's colour a step towards the text's, not quite solid. */
        private fun solidColor(context: Context): Int {
            val page = ThemeColors.page(context)
            val raised = if (CanvasBlur.night(context)) ColorUtils.blendARGB(page, Color.WHITE, RAISED_DARK) else page
            return ColorUtils.setAlphaComponent(raised, SOLID_ALPHA)
        }

        private const val RAISED_DARK = 0.12f
        private const val SOLID_ALPHA = 0xF5
    }
}

/**
 * The soft shadow under a header's glass, drawn around the glass only and never behind it: clear glass shows what is behind it, and would
 * show its own shadow as a grey smudge. Only on a light page; on a dark one the [EdgeLight] is what lifts the glass.
 */
class PillShadow(context: Context) {
    private val shows = !CanvasBlur.night(context)
    private val page = ThemeColors.page(context)
    private val shape = Path()
    private val at = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blur = ThemeColors.dp(context, 12f)
    private val drop = ThemeColors.dp(context, 3f)

    /** Draws [plate]'s shadow on its parent's [canvas], where the plate stands and as far as it has come in. */
    fun draw(canvas: Canvas, plate: GlassPlate) {
        if (!shows || plate.visibility != View.VISIBLE || plate.alpha <= 0f || plate.width <= 0) return
        val aside = plate.width * (1f - plate.scaleX) / 2
        val over = plate.height * (1f - plate.scaleY) / 2
        at.set(plate.left + aside, plate.top + over, plate.right - aside, plate.bottom - over)
        val r = at.height() / 2
        shape.rewind()
        shape.addRoundRect(at, r, r, Path.Direction.CW)
        // Only the shadow is seen; in the page's colour the shape itself leaves no dark rim where the cut-out's edge is smoothed.
        paint.color = page
        paint.setShadowLayer(blur, 0f, drop, ColorUtils.setAlphaComponent(Color.BLACK, (STRENGTH * plate.alpha * 255).toInt()))
        val saved = canvas.save()
        canvas.clipOutPath(shape)
        canvas.drawRoundRect(at, r, r, paint)
        canvas.restoreToCount(saved)
    }

    private companion object {
        /** One UI 9.5's spot shadow on a light page. */
        const val STRENGTH = 0.14f
    }
}

/** Stands the view over the page as the library's own floating bars stand there: in the shape of a pill, as high as they are, with their shadow. */
fun View.standOver() {
    outlineProvider = Pill
    elevation = resources.getDimension(MaterialR.dimen.sesl_bottom_navigation_floating_elevation)
}

private object Pill : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
}
