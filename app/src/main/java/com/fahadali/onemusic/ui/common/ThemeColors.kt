package com.fahadali.onemusic.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.appcompat.graphics.drawable.SeslRecoilDrawable
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.R

/**
 * Colours of the One UI theme, read from theme attributes and oneui-design's colour resources: the app never sets a colour of its
 * own, so light, dark and the phone's palette all come through.
 */
object ThemeColors {

    private const val OPAQUE = 0xFF000000.toInt()

    fun attr(ctx: Context, @AttrRes attr: Int): Int {
        val tv = TypedValue()
        if (!ctx.theme.resolveAttribute(attr, tv, true)) return Color.TRANSPARENT
        return if (tv.resourceId != 0) ctx.getColor(tv.resourceId) else tv.data
    }

    fun textPrimary(ctx: Context) = attr(ctx, android.R.attr.textColorPrimary)

    fun textSecondary(ctx: Context) = attr(ctx, android.R.attr.textColorSecondary)

    /**
     * The fill of a list's rows: oneui-design's grouped-row colour, or the page's own where lists lie straight on the page
     * (Theme.OneMusic.Flat: the music pages, as in One UI 9.5), or none on a sheet, which the player shows through.
     */
    fun card(ctx: Context): Int {
        val set = ctx.theme.resolveAttribute(R.attr.rowSurface, TypedValue(), true)
        return if (set) attr(ctx, R.attr.rowSurface) else ctx.getColor(dev.oneuiproject.oneui.design.R.color.oui_des_background_color)
    }

    /** The colour behind everything on a page. */
    fun page(ctx: Context): Int = attr(ctx, android.R.attr.colorBackground) or OPAQUE

    /** A fill sitting on a row or a floating pill (the cover placeholder): the card colour nudged toward the text colour. */
    fun inset(ctx: Context): Int {
        val card = card(ctx)
        // On a sheet there is no card to nudge: the same see-through fill as its round buttons.
        return if (Color.alpha(card) == 0) ctx.getColor(R.color.round_button) else ColorUtils.blendARGB(card, textPrimary(ctx), 0.08f)
    }

    fun dp(ctx: Context, dp: Float): Float = dp * ctx.resources.displayMetrics.density

    fun roundedRect(ctx: Context, color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(ctx, radiusDp)
    }

    /**
     * What a rounded shape does under the finger, as One UI's own controls (?selectableItemBackground is a rectangle): the whole shape takes
     * the theme's colorControlHighlight at once and lets it go again, and keeps it with the keyboard's focus; a ripple before Android 10.
     * [radiusDp] large enough for the view gives a circle or a capsule. The shape is the drawable's layer 0, for [LayerDrawable.setLayerInset].
     */
    fun roundedRipple(ctx: Context, radiusDp: Float): LayerDrawable {
        val highlight = attr(ctx, androidx.appcompat.R.attr.colorControlHighlight)
        // Only the mask's shape counts: it is drawn in the highlight's colour, and not at all at rest.
        val mask = roundedRect(ctx, Color.BLACK, radiusDp)
        val press = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mask.setTint(Color.TRANSPARENT)
            mask.setTintBlendMode(BlendMode.SRC_IN)
            SeslRecoilDrawable(highlight, emptyArray<Drawable>(), mask)
        } else {
            RippleDrawable(ColorStateList.valueOf(highlight), null, mask)
        }
        return press
    }

    /**
     * Press feedback of a row's small button, as One UI 9.5's music draws it: on the glyph's own 24dp disc, in the middle of the 48dp
     * that take the finger.
     */
    fun glyphRipple(ctx: Context): RippleDrawable {
        val inset = dp(ctx, (TOUCH_DP - GLYPH_DP) / 2).toInt()
        val press = ColorStateList.valueOf(ctx.getColor(com.fahadali.onemusic.R.color.list_button_press))
        return RippleDrawable(press, null, roundedRect(ctx, Color.BLACK, GLYPH_DP / 2)).apply { setLayerInset(0, inset, inset, inset, inset) }
    }

    private const val TOUCH_DP = 48f
    private const val GLYPH_DP = 24f
}
