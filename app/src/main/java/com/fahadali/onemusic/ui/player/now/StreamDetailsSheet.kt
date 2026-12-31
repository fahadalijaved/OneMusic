package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.status.StreamHistory
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.Unfolding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.fahadali.onemusic.ui.oneui95.OneSheet
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Stream details, from Now Playing's status line: how the song's audio is doing, live. A big status ("In song cache", "Streaming")
 * with a short line under it; the figures that apply as tiles (speed while bytes move, audio loaded ahead, bitrate, size); the
 * download speed over the last minute, only while bytes move or moved for this song; then the technical details that are known and
 * apply, in one rounded group ([StreamDetailsContent] decides what shows). Nothing on it is a button, so nothing has a pressed look.
 *
 * It is live and keeps still: what it shows of a song stays in its place ([SteadyDetails]), and what does come or go unfolds, so that the
 * sheet's top never hops.
 *
 * The sheet is One UI's ([OneSheet]). Its accent is the cover's colour made readable on it: the tiles' tint and the graph.
 *
 * A downward drag closes it whenever its content is at the top: the library's sheet springs back open after a drag that began on
 * scrolling content, which made closing it a struggle; here it closes as a drag on the sheet itself does.
 */
class StreamDetailsSheet : OneSheet(R.layout.sheet_stream_details) {

    private lateinit var text: StreamStatusText
    private var blank = ""
    private lateinit var hero: TextView
    private lateinit var subline: TextView
    private lateinit var graphCard: View
    private lateinit var graph: StreamGraphView
    private lateinit var rowsCard: LinearLayout
    /** Three tile places in the first row, two in the second: up to three figures sit in one row, four in two rows of two. */
    private val firstRow = ArrayList<Tile>(3)
    private val secondRow = ArrayList<Tile>(2)
    private lateinit var tilesBox: View
    private lateinit var secondRowView: View
    private val rows = LinkedHashMap<Int, Row>()
    private var history: StreamHistory? = null
    private lateinit var steady: SteadyDetails
    private val steadySpeed = SteadySpeed()
    private var shown = StreamStatus.NONE
    private val speedOver = Runnable { render(shown) }
    private val unfolding = Unfolding()

    private class Tile(val view: View, val value: TextView, val label: TextView)
    private class Row(val view: View, val value: TextView)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        // The library forces the sheet open again when a drag that began on the content ends, whatever its length: so it never
        // closed on a downward swipe over its content. Without that, the sheet's own rule decides (closed once dragged down).
        (dialog as? BottomSheetDialog)?.behavior?.forceExpandOnNestedScrollStop(false)
        return dialog
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        text = StreamStatusText(ctx)
        blank = ctx.getString(R.string.stream_details_blank)
        steady = SteadyDetails(ctx)
        hero = view.findViewById(R.id.stream_hero)
        subline = view.findViewById(R.id.stream_subline)
        graphCard = view.findViewById(R.id.stream_graph_card)
        graph = view.findViewById(R.id.stream_graph)
        rowsCard = view.findViewById(R.id.stream_rows)

        val sheet = view.context
        val surface = ThemeColors.card(sheet) or OPAQUE
        val light = ArtworkTint.luminance(surface) > 0.5
        val primary = ThemeColors.textPrimary(sheet) or OPAQUE
        val seed = arguments?.getInt(ARG_ACCENT, 0) ?: 0
        val accent = if (seed == 0) primary else ArtworkTint.readable(ArtworkTint.tone(seed, if (light) 0.42f else 0.7f), surface, ArtworkTint.TEXT_CONTRAST)
        val density = resources.displayMetrics.density

        val card = ColorUtils.setAlphaComponent(primary, if (light) CARD_ALPHA_LIGHT else CARD_ALPHA_DARK)
        val cardRadius = resources.getDimension(R.dimen.stream_card_radius)
        graphCard.background = rounded(card, cardRadius)
        rowsCard.background = rounded(card, cardRadius)
        val rule = ColorUtils.setAlphaComponent(primary, RULE_ALPHA)
        graph.setColors(accent, rule, ColorUtils.compositeColors(card, surface))
        val hairline = GradientDrawable().apply {
            setColor(rule)
            setSize(0, (density * HAIRLINE_DP).toInt().coerceAtLeast(1))
        }
        val inset = resources.getDimensionPixelSize(R.dimen.space_l)
        rowsCard.dividerDrawable = InsetDrawable(hairline, inset, 0, inset, 0)
        rowsCard.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE

