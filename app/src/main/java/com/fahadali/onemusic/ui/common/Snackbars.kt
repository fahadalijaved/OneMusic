package com.fahadali.onemusic.ui.common

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import com.fahadali.onemusic.R
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.R as MaterialR

/**
 * Says [text] on the page this view belongs to, in a snackbar, as One UI 9.5's music app does on every page that is open. A toast is for
 * where there is no page, or another app's over it.
 */
fun View.snack(text: CharSequence, length: Int = Snackbar.LENGTH_SHORT) = Snackbar.make(this, text, length).aboveFloating(this).show()

fun View.snack(@StringRes text: Int, length: Int = Snackbar.LENGTH_SHORT) = snack(resources.getText(text), length)

/** The same on the page itself, where there is no better view to say it from. */
fun Activity.snack(@StringRes text: Int) = snack(getText(text))

fun Activity.snack(text: CharSequence) {
    if (!isDestroyed) findViewById<View>(android.R.id.content)?.snack(text)
}

/** The light One UI 9.5 puts along a snackbar's edge: the dark one, as a snackbar is dark on every page. */
fun Snackbar.lit(): Snackbar = apply {
    if (CanvasBlur.themed(context)) return@apply
    val content = view.findViewById<View>(MaterialR.id.snackbar_content_layout) ?: return@apply
    content.foreground = EdgeLight(context, ThemeColors.dp(context, SNACKBAR_CORNER_DP), dark = true)
}

private const val SNACKBAR_CORNER_DP = 22f

/**
 * The library's own place for a snackbar is high enough over a low bar. Where the floating mini player (or the selection actions in its
 * place) reaches up into it, the snackbar sits just above that instead. It has its light ([lit]) as well.
 */
fun Snackbar.aboveFloating(from: View): Snackbar {
    lit()
    val root = from.rootView
    val bar = root?.findViewById<View>(R.id.mini_player)?.takeIf { it.isShown }
        ?: root?.findViewById<View>(R.id.edit_bar)?.takeIf { it.isShown }
        ?: return this
    val top = IntArray(2).also(bar::getLocationInWindow)[1]
    if (root.height - top <= from.resources.getDimensionPixelSize(MaterialR.dimen.sesl_design_snackbar_layout_padding_bottom)) return this
    anchorView = bar
    view.findViewById<View>(MaterialR.id.snackbar_content_layout)?.let { content ->
        val gap = maxOf(0, from.resources.getDimensionPixelSize(R.dimen.space_s) - view.paddingBottom)
        (content.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.bottomMargin = gap
            content.layoutParams = lp
        }
        // On a screen wider than it is high the library puts its own room under it back each time it measures.
        content.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.translationY = maxOf(0, (v.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin - gap).toFloat()
        }
    }
    (view as? ViewGroup)?.let { it.clipToPadding = false; it.clipChildren = false }
    return this
}
