package com.fahadali.onemusic.ui.common

import android.graphics.Typeface
import android.os.Build

/**
 * One UI's own font for text that is drawn in code; styles name it with `@string/one_ui_font`.
 *
 * Android's default font is Roboto on a Galaxy too, so text that asks for nothing stands out beside
 * One UI's own. A phone without the font falls back to its default one.
 */
object OneUiFont {

    const val REGULAR = 400
    const val SEMI_BOLD = 600
    const val BOLD = 700

    // As the One UI library has it: the font with every weight came with Android 14.
    private val family = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) "sec" else "sec-roboto-light"

    fun of(weight: Int): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.create(family, Typeface.NORMAL), weight, false)
        } else {
            Typeface.create(family, if (weight >= SEMI_BOLD) Typeface.BOLD else Typeface.NORMAL)
        }
}