        val tileFill = ColorUtils.setAlphaComponent(accent, if (light) TILE_ALPHA_LIGHT else TILE_ALPHA_DARK)
        tilesBox = view.findViewById(R.id.stream_tiles)
        secondRowView = view.findViewById(R.id.stream_tiles_second)
        makeTiles(view.findViewById(R.id.stream_tiles_first), 3, tileFill, firstRow)
        makeTiles(secondRowView as LinearLayout, 2, tileFill, secondRow)
        for (id in StreamDetailsContent.ROWS) rows[id] = makeRow(id)

        val client = ctx.graph.playbackClient
        history = client.streamHistory
        graph.history = client.streamHistory
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(client.streamStatus, client.snapshot) { status, snapshot ->
                    val current = snapshot.current
                    // The queue was cleared under it: there is nothing to say any more.
                    if (snapshot.connected && current == null) return@combine null
                    // A status about another song (or none yet) shows nothing rather than the wrong song's figures.
                    status.takeIf { current != null && it.mediaId == current.videoId } ?: StreamStatus.NONE
                }.collect { status -> if (status == null) dismissAllowingStateLoss() else render(status) }
            }
        }
    }

    override fun onDestroyView() {
        rowsCard.removeCallbacks(speedOver)
        super.onDestroyView()
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    /** The tiles, made once: a large figure (its unit smaller) over its name, on a tint of the cover's colour. */
    private fun makeTiles(parent: LinearLayout, count: Int, fill: Int, into: MutableList<Tile>) {
        val ctx = parent.context
        val gap = resources.getDimensionPixelSize(R.dimen.stream_tile_gap)
        val pad = resources.getDimensionPixelSize(R.dimen.space_m)
        val radius = resources.getDimension(R.dimen.stream_tile_radius)
        repeat(count) { i ->
            val tile = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                background = rounded(fill, radius)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            val value = TextView(ctx).apply {
                TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_StreamTileValue)
                maxLines = 1
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, TILE_MIN_SP, TILE_MAX_SP, 1, TypedValue.COMPLEX_UNIT_SP)
            }
            val label = TextView(ctx).apply {
                TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_StreamTileLabel)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            tile.addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (TILE_VALUE_DP * resources.displayMetrics.density).toInt()))
            tile.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            parent.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = gap
            })
            into += Tile(tile, value, label)
        }
    }

    /** A detail: its name at the start, its value at the end. No background: it is not a button. */
    private fun makeRow(label: Int): Row {
        val ctx = rowsCard.context
        val h = resources.getDimensionPixelSize(R.dimen.space_l)
        val v = resources.getDimensionPixelSize(R.dimen.space_m)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(h, v, h, v)
            visibility = View.GONE
        }
        val name = TextView(ctx).apply {
            TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_StreamRowLabel)
            setText(label)
        }
        val value = TextView(ctx).apply {
            TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_StreamRowValue)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_END
        }
        row.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(value, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = h })
        rowsCard.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return Row(row, value)
    }

    private fun render(st: StreamStatus) {
        shown = st
        // Through a short rest it is the speed; after that it is the last one.
        val now = SystemClock.elapsedRealtime()
        val said = steadySpeed.of(st, now)
        rowsCard.removeCallbacks(speedOver)
        if (!st.transferring) steadySpeed.leftMs(now).let { if (it > 0) rowsCard.postDelayed(speedOver, it) }
        val content = steady.of(said, StreamDetailsContent.of(rowsCard.context, text, said))
        // From the first time on that it has been drawn.
        unfolding.moves = rowsCard.isLaidOut
        say(content)

        val split = if (content.tiles.size > firstRow.size) 2 else content.tiles.size
        // A row on its way out goes with what it had.
        if (content.tiles.isNotEmpty()) fill(firstRow, content.tiles.take(split))
        if (content.tiles.size > split) fill(secondRow, content.tiles.drop(split))
        show(secondRowView, content.tiles.size > split)
        show(tilesBox, content.tiles.isNotEmpty())

        show(graphCard, content.graph)
        if (content.graph) graph.refresh()

        val details = content.rows.associateBy { it.key }
        // While the stream is looked for this is a time; found, it says how that went, in two lines on a phone: they are there from the start.
        if (st.phase.loading && resources.configuration.screenWidthDp < NARROW_DP) rows[R.string.stream_details_finding]?.value?.minLines = 2
        for ((id, row) in rows) {
            val item = details[id]
            // A detail that took two lines keeps them, whatever it says next.
            if (row.view.isVisible) row.value.minLines = maxOf(row.value.minLines, row.value.lineCount)
            if (item != null) setText(row.value, item.value)
            show(row.view, item != null)
        }
        show(rowsCard, details.isNotEmpty())
    }

    private fun fill(places: List<Tile>, items: List<StreamDetailsContent.Item>) {
        for ((i, tile) in places.withIndex()) {
            val item = items.getOrNull(i)
            tile.view.isVisible = item != null
            if (item == null) continue
            if (tile.value.tag != item.value) {
                tile.value.tag = item.value
                tile.value.text = figure(item.value)
            }
            setText(tile.label, item.label)
            tile.view.contentDescription = if (item.value == blank) item.label else "${item.label}, ${item.value}"
        }
    }

    /** The status and its line: another status takes the last one's place in a short fade, a figure in the same one changes as it is. */
    private fun say(content: StreamDetailsContent) {
        val other = said?.hero != content.hero
        said = content
        if (!other || !unfolding.moves || !ValueAnimator.areAnimatorsEnabled()) {
            if (!fading) put()
            return
        }
        if (fading) return
        fading = true
        for (words in listOf(hero, subline)) {
            words.animate().alpha(0f).setDuration(WORDS_MS).withEndAction {
                if (words === hero) {
                    fading = false
                    put()
                }
                words.animate().alpha(1f).setDuration(WORDS_MS).withEndAction(null).start()
            }.start()
        }
    }

    private var said: StreamDetailsContent? = null
    private var fading = false

    private fun put() {
        val content = said ?: return
        setText(hero, content.hero)
        // Its line is there with nothing in it too.
        setText(subline, content.subline)
    }

    private fun show(view: View, shown: Boolean) = unfolding.show(view, shown)

    private fun setText(view: TextView, value: String?) {
        if (view.text?.toString() != (value ?: "")) view.text = value
    }

    companion object {
        const val TAG = "stream_details"
        private const val ARG_ACCENT = "accent"
        private const val OPAQUE = 0xFF000000.toInt()
        private const val TILE_VALUE_DP = 30
        private const val TILE_MIN_SP = 13
        private const val TILE_MAX_SP = 22
        private const val TILE_ALPHA_LIGHT = 0x1F
        private const val TILE_ALPHA_DARK = 0x38
        private const val CARD_ALPHA_LIGHT = 0x0A
        private const val CARD_ALPHA_DARK = 0x14
        private const val RULE_ALPHA = 0x1F
        private const val HAIRLINE_DP = 0.75f
        private const val WORDS_MS = 125L
        private const val NARROW_DP = 400

        /** [value] with its figure large and the words around it ("MB/s", "about", "kbps") smaller. */
        fun figure(value: String): CharSequence {
            val match = Regex("[0-9][0-9.,]*").find(value) ?: return value
            val out = SpannableString(value)
            if (match.range.first > 0) out.setSpan(RelativeSizeSpan(UNIT_SCALE), 0, match.range.first, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (match.range.last < value.length - 1) out.setSpan(RelativeSizeSpan(UNIT_SCALE), match.range.last + 1, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return out
        }

        private const val UNIT_SCALE = 0.6f

        /** Opens the sheet; [accent] is the cover's colour (0: none). */
        fun show(fm: FragmentManager, accent: Int) {
            if (fm.findFragmentByTag(TAG) != null) return
            StreamDetailsSheet().apply { arguments = bundleOf(ARG_ACCENT to accent) }.show(fm, TAG)
        }
    }
}
