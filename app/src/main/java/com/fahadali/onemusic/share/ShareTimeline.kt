package com.fahadali.onemusic.share

/**
 * The picked lines on the share video's clock: which stretches of the song play, back to back, and when each line is lit in the
 * video. Lines that run on from each other share one stretch, so a verse plays as one take; a skip (a gap on the card) cuts straight
 * to the next. At most [MAX_SHARE_MS] in all; a line shorter than [MIN_LINE_MS] is a stamp glitch and is left out.
 */
class ShareTimeline(
    /** Start and end of each stretch of the song (song ms). */
    val segments: List<LongArray>,
    /** Each line played (its index in the request) and when it is lit, in video ms. */
    val windows: List<LineWindow>,
    /** The video's length (ms). */
    val durationMs: Long,
) {
    class LineWindow(val line: Int, val fromMs: Long, val toMs: Long)

    /** Where in the song the video is at [videoUs] (microseconds): the stretches laid end to end. */
    fun songMsAt(videoUs: Long): Long {
        var left = (videoUs / 1000).coerceAtLeast(0L)
        for (segment in segments) {
            val length = segment[1] - segment[0]
            if (left < length) return segment[0] + left
            left -= length
        }
        return segments.lastOrNull()?.get(1) ?: 0L
    }

    companion object {
        /** A story clip's usual limit. */
        const val MAX_SHARE_MS = 60_000L

        /** Shorter than this and a "line" is a stamp glitch, not something sung. */
        const val MIN_LINE_MS = 300L

        /** The timeline for [lines], or null when none of them carry a time (unsynced lyrics: no video). */
        fun of(lines: List<LyricsShareLine>): ShareTimeline? {
            val segments = mutableListOf<LongArray>()
            val windows = mutableListOf<LineWindow>()
            var cursor = 0L
            lines.forEachIndexed { index, line ->
                if (line.isGap) return@forEachIndexed
                val start = line.startMs ?: return@forEachIndexed
                val room = MAX_SHARE_MS - cursor
                if (room <= MIN_LINE_MS) return@forEachIndexed
                val end = minOf(line.endMs ?: return@forEachIndexed, start + room)
                if (end - start < MIN_LINE_MS) return@forEachIndexed
                val last = segments.lastOrNull()
                if (last != null && last[1] == start) last[1] = end else segments += longArrayOf(start, end)
                windows += LineWindow(index, cursor, cursor + end - start)
                cursor += end - start
            }
            return if (windows.isEmpty()) null else ShareTimeline(segments, windows, cursor)
        }
    }
}
