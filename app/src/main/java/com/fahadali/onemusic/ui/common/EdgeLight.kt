package com.fahadali.onemusic.ui.common

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.annotation.Keep
import androidx.appcompat.util.SeslRoundedCorner
import org.xmlpull.v1.XmlPullParser

/**
 * The light along the edge of One UI 9.5's floating bars: a line just inside the shape, bright at the top and gone three quarters of
 * the way down, as if lit from above. The shape is a pill unless [radiusPx] says otherwise; corners smaller than half the height are One
 * UI's smooth ones, as its dialogs and menus have them.
 *
 * Its values are those of One UI 9.5's own components: 1dp wide, white at 70% on a light page and 10% on a dark one ([dark]). In a drawable
 * file (the go-to-top button's grounds) it is a pill, light or dark as the page is.
 */
@Keep
class EdgeLight private constructor(private var width: Float, private var bright: Int, private val radiusPx: Float) : Drawable() {

    constructor(context: Context, radiusPx: Float = Float.MAX_VALUE, dark: Boolean = CanvasBlur.night(context)) :
        this(ThemeColors.dp(context, WIDTH_DP), if (dark) DARK else LIGHT, radiusPx)

    /** From a drawable file ([inflate]). */
    constructor() : this(1f, LIGHT, Float.MAX_VALUE)

    private val at = RectF()
    private var smooth: Path? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
    }

    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        width = WIDTH_DP * r.displayMetrics.density
        paint.strokeWidth = width
        val night = r.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        bright = if (night == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
    }

    @SuppressLint("RestrictedApi")
    override fun onBoundsChange(bounds: Rect) {
        at.set(bounds)
        at.inset(width / 2, width / 2)
        val r = radiusPx - width / 2
        smooth = if (at.isEmpty || r >= minOf(at.height(), at.width()) / 2) null
        else runCatching { SeslRoundedCorner.getSmoothCornerRectPath(r, at.left, at.top, at.right, at.bottom) }.getOrNull()
        paint.shader = if (at.isEmpty) null
        else LinearGradient(0f, at.top, 0f, at.bottom, intArrayOf(bright, CLEAR), floatArrayOf(0f, FADED_AT), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        if (at.isEmpty) return
        smooth?.let { return canvas.drawPath(it, paint) }
        val r = minOf(radiusPx - width / 2, at.height() / 2, at.width() / 2)
        canvas.drawRoundRect(at, r, r, paint)
    }

    override fun setAlpha(alpha: Int) {
        if (paint.alpha == alpha) return
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = paint.alpha

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        const val WIDTH_DP = 1f
        const val LIGHT = 0xB3FFFFFF.toInt()
        const val DARK = 0x1AFFFFFF
        private const val CLEAR = 0x00FFFFFF

        /** How far down the light has faded away. */
        const val FADED_AT = 0.75f
    }
}
