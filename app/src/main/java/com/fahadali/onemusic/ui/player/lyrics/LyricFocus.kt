package com.fahadali.onemusic.ui.player.lyrics

import com.fahadali.onemusic.engine.lyrics.LyricLine

/**
 * Which lines are being sung at a position, answered every frame without creating anything: the lines' start and end times are kept in
 * arrays once, and the last line started is found by a binary search over the start times.
 *
 * Every unfinished vocal stays active, including overlaps spanning more than two rows: a line is active from its start until its
 * known end (or its answering vocal's end); the last line started is always active. A line with no known end is active only until
 * the next line starts.
 */
class LyricFocus(lines: List<LyricLine>) {
    val size: Int = lines.size
    private val starts = LongArray(size) { lines[it].timeMs }
    private val ends = LongArray(size) { lines[it].endMs }
    private val endKnown = BooleanArray(size) { i -> lines[i].let { it.hasKnownEnd || it.background?.hasKnownEnd == true } }
    private val gap = BooleanArray(size) { lines[it].isGap }

    /** Start times in order (as providers give them): a binary search finds the last started; otherwise a scan does. */
    private val sorted: Boolean = (1 until size).all { starts[it] >= starts[it - 1] }

    fun startOf(index: Int): Long = starts[index]

    fun endOf(index: Int): Long = ends[index]

    fun isGap(index: Int): Boolean = gap[index]

    /** The last line whose start is at or before [positionMs]; -1 before the first. */
    fun latestAt(positionMs: Long): Int {
        if (size == 0) return -1
        if (!sorted) {
            var found = -1
            for (i in 0 until size) if (starts[i] <= positionMs) found = i
            return found
        }
        var lo = 0
        var hi = size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= positionMs) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /** Whether line [index] is active at [positionMs], given [latest] = [latestAt] of that position. */
    fun isActive(index: Int, positionMs: Long, latest: Int): Boolean {
        if (index < 0 || index > latest) return false
        if (index == latest) return true
        return !gap[index] && endKnown[index] && starts[index] <= positionMs && positionMs < ends[index]
    }

    /** The uppermost active line at [positionMs] (the one the list anchors on), -1 when none. */
    fun firstActive(positionMs: Long): Int {
        val latest = latestAt(positionMs)
        if (latest < 0) return -1
        for (i in 0..latest) if (isActive(i, positionMs, latest)) return i
        return latest
    }

    /**
     * How long before a line lands the list starts moving to it, and how long the move takes: the silence between the line being sung
     * and the next, kept within [SCROLL_LEAD_MIN_MS]..[SCROLL_LEAD_MAX_MS] (a held breath in one song, half a verse in another).
     */
    fun scrollLead(positionMs: Long): Long {
        val current = latestAt(positionMs)
        // Before the first line there is no run-up to measure.
        if (current < 0 || current + 1 >= size) return SCROLL_LEAD_MIN_MS
        return (starts[current + 1] - ends[current]).coerceIn(SCROLL_LEAD_MIN_MS, SCROLL_LEAD_MAX_MS)
    }

    companion object {
        const val SCROLL_LEAD_MIN_MS = 350L
        const val SCROLL_LEAD_MAX_MS = 500L
    }
}

/** Every line active at [positionMs] (see [LyricFocus]), as a list: for tests and one-off reads, not for frames. */
fun activeLyricRows(lines: List<LyricLine>, positionMs: Long): List<Int> {
    val focus = LyricFocus(lines)
    val latest = focus.latestAt(positionMs)
    if (latest < 0) return emptyList()
    return (0..latest).filter { focus.isActive(it, positionMs, latest) }
}
