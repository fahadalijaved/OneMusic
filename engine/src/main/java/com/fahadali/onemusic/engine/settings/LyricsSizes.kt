package com.fahadali.onemusic.engine.settings

/** How large the lyrics are written in the player (Settings > Lyrics > Lyrics text size), on top of the phone's own font size. */
object LyricsSizes {
    const val SMALL = "small"
    const val MEDIUM = "medium"
    const val LARGE = "large"
    val ALL = listOf(SMALL, MEDIUM, LARGE)

    /** How much of the usual size [size] is. */
    fun scale(size: String): Float = when (size) {
        SMALL -> 0.78f
        LARGE -> 1.18f
        else -> 1f
    }
}
