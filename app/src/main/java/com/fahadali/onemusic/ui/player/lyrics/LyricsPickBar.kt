package com.fahadali.onemusic.ui.player.lyrics

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.OneUiFont
import kotlin.math.roundToInt

/**
 * The bar at the foot of the lyrics while lines are picked to share: how many are picked ("Select lines" before any), and Cancel and
 * Share, the way a One UI list's selection mode names its count and offers its actions. A constant veil of the text colour (no live
 * blur), rounded like the page's capsules. Share, what the picking is for, is a filled button; it waits for a first line.
 */
class LyricsPickBar(context: Context) : LinearLayout(context) {

    var onCancel: (() -> Unit)? = null
    var onShare: (() -> Unit)? = null

    private val dm = resources.displayMetrics
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm).roundToInt()

    private val fill = GradientDrawable().apply { cornerRadius = dp(28f).toFloat() }

    val count: TextView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = OneUiFont.of(OneUiFont.BOLD)
        maxLines = 1
        gravity = Gravity.CENTER_VERTICAL
    }

    val cancel: Button = action(R.string.lyrics_pick_cancel) { onCancel?.invoke() }
    private val shareFill = GradientDrawable().apply { cornerRadius = dp(20f).toFloat() }
    val share: Button = action(R.string.lyrics_pick_share) { onShare?.invoke() }.apply {
        background = RippleDrawable(ColorStateList.valueOf(RIPPLE), shareFill, null)
        minHeight = 0
        minimumHeight = 0
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = fill
        setPadding(dp(24f), dp(4f), dp(8f), dp(4f))
        minimumHeight = dp(56f)
        addView(count, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(cancel, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(share, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f)))
        // As tall as the bar for the finger, though its fill is lower.
        Chips.reachAcross(this, share)
        setCount(0)
    }

    override fun setLayoutParams(params: ViewGroup.LayoutParams?) {
        if (params is MarginLayoutParams) params.setMargins(dp(16f), 0, dp(16f), dp(16f))
        super.setLayoutParams(params)
    }

    private fun action(text: Int, onClick: () -> Unit) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        setText(text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = OneUiFont.of(OneUiFont.BOLD)
        isAllCaps = false
        setPadding(dp(16f), 0, dp(16f), 0)
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { onClick() }
    }

    /** "N selected", or "Select lines" with none (Share then waits). */
    fun setCount(n: Int) {
        count.text = if (n == 0) context.getString(R.string.lyrics_pick_none) else context.resources.getQuantityString(R.plurals.lyrics_pick_count, n, n)
        share.isEnabled = n > 0
        share.alpha = if (n > 0) 1f else DISABLED_ALPHA
    }

    private var surface = 0

    /**
     * The bar's text in [text] on the page's [surface] (veiled with the text colour, so it reads over lines passing under it). Share is filled
     * with the text colour, its word in the page's own: in the cover's accent it read as switched off on a bar of nearly that colour.
     */
    fun setColors(text: Int, surface: Int = this.surface) {
        this.surface = surface
        val veil = ColorUtils.setAlphaComponent(text, FILL_ALPHA)
        fill.setColor(if (surface == 0) veil else ColorUtils.compositeColors(veil, ColorUtils.setAlphaComponent(surface, 0xF5)))
        count.setTextColor(text)
        cancel.setTextColor(text)
        shareFill.setColor(text)
        val page = ColorUtils.setAlphaComponent(surface, 0xFF)
        val solid = ColorUtils.setAlphaComponent(text, 0xFF)
        share.setTextColor(
            when {
                surface != 0 && ColorUtils.calculateContrast(page, solid) >= READS -> page
                ColorUtils.calculateLuminance(solid) > 0.4 -> Color.BLACK
                else -> Color.WHITE
            },
        )
    }

    private companion object {
        const val FILL_ALPHA = 0x2E
        const val DISABLED_ALPHA = 0.4f
        const val READS = 4.5
        const val RIPPLE = 0x33808080
    }
}
