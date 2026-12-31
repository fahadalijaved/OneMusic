package com.fahadali.onemusic.ui.library

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.util.AttributeSet
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.library.list.PageArt
import com.fahadali.onemusic.ui.library.list.PageInfo
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.R as OuiR

/**
 * An opened page's header (layout view_detail_header), as One UI 9.5 has it: the picture, a fixed part of the page's width
 * ([R.dimen.page_art_part]), and under it, as wide as the picture and no wider, the name, the artist and a small grey line.
 *
 * It is as high as it needs ([heightFor]: the bar is made to fit it). Sideways it has a column of its own beside the list ([inColumn]):
 * the name is one line there, everything stands in the middle, and the picture gives way where the column is too low for it.
 *
 * A YouTube Music page's ([online]) has the streaming pages' type: a heavier name in one line over the page's width, the lines closer
 * together, an arrow after the artist.
 *
 * [onSubtitle]: the artist was tapped.
 */
class DetailHeaderView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    var onSubtitle: (() -> Unit)? = null

    /** What stands on the empty cover of a page without a picture. */
    @DrawableRes
    var coverGlyph: Int = R.drawable.ic_album_outline

    /** Beside the list, in a column of its own. Set before the page is shown. */
    var inColumn = false
        set(value) {
            field = value
            gravity = if (value) Gravity.CENTER else Gravity.CENTER_HORIZONTAL
            title.maxLines = if (value || online) 1 else 2
        }

    /** A YouTube Music page's header. Set before the page is shown. */
    var online = false
        set(value) {
            field = value
            TextViewCompat.setTextAppearance(title, if (value) R.style.TextAppearance_OneMusic_OnlinePageTitle else R.style.TextAppearance_OneMusic_PageTitle)
            TextViewCompat.setTextAppearance(subtitle, if (value) R.style.TextAppearance_OneMusic_OnlinePageArtist else R.style.TextAppearance_OneMusic_PageArtist)
            TextViewCompat.setTextAppearance(line, if (value) R.style.TextAppearance_OneMusic_OnlinePageLine else R.style.TextAppearance_OneMusic_PageLine)
            subtitle.updateLayoutParams<MarginLayoutParams> { topMargin = size(if (value) R.dimen.online_page_artist_gap else R.dimen.page_artist_gap) }
            line.updateLayoutParams<MarginLayoutParams> { topMargin = size(if (value) R.dimen.online_page_line_gap else R.dimen.page_line_gap) }
            updatePadding(top = if (value) size(R.dimen.online_page_top) else 0, bottom = size(if (value) R.dimen.online_page_bottom else R.dimen.page_header_bottom))
            title.maxLines = if (value || inColumn) 1 else 2
        }

    private val box: View by lazy { findViewById(R.id.page_art_box) }
    private val glyph: ImageView by lazy { findViewById(R.id.page_glyph) }
    private val art: ImageView by lazy { findViewById(R.id.page_art) }
    private val title: TextView by lazy { findViewById(R.id.page_title) }
    private val subtitle: TextView by lazy { findViewById(R.id.page_subtitle) }
    private val line: TextView by lazy { findViewById(R.id.page_line) }
    private val part = ResourcesCompat.getFloat(resources, R.dimen.page_art_part)
    private var shown: PageInfo? = null
    private var styled: PageArt? = null

    private fun size(id: Int) = resources.getDimensionPixelSize(id)

    override fun onFinishInflate() {
        super.onFinishInflate()
        subtitle.setOnClickListener { onSubtitle?.invoke() }
    }

    /** Shows [page]. */
    fun bind(page: PageInfo) {
        if (page == shown) return
        val before = shown
        shown = page
        title.text = page.title
        val artist = page.subtitle?.takeIf { it.isNotBlank() }
        subtitle.isVisible = artist != null
        subtitle.text = artist
        link(artist?.takeIf { page.subtitleKey != null })
        line.isVisible = !page.line.isNullOrBlank()
        line.text = page.line
        line.contentDescription = page.lineSpoken
        if (styled != page.art) {
            styled = page.art
            val edge = size(R.dimen.art_outline)
            if (page.art == PageArt.CIRCLE) Artwork.styleCircle(box, edge) else Artwork.styleBox(box, resources.getDimension(R.dimen.tile_radius), edge)
            glyph.setImageResource(if (page.art == PageArt.CIRCLE) OuiR.drawable.ic_oui_contact_outline else coverGlyph)
        }
        if (before?.arts != page.arts) Artwork.load(art, page.arts.firstOrNull(), sizePx = artGuess())
    }

    /** The artist's line opens [artist]'s page (null: it is words only). */
    private fun link(artist: String?) {
        val on = artist != null
        subtitle.isClickable = on
        subtitle.isFocusable = on
        subtitle.background = if (on) ThemeColors.roundedRipple(context, LINK_RADIUS_DP) else null
        subtitle.contentDescription = artist?.let { context.getString(R.string.page_open_artist, it) }
        if (on) Chips.asButton(subtitle)
        val arrow = if (on && online) {
            val rtl = resources.configuration.layoutDirection == LAYOUT_DIRECTION_RTL
            ContextCompat.getDrawable(context, if (rtl) OuiR.drawable.ic_oui_keyboard_arrow_left else OuiR.drawable.ic_oui_keyboard_arrow_right)?.mutate()?.apply {
                setTintList(ColorStateList.valueOf(subtitle.currentTextColor))
                setBounds(0, 0, size(R.dimen.online_page_arrow), size(R.dimen.online_page_arrow))
            }
        } else {
            null
        }
        subtitle.compoundDrawablePadding = size(R.dimen.online_page_arrow_gap)
        subtitle.setCompoundDrawablesRelative(null, null, arrow, null)
        if (!on) touchDelegate = null
    }

    /** The picture's size before the page is laid out: what its cover is asked for at. */
    private fun artGuess(): Int {
        val page = resources.configuration.screenWidthDp * resources.displayMetrics.density
        return (page * (if (inColumn) COLUMN_PART else 1f) * part).roundToInt()
    }

    /** How high it is on a page [width] pixels wide. */
    fun heightFor(width: Int): Int {
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return measuredHeight
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val whole = (width * part).roundToInt()
        fit(width, whole)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            val over = measuredHeight - MeasureSpec.getSize(heightMeasureSpec)
            if (over > 0) fit(width, (whole - over).coerceAtLeast(0))
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** The picture [cover] pixels wide and the words with it. (On the layout params directly: this pass uses them, no new one is asked for.) */
    private fun fit(width: Int, cover: Int) {
        box.layoutParams.width = cover
        box.layoutParams.height = cover
        val words = if (online) width - 2 * size(if (shown?.art == PageArt.CIRCLE) R.dimen.online_artist_side else R.dimen.online_page_side)
        else (width * part).roundToInt()
        for (view in listOf(title, subtitle, line)) if (view.maxWidth != words) view.maxWidth = words
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!subtitle.isClickable || !subtitle.isVisible) return
        // The artist's line is lower than a finger wants.
        val reach = ((size(R.dimen.touch_min) - subtitle.height) / 2).coerceAtLeast(0)
        touchDelegate = TouchDelegate(Rect(subtitle.left, subtitle.top - reach, subtitle.right, subtitle.bottom + reach), subtitle)
    }

    companion object {
        /** The part of a page's width its header has beside the list, sideways (activity_detail's column). */
        const val COLUMN_PART = 0.45f
        private const val LINK_RADIUS_DP = 6f
    }
}
