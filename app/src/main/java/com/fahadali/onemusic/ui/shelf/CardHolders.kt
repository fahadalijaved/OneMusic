package com.fahadali.onemusic.ui.shelf

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.player.queue.PlayingDotsDrawable
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.R as OuiR

/** What a shelf's cards do when they are tapped or long-pressed. */
interface CardListener {
    /** [card] was tapped (only while cards take taps). */
    fun onCard(card: ShelfCard, view: View)

    /** [card] was long-pressed, or a row's More options tapped: its menu at [anchor]. True when one was shown. */
    fun onCardMore(card: ShelfCard, anchor: View): Boolean = false
}

/** What a card shows besides its content: whether it takes taps, and whether it is the one playing (and the music is running). */
data class CardState(val interactive: Boolean = true, val playing: Boolean = false, val running: Boolean = false)

/**
 * The parts of a card's picture box: the cover, the glyph under it while there is none, the now-playing dots and the offline badge,
 * in the box's corner. Shared by cards and quick-picks rows.
 */
internal class ArtParts(context: Context, val box: FrameLayout, glyphPx: Int, markPx: Int) {
    val glyph = ImageView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        imageTintList = ColorStateList.valueOf(ThemeColors.textSecondary(context))
    }
    val art = ImageView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.CENTER_CROP
    }

    /** The dots (playing) or the offline glyph (unavailable), on a small card-coloured circle. */
    val mark = ImageView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(ThemeColors.card(context), MARK_ALPHA))
        }
        val pad = markPx / 5
        setPadding(pad, pad, pad, pad)
        visibility = View.GONE
    }
    private val dots = PlayingDotsDrawable(markPx, ThemeColors.attr(context, androidx.appcompat.R.attr.colorPrimary))
    private val offline = context.getDrawable(OuiR.drawable.ic_oui_wifi_no_connection)?.mutate()?.apply {
        setTint(ThemeColors.textSecondary(context))
    }
    private var glyphRes = 0
    var boundArt: String? = null
    private var shown = Mark.NONE

    private enum class Mark { NONE, DOTS, OFFLINE }

    init {
        box.addView(glyph, FrameLayout.LayoutParams(glyphPx, glyphPx, Gravity.CENTER))
        box.addView(art, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val margin = markPx / 4
        box.addView(
            mark,
            FrameLayout.LayoutParams(markPx, markPx, Gravity.BOTTOM or Gravity.END).apply { setMargins(margin, margin, margin, margin) },
        )
    }

    fun setGlyph(res: Int) {
        if (res == glyphRes) return
        glyphRes = res
        glyph.setImageResource(res)
    }

    /** Loads [uri] decoded at [sizePx] by [heightPx] (the box's size), unless it is already on screen. */
    fun load(uri: String?, sizePx: Int, heightPx: Int = sizePx) {
        if (boundArt == uri && (uri == null || art.drawable != null)) return
        boundArt = uri
        art.setImageDrawable(null)
        Artwork.load(art, uri, sizePx = sizePx, heightPx = heightPx)
    }

    /** The dots while [playing] (moving while [running]), else the offline glyph when [unavailable], else nothing. */
    fun setMark(playing: Boolean, running: Boolean, unavailable: Boolean) {
        val want = when {
            playing -> Mark.DOTS
            unavailable -> Mark.OFFLINE
            else -> Mark.NONE
        }
        if (want != shown) {
            shown = want
            mark.visibility = if (want == Mark.NONE) View.GONE else View.VISIBLE
            mark.setImageDrawable(
                when (want) {
                    Mark.DOTS -> dots
                    Mark.OFFLINE -> offline
                    Mark.NONE -> null
                },
            )
        }
        dots.setPlaying(want == Mark.DOTS && running)
    }

    /** The card left the screen: its picture request is cancelled, so a fling never decodes covers no one sees. */
    fun recycle() {
        art.dispose()
        art.setImageDrawable(null)
        boundArt = null
        dots.setPlaying(false)
    }

    companion object {
        private const val MARK_ALPHA = 0xE6
    }
}

/**
 * A square, round or 16:9 card: the picture, then the title and the line under it, one line each, aligned to the start a little in from the
 * picture's edge. An artist's is a circle with the name alone under it, in up to two lines. Its size is fixed when it is made
 * ([CardSizes]); binding never changes it. The whole card is one rounded ripple and one TalkBack item.
 */
