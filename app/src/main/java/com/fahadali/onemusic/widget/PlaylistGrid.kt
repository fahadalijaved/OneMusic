package com.fahadali.onemusic.widget

/**
 * How many playlists a widget shows and how large, from the widget's own size in dp: tiles as large as fit with at least [LEAST] a side,
 * never so few that a wide widget has two huge ones, and none for playlists that are not there. Pure, so it runs in plain JVM tests.
 */
data class PlaylistGrid(
    val columns: Int,
    val rows: Int,
    /** A cover's side. */
    val cover: Float,
    /** The name under each cover shows (there is room for it, and it is wide enough to say something). */
    val named: Boolean,
    /** The room round everything, and between two tiles. */
    val side: Float,
    val gap: Float,
) {
    val count: Int get() = columns * rows

    companion object {
        /** The grid for [there] playlists on a widget of this size. */
        fun of(widthDp: Int, heightDp: Int, there: Int = Int.MAX_VALUE): PlaylistGrid {
            val some = there.coerceAtLeast(1)
            val largest = if (some <= FEW) LARGEST_OF_FEW else LARGEST
            val short = minOf(widthDp, heightDp).toFloat()
            val side = (short * 0.09f).coerceIn(8f, 16f)
            val gap = (short * 0.07f).coerceIn(7f, 14f)
            var best: PlaylistGrid? = null
            for (columns in 1..minOf(MOST_COLUMNS, some)) for (rows in 1..MOST_ROWS) for (named in listOf(true, false)) {
                // A row with nothing in it, or so few that the rest could not even be turned to.
                if ((rows - 1) * columns >= some || columns * rows < minOf(3, some)) continue
                val w = (widthDp - 2 * side - (columns - 1) * gap) / columns
                val h = (heightDp - 2 * side - (rows - 1) * gap) / rows - if (named) NAME else 0f
                val cover = minOf(w, h, largest)
                if (cover < if (named) LEAST_NAMED else LEAST) continue
                val grid = PlaylistGrid(columns, rows, cover, named, side, gap)
                val better = best == null || grid.worth(widthDp, heightDp, some) > best.worth(widthDp, heightDp, some)
                // On a wide widget a list is told by its name, and opened by it: names go before size.
                if (if (widthDp >= WIDE && best != null && best.named != named) named else better) best = grid
            }
            return best ?: PlaylistGrid(1, 1, (short - 2 * side).coerceAtLeast(24f), false, side, gap)
        }

        private const val MOST_COLUMNS = 5
        private const val MOST_ROWS = 4
        private const val LEAST = 32f
        private const val LEAST_NAMED = 46f
        private const val LARGEST = 76f

        /** From this width on every list has its name. */
        private const val WIDE = 280

        /** Up to this many may be larger, so that a large widget is not empty round them. */
        private const val FEW = 4
        private const val LARGEST_OF_FEW = 132f

        /** The line of text under a cover, with the air over it. */
        const val NAME = 19f
    }

    /** How well the covers fill the widget; names count, and so does having at least four to pick from. */
    private fun worth(widthDp: Int, heightDp: Int, there: Int): Float {
        val shown = minOf(count, there)
        val filled = shown * cover * cover / (widthDp * heightDp)
        val choice = when {
            shown >= minOf(there, 4) -> 1.6f
            shown == 3 -> 1.1f
            shown == 2 -> 1f
            else -> 0.6f
        }
        return filled * (if (named) 1.45f else 1f) * choice
    }
}
