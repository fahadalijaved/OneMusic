package com.fahadali.onemusic.ui.shelf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.updatePaddingRelative
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors

/**
 * A chart's row: the track row of quick picks with the song's place after its cover, the places in a column of their own whatever their
 * width. Spans the page, its cover where a shelf's first card starts.
 */
class RankHolder(parent: ViewGroup, sizes: CardSizes, private val listener: PageListener, private val rank: TextView = TextView(parent.context)) :
    RecyclerView.ViewHolder(QuickRowView(parent.context, sizes, rank)) {
    private val row = itemView as QuickRowView

    init {
        row.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, sizes.rowHeight)
        // More options takes the finger 12dp around its glyph, which stands where every list's does.
        row.updatePaddingRelative(start = sizes.startInset, end = parent.resources.getDimensionPixelSize(R.dimen.space_m))
        TextViewCompat.setTextAppearance(rank, R.style.TextAppearance_OneMusic_Rank)
        rank.gravity = Gravity.CENTER
        rank.maxLines = 1
        rank.includeFontPadding = false
        rank.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // Tabular figures: "1" and "10" take the same width.
        rank.fontFeatureSettings = "tnum"
        row.listener = listener
    }

    var item: PageItem.Rank? = null
        private set

    fun bind(item: PageItem.Rank, playing: Song?, running: Boolean) {
        this.item = item
        rank.text = item.rank
        row.bind(item.card, state(item, playing, running))
        row.contentDescription = itemView.context.getString(R.string.rank_description, item.rank, item.card.description)
    }

    fun setPlaying(playing: Song?, running: Boolean) {
        val item = item ?: return
        row.bindState(state(item, playing, running))
    }

    private fun state(item: PageItem.Rank, playing: Song?, running: Boolean): CardState {
        val id = item.card.song?.videoId
        return CardState(item.interactive, playing = id != null && id == playing?.videoId, running = running)
    }

    fun recycle() {
        item = null
        row.clear()
    }
}

/** The hairlines between a chart's rows, from where the places stand to as far from the page's end as the covers are from its start. */
class RankLines(context: Context, private val adapter: () -> ShelfPageAdapter) : RecyclerView.ItemDecoration() {
    private val line = Paint().apply { color = context.getColor(R.color.chart_line) }
    private val afterCover = context.resources.getDimensionPixelSize(R.dimen.shelf_song_gap)
    private val over = context.resources.getDimensionPixelSize(R.dimen.chart_over)

    private fun isRank(position: Int): Boolean {
        val a = adapter()
        return position in 0 until a.itemCount && a.getItemViewType(position) == ShelfPageAdapter.TYPE_RANK
    }

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        if (position > 0 && isRank(position) && !isRank(position - 1)) outRect.top = over
    }

    override fun onDrawOver(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val sizes = adapter().sizes
        val start = sizes.startInset + sizes.rowArt + afterCover
        val rtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = if (rtl) sizes.startInset else start
        val right = parent.width - if (rtl) start else sizes.startInset
        for (row in parent.children) {
            val position = parent.getChildAdapterPosition(row)
            if (position == RecyclerView.NO_POSITION || !isRank(position) || !isRank(position + 1)) continue
            val y = row.bottom + row.translationY
            canvas.drawRect(left.toFloat(), y - HAIR_PX, right.toFloat(), y, line)
        }
    }

    private companion object {
        const val HAIR_PX = 1f
    }
}

/**
 * Explore's Charts heading, a shelf's as any other ([ShelfTitleView]; the line opens the Charts page), with the country after the title: a
 * button of its own with its menu.
 */