@SuppressLint("ViewConstructor")
class CardHolder private constructor(view: LinearLayout, val kind: CardKind) : RecyclerView.ViewHolder(view) {
    private val box = FrameLayout(view.context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val parts: ArtParts
    private val title = CardSizes.cardTitle(view.context)
    private val subtitle = CardSizes.cardSubtitle(view.context)
    private var sized: CardSizes? = null
    private var cellWidth = 0
    private var artWidth = 0
    private var artHeight = 0
    private var card: ShelfCard? = null
    private var state = CardState()

    /** Who hears the card's taps (the adapter that bound it). */
    var listener: CardListener? = null

    init {
        val ctx = view.context
        val res = view.resources
        view.orientation = LinearLayout.VERTICAL
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        view.isFocusable = true
        val outline = res.getDimensionPixelSize(R.dimen.art_outline)
        if (kind == CardKind.CIRCLE) Artwork.styleCircle(box, outline) else Artwork.styleBox(box, res.getDimension(R.dimen.tile_radius), outline)
        parts = ArtParts(ctx, box, res.getDimensionPixelSize(R.dimen.tile_glyph), res.getDimensionPixelSize(R.dimen.card_mark))
        parts.setGlyph(glyphFor(kind, playable = false))
        view.addView(box)
        val side = if (kind == CardKind.CIRCLE) 0 else res.getDimensionPixelSize(R.dimen.cover_words_side)
        fun words(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
            marginStart = side
            marginEnd = side
        }
        view.addView(title, words(res.getDimensionPixelSize(R.dimen.card_text_top)))
        view.addView(subtitle, words(res.getDimensionPixelSize(R.dimen.card_text_gap)))
        if (kind == CardKind.CIRCLE) {
            title.isSingleLine = false
            title.maxLines = 2
            subtitle.visibility = View.GONE
        }
        view.foreground = ThemeColors.roundedRipple(ctx, RIPPLE_DP)
        view.setOnClickListener { v ->
            val card = card ?: return@setOnClickListener
            if (state.interactive) listener?.onCard(card, v)
        }
        view.setOnLongClickListener { v ->
            val card = card ?: return@setOnLongClickListener false
            state.interactive && listener?.onCardMore(card, v) == true
        }
    }

    /** Sizes the card for [sizes] ([gridCell] > 0: a grid's cell that wide, square). Only does something when they changed. */
    fun applySizes(sizes: CardSizes, gridCell: Int = 0) {
        if (sizes === sized && gridCell == cellWidth) return
        sized = sizes
        cellWidth = gridCell
        val width = if (gridCell > 0) gridCell else sizes.width(kind)
        val artHeight = when {
            gridCell == 0 -> sizes.artHeight(kind)
            kind == CardKind.WIDE -> gridCell * 9 / 16
            else -> gridCell
        }
        box.layoutParams = LinearLayout.LayoutParams(width, artHeight)
        artWidth = width
        this.artHeight = artHeight
        val roomy = gridCell > 0 || kind == CardKind.CIRCLE
        title.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = title.resources.getDimensionPixelSize(if (roomy) R.dimen.card_grid_text_top else R.dimen.card_text_top)
        }
        val height = artHeight + sizes.textHeight(kind, grid = gridCell > 0)
        val lp = itemView.layoutParams as? RecyclerView.LayoutParams ?: RecyclerView.LayoutParams(width, height)
        lp.width = if (gridCell > 0) RecyclerView.LayoutParams.MATCH_PARENT else width
        lp.height = height
        itemView.layoutParams = lp
    }

    /** Shows [card] in [state]. Nothing here formats text: the card's texts come written. */
    fun bind(card: ShelfCard, state: CardState) {
        this.card = card
        title.text = card.title
        subtitle.text = card.line
        if (kind != CardKind.CIRCLE) subtitle.visibility = if (card.subtitle.isEmpty()) View.INVISIBLE else View.VISIBLE
        itemView.contentDescription = card.description
        parts.setGlyph(if ((card.target as? CardTarget.Kept)?.folder == true) OuiR.drawable.ic_oui_folder_outline else glyphFor(kind, card.playable))
        parts.load(card.art, artWidth, artHeight)
        bindState(state)
    }

    /** The song playing now: the card is marked when it is that song (a grid's cards, which no carousel tells). */
    fun setPlaying(playing: com.fahadali.onemusic.engine.model.Song?, running: Boolean) {
        val id = card?.song?.videoId ?: return bindState(state.copy(playing = false, running = running))
        bindState(state.copy(playing = id == playing?.videoId, running = running))
    }

    /** Only what [state] changes: taps on or off, the playing mark, the dimming. */
    fun bindState(state: CardState) {
        this.state = state
        val card = card ?: return
        itemView.isEnabled = state.interactive
        val alpha = if (card.unavailable) UNAVAILABLE_ALPHA else 1f
        box.alpha = alpha
        title.alpha = alpha
        subtitle.alpha = alpha
        parts.setMark(state.playing, state.running, card.unavailable)
    }

    fun recycle() {
        parts.recycle()
        card = null
    }

    companion object {
        private const val RIPPLE_DP = 12f
        const val UNAVAILABLE_ALPHA = 0.4f

        fun create(parent: ViewGroup, kind: CardKind, sizes: CardSizes, gridCell: Int = 0): CardHolder {
            val view = LinearLayout(parent.context)
            view.layoutParams = RecyclerView.LayoutParams(0, 0)
            return CardHolder(view, kind).apply { applySizes(sizes, gridCell) }
        }

        fun glyphFor(kind: CardKind, playable: Boolean): Int = when {
            kind == CardKind.CIRCLE -> OuiR.drawable.ic_oui_contact_outline
            kind == CardKind.WIDE -> OuiR.drawable.ic_oui_video_outline
            playable -> OuiR.drawable.ic_oui_audio_outline
            else -> R.drawable.ic_album_outline
        }
    }
}

