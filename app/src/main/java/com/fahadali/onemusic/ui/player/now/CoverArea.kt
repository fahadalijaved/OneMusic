package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/**
 * Where Now Playing's covers stand and are swiped through. A full cover melts into the page here ([Melt]): the fade belongs to the place, so
 * a swipe carries one cover out and the next one in under it. Under the page's bar a full cover gets a veil where the bar's icons need it.
 */
class CoverArea @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : PlacedLayout(context, attrs) {

    private var melt: Melt? = null
    private var cover: Box? = null
    private var amount = 0f

    /** [cover]'s [melt] as the page has it, [amount] of it (0..1): none while the cover is small in its corner or in the mini player. */
    fun melt(cover: Box, melt: Melt, amount: Float) {
        if (this.cover == cover && this.melt == melt && this.amount == amount) return
        this.cover = cover
        this.melt = melt
        this.amount = amount
        edges = null
        invalidate()
    }

    /** How much of it there is while the sheet is on its way (1: open). */
    var open = 1f
        set(value) {
            if (field == value) return
            field = value
            edges = null
            invalidate()
        }

    /** The veil's colour and how deep it goes, down to [until]. */
    fun veil(color: Int, until: Float) {
        if (veil == color && veilEnd == until) return
        veil = color
        veilEnd = until
        edges = null
        invalidate()
    }

    /** How much a finger has the covers (0..1): any cover may come in under the icons then, whatever theirs is, and the veil is deep enough for it. */
    var swiped = 0f
        set(value) {
            if (field == value) return
            field = value
            edges = null
            invalidate()
        }

    private var veil = 0
    private var veilEnd = 0f

    private class Edges(val sides: List<Paint>, val veil: Paint?)

    private var edges: Edges? = null

    override fun dispatchDraw(canvas: Canvas) {
        val share = amount * open
        val melt = melt
        val cover = cover
        if (melt == null || cover == null || share <= 0f) return super.dispatchDraw(canvas)
        val e = edges ?: edges(cover, melt, share).also { edges = it }
        val w = width.toFloat()
        val h = height.toFloat()
        // Moved and made smaller as a whole while it flies, and then nothing of it may be cut at the page's own edges.
        val layer = canvas.saveLayer(-w, -h, 2 * w, 2 * h, null)
        super.dispatchDraw(canvas)
        e.veil?.let { canvas.drawRect(0f, 0f, w, veilEnd, it) }
        for (side in e.sides) canvas.drawRect(-w, -h, 2 * w, 2 * h, side)
        canvas.restoreToCount(layer)
    }

    private fun edges(cover: Box, melt: Melt, share: Float): Edges {
        val now = Melt.none(cover).toward(melt, share)
        val sides = ArrayList<Paint>(3)
        fun side(solid: Float, gone: Float, upright: Boolean) {
            if (abs(solid - gone) < 1f) return
            sides += Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader = if (upright) LinearGradient(0f, solid, 0f, gone, FADE, null, Shader.TileMode.CLAMP)
                else LinearGradient(solid, 0f, gone, 0f, FADE, null, Shader.TileMode.CLAMP)
            }
        }
        side(now.solid.left, now.gone.left, upright = false)
        side(now.solid.right, now.gone.right, upright = false)
        side(now.solid.bottom, now.gone.bottom, upright = true)
        val deep = (ColorUtils.setAlphaComponent(veil, 255) and 0xFFFFFF) or ((maxOf((veil ushr 24).toFloat(), SWIPE_VEIL * 255 * swiped) * share).toInt() shl 24)
        val over = if (deep ushr 24 == 0 || veilEnd <= 0f) null else Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, veilEnd, intArrayOf(deep, deep, deep and 0xFFFFFF), floatArrayOf(0f, VEIL_FULL, 1f), Shader.TileMode.CLAMP)
        }
        return Edges(sides, over)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        edges = null
    }

    companion object {
        /** Slow at both ends (a smoothstep), so that the cover has no line where it begins to go or is gone. */
        private val FADE = IntArray(17) { i ->
            val t = 1f - i / 16f
            (255 * t * t * (3 - 2 * t)).toInt() shl 24
        }
        private const val VEIL_FULL = 0.55f

        /**
         * The veil a cover's upper edge ([pixels], [size] square) needs for icons of [text] on it: black under white ones, white under dark
         * ones, only as much as it takes for 3:1 nearly everywhere.
         */
        fun veilFor(pixels: IntArray, size: Int, text: Int): Int {
            val rows = size / 5
            if (rows == 0 || pixels.size < size * size) return 0
            val under = if (ArtworkTint.luminance(text) > 0.5) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            var share = 0f
            while (share < VEIL_MOST) {
                val poor = (0 until rows * size).count { ArtworkTint.contrast(text, ArtworkTint.blend(pixels[it] or 0xFF000000.toInt(), under, share) or 0xFF000000.toInt()) < ArtworkTint.CONTROL_CONTRAST }
                if (poor <= rows * size / 20) break
                share += 0.05f
            }
            return (under and 0xFFFFFF) or ((255 * share.coerceAtMost(VEIL_MOST)).toInt() shl 24)
        }

        private const val VEIL_MOST = 0.7f

        /** White icons have 3:1 on a cream cover with this, dark ones on a navy one. */
        const val SWIPE_VEIL = 0.5f
    }
}
