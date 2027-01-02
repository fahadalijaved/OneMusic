package com.fahadali.onemusic.widget

/**
 * The size of every part of a widget, from the widget's own size, so it keeps its proportions on every grid (one row is 49 dp on a
 * foldable's cover screen and twice that on a phone's four columns). In dp, text too: a widget's height does not grow with the text size.
 *
 * The bar's and the 2x2's are One UI 9.5's own music widget's. That measures pictures and buttons by the widget's height and its words and
 * margins by one row of the home screen, which it asks the launcher for. Here a row is the bar's whole height, and [ROW_OF_TWO] of the
 * height of a 2x2, whose two rows have a gap and their names between them. The 4x2 and larger are sizes only this app has.
 *
 * Pure, so it runs in plain JVM tests.
 */
data class WidgetMeasures(
    /** The cover's side, and its corner radius. */
    val cover: Float,
    val coverRadius: Float,
    /** The room before the cover, between it and what is beside or under it, above and under everything, and at the far end. */
    val start: Float,
    val gap: Float,
    val top: Float,
    val bottom: Float,
    val end: Float,
    /** The song's size and its artist's, and the height of the line each stands in (0: as high as the words). */
    val title: Float,
    val artist: Float,
    val titleLine: Float = 0f,
    val artistLine: Float = 0f,
    /** The bar: how much further in than the buttons the song starts. */
    val titleInset: Float = 0f,
    /** The buttons' row (the bar's goes on down to the edge for the finger), play's disc (0: none), and the glyphs: play's, the skips', the outer two's. */
    val row: Float,
    val disc: Float,
    val playGlyph: Float,
    val glyph: Float,
    val outerGlyph: Float = glyph,
    /** Favourite and Queue, or Shuffle and Repeat, fit outside the three in the middle. */
    val five: Boolean,
    /** What an outer button is wide besides its share of the row, so that all five are the same distance apart, and how far in its glyph stands. */
    val outer: Float = (glyph + disc) / 2f,
    val outerInset: Float = -glyph * OPTICAL,
    /** The 2x2 that is all cover: how high the strip with the title and the buttons is. */
    val strip: Float = 0f,
) {
    /** The bar: how far down its row a glyph [side] tall stands. */
    fun drop(side: Float): Float = (row - side) / 2f

    companion object {
        /** [queued]: how many songs come next; fewer than there is room for leave it to the large form's cover. */
        fun of(form: WidgetForm, widthDp: Int, heightDp: Int, queued: Int = NowPlaying.UP_NEXT): WidgetMeasures {
            val w = widthDp.toFloat()
            val h = heightDp.toFloat()
            return when (form) {
                WidgetForm.PILL -> {
                    // Five boxes of .484 of the height, the same distance apart; the cover's circle has .13 over and under it.
                    val row = h * 0.484f
                    val line = h * 0.24f
                    val modes = h * 0.27f / MODE_DRAWN
                    val (above, below) = h * 0.12f to h * 0.09f
                    WidgetMeasures(
                        cover = h * 0.74f, coverRadius = h * 0.37f,
                        start = h * 0.12f, gap = h * 0.12f, top = above + (h - above - below - line - row) / 2f, bottom = 0f, end = h * 0.24f,
                        title = h * 0.18f, artist = h * 0.18f, titleLine = line, titleInset = h * 0.06f,
                        row = row, disc = 0f, playGlyph = h * 0.3f / PLAY_DRAWN, glyph = h * 0.22f / SKIP_DRAWN, outerGlyph = modes,
                        five = WidgetForm.pillShowsModes(widthDp, heightDp), outer = row / 2f, outerInset = (row - modes) / 2f,
                    )
                }
                WidgetForm.SMALL -> {
                    // Tall ones (two cells wide, three or more high) keep the proportions of two by two, in the middle.
                    val s = minOf(h, w * 1.35f)
                    val unit = s * ROW_OF_TWO
                    val disc = s * 0.295f * DISC_DRAWN
                    WidgetMeasures(
                        cover = s * 0.352f, coverRadius = COVER_CORNER,
                        start = unit * 0.12f, gap = unit * 0.06f, top = unit * 0.18f, bottom = unit * 0.09f, end = unit * 0.12f,
                        title = unit * 0.195f, artist = unit * 0.165f, titleLine = unit * 0.26f, artistLine = unit * 0.22f,
                        row = s * 0.295f, disc = disc, playGlyph = disc * 0.5f, glyph = s * 0.082f / SKIP_DRAWN,
                        five = false,
                    )
                }
                WidgetForm.WIDE -> {
                    val inset = (h * 0.1f).coerceIn(11f, 18f)
                    val cover = minOf(h - 2 * inset, w * 0.32f, WIDE_COVER_MAX)
                    val column = w - inset - cover - WIDE_GAP - inset * 1.4f
                    val disc = (h * 0.3f).coerceIn(36f, 44f)
                    val glyph = (h * 0.155f).coerceIn(20f, 22f)
                    WidgetMeasures(
                        cover = cover, coverRadius = COVER_CORNER,
                        start = inset, gap = WIDE_GAP, top = 0f, bottom = 0f, end = inset * 1.4f,
                        title = (h * 0.12f).coerceIn(15f, 19f), artist = (h * 0.095f).coerceIn(12f, 15f),
                        row = disc, disc = disc, playGlyph = disc * 0.5f, glyph = glyph,
                        five = fits(column, glyph, disc),
                    )
                }
                WidgetForm.LARGE -> {
                    val upNext = minOf(WidgetForm.largeRows(heightDp), queued).let { if (it > 0) LARGE_LABEL + it * LARGE_ROW else 0f }
                    val cover = (h - LARGE_CHROME - upNext).coerceIn(LARGE_COVER_MIN, minOf(LARGE_COVER_MAX, w * 0.5f))
                    WidgetMeasures(
                        cover = cover, coverRadius = COVER_CORNER,
                        start = LARGE_SIDE, gap = 16f, top = LARGE_SIDE, bottom = 14f, end = LARGE_SIDE,
                        title = 19f, artist = 14f,
                        row = LARGE_DISC, disc = LARGE_DISC, playGlyph = LARGE_DISC * 0.5f, glyph = 23f,
                        five = fits(w - 2 * LARGE_SIDE, 23f, LARGE_DISC),
                    )
                }
            }
        }

        /** The 2x2 that is all cover ([WidgetLook.fullCover]): a title and the buttons on a strip along its foot. */
        fun full(widthDp: Int, heightDp: Int): WidgetMeasures {
            // A tall one keeps the strip of two by two, and gives the rest to the cover.
            val s = minOf(heightDp.toFloat(), widthDp * 1.23f)
            val unit = s * ROW_OF_TWO
            val row = s * 0.28f
            val disc = s * 0.295f * DISC_DRAWN
            val (above, line, below) = Triple(s * 0.045f, s * 0.115f, s * 0.03f)
            return WidgetMeasures(
                cover = s, coverRadius = 0f,
                start = unit * 0.2f, gap = 0f, top = above, bottom = below, end = unit * 0.2f,
                title = unit * 0.225f, artist = 0f, titleLine = line,
                row = row, disc = disc, playGlyph = disc * 0.5f, glyph = s * 0.082f / SKIP_DRAWN,
                five = false, strip = above + line + row + below,
            )
        }

        /** One row of the home screen, as a share of a widget two rows high. */
        const val ROW_OF_TWO = 0.367f

        /** A cover's corners, on every form but the bar. */
        const val COVER_CORNER = 12f

        /** How much of its box each glyph fills from top to bottom, and play's disc of the button's. */
        private const val PLAY_DRAWN = 0.64f
        private const val SKIP_DRAWN = 0.4545f
        private const val MODE_DRAWN = 0.667f
        private const val DISC_DRAWN = 0.71f

        /** An outer glyph stands this much of its box past the row's end, so that its strokes and not its box are in line with the text. */
        private const val OPTICAL = 0.13f
        private const val WIDE_COVER_MAX = 150f
        private const val WIDE_GAP = 16f

        /** Whether four [glyph]s and the [disc] have [room], with [GAP_MIN] between them. */
        private fun fits(room: Float, glyph: Float, disc: Float) = room >= 4 * glyph + disc + 4 * GAP_MIN

        private const val GAP_MIN = 12f
        private const val LARGE_SIDE = 18f
        private const val LARGE_DISC = 48f

        /** The large form's height besides its cover: padding, the progress line (17) and the buttons (58). */
        const val LARGE_CHROME = 18f + 17f + 58f + 14f

        /** Up next: its label, each of its songs, and the least the cover over them is. */
        const val LARGE_LABEL = 28f
        const val LARGE_ROW = 46f
        const val LARGE_COVER_LISTED = 68f
        private const val LARGE_COVER_MIN = 64f
        private const val LARGE_COVER_MAX = 240f
    }
}
