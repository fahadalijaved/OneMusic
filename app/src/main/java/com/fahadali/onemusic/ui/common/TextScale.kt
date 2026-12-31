package com.fahadali.onemusic.ui.common

import android.util.TypedValue
import android.widget.TextView

/**
 * One UI's cap on a text that shares a line with others: it follows the phone's text size up to [most] times its own, so that a very large
 * size does not leave a name no room beside a number. Text on a line of its own has no cap.
 */
fun TextView.capTextScale(most: Float = 1.3f) {
    val scale = resources.configuration.fontScale
    if (scale > most) setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * most / scale)
}