class ChartsHeaderHolder private constructor(parent: ViewGroup, private val country: TextView, private val listener: PageListener) :
    RecyclerView.ViewHolder(ShelfTitleView(parent.context, beside = country)) {

    constructor(parent: ViewGroup, listener: PageListener) : this(parent, TextView(parent.context), listener)

    init {
        val res = parent.resources
        val pad = res.getDimensionPixelSize(R.dimen.space_m)
        TextViewCompat.setTextAppearance(country, R.style.TextAppearance_OneMusic_ShelfChoice)
        country.maxLines = 1
        country.ellipsize = TextUtils.TruncateAt.END
        country.updatePaddingRelative(start = pad, end = pad)
        country.background = ThemeColors.roundedRipple(parent.context, RADIUS_DP)
        // A small chevron after the name: the button opens a menu.
        val chevron = res.getDimensionPixelSize(R.dimen.chevron_small)
        parent.context.getDrawable(dev.oneuiproject.oneui.R.drawable.ic_oui_keyboard_arrow_down)?.mutate()?.let { arrow ->
            arrow.setBounds(0, 0, chevron, chevron)
            arrow.setTintList(country.textColors)
            country.setCompoundDrawablesRelative(null, null, arrow, null)
        }
        country.compoundDrawablePadding = res.getDimensionPixelSize(R.dimen.space_xs)
        country.gravity = Gravity.CENTER_VERTICAL
        country.maxWidth = res.getDimensionPixelSize(R.dimen.country_max)
        country.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.touch_min))
        Chips.asButton(country)
        country.setOnClickListener { listener.onCountry(it) }
        (itemView as ShelfTitleView).onMore = listener::onCharts
    }

    fun bind(item: PageItem.ChartsHeader) {
        (itemView as ShelfTitleView).bind(item.title, more = true, moreSpoken = item.showAllDescription, first = bindingAdapterPosition == 0)
        country.text = item.country
        country.contentDescription = item.countryDescription
    }

    private companion object {
        const val RADIUS_DP = 20f
    }
}

/**
 * A mood or genre tile: its cover, with a scrim at its foot, or the flat colour it is filed under when it has none, and its
 * name in white over it, start-aligned. One rounded ripple over the whole tile. Its size is fixed when made (the grid's cell, at the
 * tile's proportions).
 */
class TileHolder(parent: ViewGroup, sizes: CardSizes, private val listener: PageListener) :
    RecyclerView.ViewHolder(FrameLayout(parent.context)) {
    private val art = ImageView(parent.context)
    private val title = TextView(parent.context)
    private val scrim = View(parent.context)
    private val artPx = sizes.gridCell
    private var item: PageItem.Tile? = null
    private var bound: String? = null

    init {
        val res = parent.resources
        val tile = itemView as FrameLayout
        val height = (sizes.gridCell * TILE_RATIO).toInt()
        tile.layoutParams = RecyclerView.LayoutParams(sizes.gridCell, height)
        Artwork.styleBox(tile, res.getDimension(R.dimen.tile_radius), 0)
        art.scaleType = ImageView.ScaleType.CENTER_CROP
        art.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        tile.addView(art, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        scrim.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, SCRIM)
        }
        tile.addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.BOTTOM))
        TextViewCompat.setTextAppearance(title, R.style.TextAppearance_OneMusic_MoodTileTitle)
        title.setTextColor(Color.WHITE)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val pad = res.getDimensionPixelSize(R.dimen.space_m)
        tile.addView(title, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(pad, pad, pad, pad)
        })
        tile.foreground = ThemeColors.roundedRipple(parent.context, res.getDimension(R.dimen.tile_radius) / res.displayMetrics.density)
        tile.setOnClickListener { v -> item?.let { listener.onCard(it.card, v) } }
        tile.isFocusable = true
    }

    fun bind(item: PageItem.Tile) {
        this.item = item
        title.text = item.card.title
        itemView.contentDescription = item.card.title
        itemView.background = ColorDrawable(item.stripe ?: ThemeColors.card(itemView.context))
        val url = item.card.art
        // White reads on most of the flat colours as they are, and black on the light ones: only a picture needs the shade under its name.
        val flat = url.isNullOrBlank()
        scrim.visibility = if (flat) View.GONE else View.VISIBLE
        val pale = flat && ColorUtils.calculateLuminance((item.stripe ?: ThemeColors.card(itemView.context)) or OPAQUE) > PALE
        title.setTextColor(if (pale) Color.BLACK else Color.WHITE)
        title.setShadowLayer(0f, 0f, 0f, 0)
        if (url != bound || (url != null && art.drawable == null)) {
            bound = url
            art.setImageDrawable(null)
            Artwork.load(art, url, sizePx = artPx)
        }
    }

    fun recycle() {
        item = null
        bound = null
        art.dispose()
        art.setImageDrawable(null)
    }

    private companion object {
        /** A tile's height to its width. */
        const val TILE_RATIO = 0.56f
        const val OPAQUE = 0xFF000000.toInt()

        /** From the foot up, easing out to nothing, so it has no edge. */
        val SCRIM = intArrayOf(0x99, 0x70, 0x38, 0x10, 0, 0).map { Color.argb(it, 0, 0, 0) }.toIntArray()

        /** A flat colour lighter than this takes a dark name: white on it would stand out less than 3 to 1. */
        const val PALE = 0.3
    }
}
