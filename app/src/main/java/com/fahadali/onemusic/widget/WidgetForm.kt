package com.fahadali.onemusic.widget

/**
 * The widget's four forms, picked by the size the launcher gives it (any of them can be resized into another), and what each shows
 * at that size. Pure, in dp, so it runs in plain JVM tests.
 *
 * One cell is about 70n − 30 dp on paper (two rows 110 dp, three 180 dp); One UI's cells differ: a phone's 4×2 is about 300 × 125 dp
 * where Home has many rows and up to 360 × 240 dp where it has few. With that much height the large form fills it better.
 */
enum class WidgetForm {
    /** 2×2: the cover, the title and artist, and previous / play / next, one under the other. */
    SMALL,

    /** 4×1 (and One UI's 2×1): a capsule with the round cover, the song and its artist on one line, and the buttons under it. */
    PILL,

    /** 4×2: a cover as tall as the widget; beside it title and artist, a thin progress line, then Favourite, previous, play, next and Queue. */
    WIDE,

    /** 4×3 and up: a big cover and the same controls; tall enough, the song moves to the top and the queue fills the rest. */
    LARGE;

    /** Whether it says how far the song is. */
    val showsProgress: Boolean get() = this == WIDE || this == LARGE

    companion object {
        /**
         * The form for the size One UI Home says a widget has (its `semWidgetSize` option; 0 or one not known: null). Its cells differ
         * so much between grids (two rows are 133 dp on a foldable's six-column cover screen, one is 130 dp on a large screen) that dp
         * alone cannot tell a 4×2 from a bar.
         */
        fun ofOneUi(size: Int): WidgetForm? = when (size) {
            ONE_UI_SMALL, ONE_UI_WIDE_SMALL -> PILL
            ONE_UI_MEDIUM -> SMALL
            ONE_UI_LARGE -> WIDE
            ONE_UI_EXTRA_LARGE, ONE_UI_EXTRA_LARGE_LONG -> LARGE
            else -> null
        }

        /**
         * The form for a widget One UI Home calls [oneUi], [widthDp] by [heightDp]. Where it can be pulled to sizes in between, Home goes on
         * calling it by the nearest one below: three cells by two are still "medium", four by three still "large". The name is then right
         * about the grid and wrong about the room, so a widget much wider than its form, or much taller, takes the next one.
         */
        fun of(oneUi: Int, widthDp: Int, heightDp: Int): WidgetForm = when (val named = ofOneUi(oneUi)) {
            null -> pick(widthDp, heightDp)
            SMALL -> if (widthDp >= WIDE_MIN_WIDTH && widthDp >= heightDp * STRETCHED_ASPECT) WIDE else SMALL
            WIDE -> if (widthDp >= WIDE_MIN_WIDTH && heightDp >= STRETCHED_MIN_HEIGHT && heightDp * 100 >= widthDp * STRETCHED_TALL) LARGE else WIDE
            else -> named
        }

        /** The form for a widget [widthDp] wide and [heightDp] tall, on a launcher that says no more. */
        fun pick(widthDp: Int, heightDp: Int): WidgetForm = when {
            heightDp < ONE_ROW_HEIGHT || heightDp < PILL_MAX_HEIGHT && widthDp > heightDp * PILL_MIN_ASPECT -> PILL
            widthDp < WIDE_MIN_WIDTH -> SMALL
            heightDp >= LARGE_MIN_HEIGHT && heightDp * 100 >= widthDp * LARGE_MIN_ASPECT -> LARGE
            else -> WIDE
        }

        /** Whether the capsule has room for its cover beside the song (a 2×1 bar has not), at [widthDp] by [heightDp]. */
        fun pillShowsCover(widthDp: Int, heightDp: Int): Boolean = widthDp >= heightDp * PILL_COVER_MIN_ASPECT

        /** Whether the capsule has room for Shuffle and Repeat outside previous / play / next, at [widthDp] by [heightDp]. */
        fun pillShowsModes(widthDp: Int, heightDp: Int): Boolean = widthDp >= heightDp * PILL_MODES_MIN_ASPECT

        /** How many of the next songs the large form has room for at [heightDp], under a song whose cover is [coverDp]; 0 where it is too low. */
        fun largeRows(heightDp: Int, coverDp: Float = WidgetMeasures.LARGE_COVER_LISTED): Int =
            if (heightDp < UP_NEXT_MIN_HEIGHT) 0
            else ((heightDp - WidgetMeasures.LARGE_CHROME - WidgetMeasures.LARGE_LABEL - coverDp) / WidgetMeasures.LARGE_ROW).toInt().coerceIn(1, NowPlaying.UP_NEXT)

        /** Below this height the wide form's cover and controls do not fit: one row of One UI's grid is about 100 to 130 dp. */
        const val PILL_MAX_HEIGHT = 140

        /** One row on any grid: the bar, however narrow. */
        const val ONE_ROW_HEIGHT = 80

        /** Between the two, the bar is much wider than tall. */
        const val PILL_MIN_ASPECT = 2.8f
        const val WIDE_MIN_WIDTH = 200

        /** A 2×2 this much wider than tall has been pulled to three cells; a 4×2 this tall (and this share of its width, in percent) to three rows. */
        const val STRETCHED_ASPECT = 1.6f
        const val STRETCHED_MIN_HEIGHT = 180
        const val STRETCHED_TALL = 58
        const val LARGE_MIN_HEIGHT = 250

        /** Height at least this share of the width (in percent): a 4×2 stays wide, a 4×3 and a 4×4 are large. */
        const val LARGE_MIN_ASPECT = 62
        const val PILL_COVER_MIN_ASPECT = 2.6f
        const val PILL_MODES_MIN_ASPECT = 3.64f
        const val UP_NEXT_MIN_HEIGHT = 300

        /** One UI Home's sizes (`semWidgetSize`). */
        const val ONE_UI_SMALL = 2
        const val ONE_UI_WIDE_SMALL = 4
        const val ONE_UI_MEDIUM = 8
        const val ONE_UI_LARGE = 16
        const val ONE_UI_EXTRA_LARGE = 32
        const val ONE_UI_EXTRA_LARGE_LONG = 64
    }
}