/**
 * A quick-picks track row: the 48dp cover, the title and the artist, and More options. Four of them make a column
 * ([QuickColumnHolder]). A chart's has the song's place ([rank]) between the cover and the title. The song playing now is marked on the
 * cover.
 */
@SuppressLint("ViewConstructor")
class QuickRowView(context: Context, sizes: CardSizes, rank: View? = null) : LinearLayout(context) {
    private val box = FrameLayout(context)
    private val parts: ArtParts
    private val title = CardSizes.line(context, R.style.TextAppearance_OneMusic_ShelfSong)
    private val subtitle = CardSizes.line(context, R.style.TextAppearance_OneMusic_ShelfSongLine)
    val more = ImageButton(context)
    var card: ShelfCard? = null
        private set
    private var state = CardState()
    private var artPx = sizes.rowArt
    var listener: CardListener? = null

    init {
        val res = resources
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
        Artwork.styleBox(box, res.getDimension(R.dimen.track_art_radius), res.getDimensionPixelSize(R.dimen.art_outline))
        parts = ArtParts(context, box, sizes.rowArt, res.getDimensionPixelSize(R.dimen.row_mark))
        parts.setGlyph(R.drawable.ic_cover_note)
        parts.glyph.imageTintList = null
        addView(box, LayoutParams(sizes.rowArt, sizes.rowArt))
        val space = res.getDimensionPixelSize(R.dimen.shelf_song_gap)
        rank?.let { addView(it, LayoutParams(res.getDimensionPixelSize(R.dimen.rank_width), LayoutParams.WRAP_CONTENT).apply { marginStart = space }) }
        val texts = LinearLayout(context).apply {
            orientation = VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(title)
            addView(subtitle)
        }
        addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = space })
        more.setImageResource(OuiR.drawable.ic_oui_more)
        more.imageTintList = ColorStateList.valueOf(context.getColor(R.color.list_text_second))
        more.background = ThemeColors.roundedRipple(context, MORE_RIPPLE_DP)
        more.scaleType = ImageView.ScaleType.CENTER
        val button = res.getDimensionPixelSize(R.dimen.touch_min)
        addView(more, LayoutParams(button, button))
        background = ThemeColors.roundedRipple(context, ROW_RIPPLE_DP)
        Press.row(this)
        setOnClickListener { v -> card?.let { if (state.interactive) listener?.onCard(it, v) } }
        setOnLongClickListener { v -> card?.let { state.interactive && listener?.onCardMore(it, v) == true } ?: false }
        more.setOnClickListener { v -> card?.let { if (state.interactive) listener?.onCardMore(it, v) } }
    }

    fun bind(card: ShelfCard, state: CardState) {
        this.card = card
        visibility = VISIBLE
        title.text = card.title
        subtitle.text = card.line
        contentDescription = card.description
        more.contentDescription = card.moreDescription
        parts.load(card.art, artPx)
        bindState(state)
    }

    fun bindState(state: CardState) {
        this.state = state
        val card = card ?: return
        isEnabled = state.interactive
        // Offline a row has no menu (nothing in it can be done without the network): its More options is dimmed with the row.
        more.isEnabled = state.interactive && !card.unavailable
        val alpha = if (card.unavailable) CardHolder.UNAVAILABLE_ALPHA else 1f
        box.alpha = alpha
        title.alpha = alpha
        subtitle.alpha = alpha
        more.alpha = alpha
        parts.setMark(state.playing, state.running, card.unavailable)
    }

    fun clear() {
        card = null
        visibility = INVISIBLE
        parts.recycle()
    }

    companion object {
        private const val MORE_RIPPLE_DP = 24f
        private const val ROW_RIPPLE_DP = 12f
    }
}

/** A column of four quick-picks rows, as wide as [CardSizes.columnWidth]. */
class QuickColumnHolder private constructor(view: LinearLayout, sizes: CardSizes) : RecyclerView.ViewHolder(view) {
    val rows: List<QuickRowView> = List(CardSizes.ROWS_PER_COLUMN) { QuickRowView(view.context, sizes) }

    init {
        view.orientation = LinearLayout.VERTICAL
        rows.forEach { view.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, sizes.rowHeight)) }
        view.layoutParams = RecyclerView.LayoutParams(sizes.columnWidth, sizes.height(CardKind.ROW))
    }

    fun bind(cards: List<ShelfCard>, states: (Int) -> CardState, listener: CardListener) {
        rows.forEachIndexed { i, row ->
            row.listener = listener
            val card = cards.getOrNull(i)
            if (card == null) row.clear() else row.bind(card, states(i))
        }
    }

    fun recycle() = rows.forEach(QuickRowView::clear)

    companion object {
        fun create(parent: ViewGroup, sizes: CardSizes): QuickColumnHolder = QuickColumnHolder(LinearLayout(parent.context), sizes)
    }
}
