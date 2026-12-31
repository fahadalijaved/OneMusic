package com.fahadali.onemusic.ui.shelf

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.library.list.GridSpans
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The sizes of a page's shelves, worked out once from the width of the list they are in ([viewportPx]), never from their content:
 * every card has a fixed width and height before anything is bound, so a carousel never measures as it scrolls.
 *
 * They are One UI 9.5's streaming shelves': the cards keep one size on every screen, a wider one shows more of them. Up to 480dp wide the
 * first starts 20dp in and they stand 12dp apart; wider, 24dp and 16dp. Carousels run to the pane's edges ([startInset] is their padding,
 * not a margin).
 */
class CardSizes private constructor(
    private val density: Float,
    val viewportPx: Int,
    /** A square card's picture. */
    val square: Int,
    /** An artist's round picture. */
    val circle: Int,
    /** The words under a square or wide card's picture with the space over them, as measured once: under a shelf's, and a grid's. */
    val textBlockPx: Int,
    private val gridTextPx: Int,
    /** The same for an artist's name, which may take two lines. */
    private val circleTextPx: Int,
) {
    val viewportDp: Float = viewportPx / density
    private val phone = viewportDp <= PHONE_TO_DP

    /** Where the first card starts, and the padding at a carousel's end. */
    val startInset: Int = px(if (phone) PHONE_INSET_DP else WIDE_INSET_DP)

    /** Between two cards. */
    val gap: Int = px(if (phone) PHONE_GAP_DP else WIDE_GAP_DP)

    /** Under a grid's row, before the next one. */
    val rowGap: Int = px(if (phone) PHONE_ROW_GAP_DP else WIDE_ROW_GAP_DP)

    private val peek = px(PEEK_DP)
    private val room = viewportPx - startInset

    /** A video card's 16:9 still. */
    val wideWidth: Int = min(px(WIDE_DP), room - gap - peek)
    val wideHeight: Int = wideWidth * 9 / 16

    /** Quick picks: two columns to a page on a wide pane, one and a peek on a phone. */
    val columnsPerPage: Int = if (viewportDp >= WIDE_PANE_DP) 2 else 1

    /** A quick-picks column's width (its four rows). */
    val columnWidth: Int = (room - peek - columnsPerPage * gap) / columnsPerPage

    /** A quick-picks row's height, and its cover. */
    val rowHeight: Int = px(ROW_DP)
    val rowArt: Int = px(ROW_ART_DP)

    /** The picture's width of a [kind] card (a row's: its whole width). */
    fun width(kind: CardKind): Int = when (kind) {
        CardKind.SQUARE -> square
        CardKind.CIRCLE -> circle
        CardKind.WIDE -> wideWidth
        CardKind.ROW -> columnWidth
    }

    /** The picture's height of a [kind] card. */
    fun artHeight(kind: CardKind): Int = when (kind) {
        CardKind.SQUARE -> square
        CardKind.CIRCLE -> circle
        CardKind.WIDE -> wideHeight
        CardKind.ROW -> rowArt
    }

    /** What a [kind] card's words take under its picture, on a shelf or in a [grid]. */
    fun textHeight(kind: CardKind, grid: Boolean): Int = if (kind == CardKind.CIRCLE) circleTextPx else if (grid) gridTextPx else textBlockPx

    /** A whole [kind] card's height (a row column: its four rows). */
    fun height(kind: CardKind): Int = when (kind) {
        CardKind.ROW -> rowHeight * ROWS_PER_COLUMN
        else -> artHeight(kind) + textHeight(kind, grid = false)
    }

    /** A quick-picks shelf's height: [rows] rows (1 to 4; a shelf of fewer songs than a column holds is only as high as they are). */
    fun quickPicksHeight(rows: Int): Int = rowHeight * rows.coerceIn(1, ROWS_PER_COLUMN)

    /** How many [kind] cards show at once, the last perhaps in part: what a carousel lays out ahead ([prefetch]). */
    fun visible(kind: CardKind): Int = ceil(room.toFloat() / (width(kind) + gap)).toInt().coerceAtLeast(1)

    /** Cards a carousel builds ahead as it comes on screen: those it shows, and the next. */
    fun prefetch(kind: CardKind): Int = visible(kind) + 1

    /** A grid's columns (Show all): two on a phone, more on wider panes. */
    val gridSpans: Int = GridSpans.albums(viewportDp.toInt())

    /** A grid cell's width. */
    val gridCell: Int = (viewportPx - 2 * startInset - (gridSpans - 1) * gap) / gridSpans

    private fun px(dp: Int): Int = (dp * density).roundToInt()

    companion object {
        const val PHONE_TO_DP = 480f
        const val PHONE_INSET_DP = 20
        const val WIDE_INSET_DP = 24
        const val PHONE_GAP_DP = 12
        const val WIDE_GAP_DP = 16
        const val PHONE_ROW_GAP_DP = 30
        const val WIDE_ROW_GAP_DP = 34

        /** How much of the next video or column of songs shows at the end of a page of them. */
        const val PEEK_DP = 40
        const val WIDE_DP = 240
        const val ROW_DP = 68
        const val ROW_ART_DP = 48
        const val ROWS_PER_COLUMN = 4
        const val WIDE_PANE_DP = 600

        /** The sizes for a list [widthPx] wide (0: not laid out yet, the screen's width is used). */
        fun of(context: Context, widthPx: Int): CardSizes {
            val res = context.resources
            val density = res.displayMetrics.density
            val width = if (widthPx > 0) widthPx else (res.configuration.screenWidthDp * density).roundToInt()
            val name = heightOf(cardTitle(context))
            val two = name + res.getDimensionPixelSize(R.dimen.card_text_gap) + heightOf(cardSubtitle(context))
            return CardSizes(
                density, width, res.getDimensionPixelSize(R.dimen.shelf_tile), res.getDimensionPixelSize(R.dimen.shelf_circle),
                textBlockPx = res.getDimensionPixelSize(R.dimen.card_text_top) + two,
                gridTextPx = res.getDimensionPixelSize(R.dimen.card_grid_text_top) + two,
                circleTextPx = res.getDimensionPixelSize(R.dimen.card_grid_text_top) + 2 * name,
            )
        }

        /** The sizes for [view]'s width. */
        fun of(view: View): CardSizes = of(view.context, view.width - view.paddingLeft - view.paddingRight)

        /** One line's height, as the card's own text views measure it. */
        private fun heightOf(line: TextView): Int {
            line.text = "Ag"
            val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            line.measure(unspecified, unspecified)
            return line.measuredHeight
        }

        /** A card's name: one line in the text colour. */
        fun cardTitle(context: Context) = line(context, R.style.TextAppearance_OneMusic_CardTitle)

        /** A card's second line: one line, smaller and grey. */
        fun cardSubtitle(context: Context) = line(context, R.style.TextAppearance_OneMusic_CardLine)

        /** One line of text in [style] that TalkBack leaves to what holds it. */
        fun line(context: Context, style: Int) = TextView(context).apply {
            TextViewCompat.setTextAppearance(this, style)
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
}
