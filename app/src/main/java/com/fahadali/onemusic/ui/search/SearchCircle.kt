package com.fahadali.onemusic.ui.search

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.GlassPlate
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.crossfade
import com.fahadali.onemusic.ui.common.standOver
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.player.BarTintDrawable
import com.fahadali.onemusic.ui.player.MiniPlayerView
import dev.oneuiproject.oneui.R as OuiR
import kotlin.math.roundToInt

/**
 * Search as One UI 9.5 has it beside its floating bars: a round button of the same glass as the mini player, as high as it is and [GAP_DP]
 * from it, in reach of a thumb (Settings > Search button at the bottom). It takes the song's colour with the player's bar, stands where the
 * bar stands whatever that does, goes and comes with it as a list is scrolled ([aside]), and is away while the field is up or songs are
 * being picked.
 *
 * [bar]: the floating container; [player]: the mini player in it.
 */
@SuppressLint("ViewConstructor")
class SearchCircle(private val bar: ViewGroup, private val player: MiniPlayerView) : FrameLayout(bar.context) {

    private val size = resources.getDimensionPixelSize(R.dimen.mini_player_height)
    private val gap = ThemeColors.dp(context, GAP_DP).toInt()
    private val plate = GlassPlate(context)
    private val tint = BarTintDrawable()
    private val tinted = View(context).apply { background = tint }
    private val edge = EdgeLight(context)
    private val icon = ImageView(context)

    /** Keeps the glass showing what is behind it now. */
    val glass: FloatingGlass

    /** The room the bar leaves for it at its end. */
    val room: Int get() = if (shown) size + gap else 0

    private var shown = false
    private val follow = ViewTreeObserver.OnPreDrawListener { place(); true }

    init {
        id = R.id.search_circle
        clipChildren = false
        standOver()
        val whole = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(plate, whole)
        addView(tinted, LayoutParams(whole))
        icon.setImageResource(OuiR.drawable.ic_oui_search)
        icon.scaleType = ImageView.ScaleType.CENTER
        addView(icon, LayoutParams(whole))
        foreground = ThemeColors.roundedRipple(context, 999f)
        contentDescription = context.getString(R.string.action_search)
        tooltipText = contentDescription
        Press.button(this)
        glass = FloatingGlass(this, GlassPlate.Together(listOf(plate)))
        visibility = View.GONE
        player.onColours = ::colour
        (bar.parent as ViewGroup).addView(this, CoordinatorLayout.LayoutParams(size, size).apply { gravity = Gravity.TOP or Gravity.LEFT })
        plate.show(1f)
    }

    /** The bar's own colours: the song's layer over the glass, and its icons'. */
    private fun colour(layer: Int, icons: ColorStateList?, animate: Boolean) {
        tint.show(layer, animate)
        // The colour lies over the glass and the light along its edge: the light goes over the colour too, as on the bar.
        tinted.foreground = if (layer == 0) null else edge
        icon.imageTintList = icons ?: ColorStateList.valueOf(ThemeColors.textPrimary(context))
    }

    /** Comes or goes; the caller gives the bar its [room] back. */
    fun show(on: Boolean, animate: Boolean) {
        if (shown == on) return
        shown = on
        seat = null
        animate().cancel()
        if (on) {
            visibility = View.VISIBLE
            place()
            glass.settle()
        }
        val moves = animate && ValueAnimator.areAnimatorsEnabled()
        val end = { if (!shown) visibility = View.GONE }
        if (!moves) {
            alpha = if (on) 1f else 0f
            end()
            return
        }
        crossfade(on, pop = true)
    }

    /** Its colour over the glass at this moment (0: none), its glyph's, and how the finger has it: what the field wears between the two. */
    class Look(val layer: Int, val icons: ColorStateList?, val scale: Float, val pressed: Boolean)

    val look: Look get() = Look(tint.color, icon.imageTintList, scaleX, isPressed)

    /** Its place on the screen, for the field that grows out of it there. The field is the button from then on: this one is gone at once. */
    fun becomeField(): Rect {
        // Where it stands at its full size: the finger may still press it in.
        val at = IntArray(2).also((parent as View)::getLocationOnScreen)
        val left = at[0] + x.roundToInt()
        val top = at[1] + y.roundToInt()
        shown = false
        seat = null
        animate().cancel()
        visibility = View.GONE
        return Rect(left, top, left + width, top + height)
    }

    /** Where it stands while the field is on its way back into it, whatever the bar beside it does meanwhile. */
    private var seat: (() -> RectF?)? = null

    /** The field is on its way back into it: it has its room and its place ([seat]) and takes a tap, but is not seen until the field is gone ([settle]). */
    fun await(seat: () -> RectF?) {
        if (this.seat != null) return
        animate().cancel()
        shown = true
        this.seat = seat
        scaleX = 1f
        scaleY = 1f
        visibility = View.VISIBLE
        alpha = 0f
        place()
        glass.settle()
    }

    /** The field is gone, in this frame: it is seen in its place. */
    fun settle() {
        if (seat == null) return
        seat = null
        if (!shown) return
        animate().cancel()
        alpha = 1f
        place()
        glass.settle()
    }

    /** It goes with the bar while a list is scrolled far down, and comes back with it. */
    fun aside(on: Boolean) {
        if (shown && seat == null) crossfade(!on, View.INVISIBLE, pop = true)
    }

    /** Beside the player's bar, wherever that is now. */
    private fun place() {
        if (!isShown || player.width == 0) return
        seat?.invoke()?.let {
            x = it.left
            y = it.top
            return
        }
        var left = 0f
        var top = 0f
        var at: View? = player
        while (at != null && at !== bar) {
            left += at.left + at.translationX
            top += at.top + at.translationY
            at = at.parent as? View
        }
        val rtl = bar.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val x = bar.x + left + if (rtl) -(gap + size).toFloat() else (player.width + gap).toFloat()
        val y = bar.y + top + (player.height - size) / 2f
        // On its way out it fades where it stood: the bar has its room back by then.
        if (shown && this.x != x) this.x = x
        if (this.y != y) this.y = y
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(follow)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(follow)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val GAP_DP = 8f
    }
}
