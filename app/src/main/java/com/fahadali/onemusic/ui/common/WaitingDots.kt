package com.fahadali.onemusic.ui.common

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import kotlinx.coroutines.delay

/**
 * [words] with three dots after them that come one by one and go together, over and over, until it is cancelled: something is under way.
 * The dots not shown yet keep their room, so nothing moves; TalkBack only ever hears the words.
 */
suspend fun TextView.waitWith(words: CharSequence) {
    contentDescription = words
    try {
        var shown = 0
        while (true) {
            text = SpannableString("$words$DOTS").apply {
                if (shown < DOTS.length) setSpan(ForegroundColorSpan(Color.TRANSPARENT), words.length + shown, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            shown = (shown + 1) % (DOTS.length + 1)
            delay(DOT_MS)
        }
    } finally {
        contentDescription = null
    }
}

private const val DOTS = "..."
private const val DOT_MS = 400L
