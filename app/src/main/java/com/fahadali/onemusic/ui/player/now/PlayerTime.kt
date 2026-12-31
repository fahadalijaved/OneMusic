package com.fahadali.onemusic.ui.player.now

import android.content.Context
import com.fahadali.onemusic.R
import java.util.Locale

/** Times as the player writes them: "3:07", "1:02:45". */
object PlayerTime {

    fun format(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val h = total / 3600
        val m = (total / 60) % 60
        val s = total % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /** What is left of a song of [durationMs] at [positionMs], rounded up so it reaches 0:00 only at the very end. */
    fun remaining(positionMs: Long, durationMs: Long): Long {
        val left = (durationMs - positionMs).coerceAtLeast(0)
        return (left + 999) / 1000 * 1000
    }

    /** The time at the end of the bar: what is left ("-1:20"), or the song's [whole] length. */
    fun end(context: Context, positionMs: Long, durationMs: Long, whole: Boolean): String =
        if (whole) format(durationMs) else context.getString(R.string.now_playing_remaining, format(remaining(positionMs, durationMs)))
}
