package com.fahadali.onemusic.engine.format

/**
 * A track length or position the way music lists show it: "m:ss" below an hour, "h:mm:ss" from an hour on.
 * Negative values count as zero; partial seconds are dropped. Western digits in every locale.
 */
fun formatDuration(millis: Long): String {
    val totalSeconds = millis.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) "$hours:${twoDigits(minutes)}:${twoDigits(seconds)}" else "$minutes:${twoDigits(seconds)}"
}

private fun twoDigits(value: Long): String = value.toString().padStart(2, '0')
