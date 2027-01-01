package com.fahadali.onemusic.ui.player.lyrics

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.isSectionHeader
import com.fahadali.onemusic.ui.common.OneUiFont
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The lyrics list's rows: one per line (a [LyricLineView], or a [GapDotsView] for an instrumental break), plus for plain text a caption
 * on top, section names as small pills and blank lines as small gaps. Stable ids (the line's index), so a rebind keeps each row's
 * view; rows are only shown once their layouts are built, and binding them never measures lyric text.
 */
class LyricsAdapter(
    private val frame: LyricsFrame,
    private val layouts: LyricsLayouts,
    private val gutterPx: Int,
    private val rows: RowListener,
) : RecyclerView.Adapter<LyricsAdapter.Holder>() {

    /** Taps and long presses on lines. */
    interface RowListener {
        fun onLineTap(index: Int)
        fun onLineLongPress(index: Int): Boolean
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view)

    /** Plain text gets a caption saying the lines are not timed. */
    private val captioned: Boolean get() = !frame.synced

    private val header: Int get() = if (captioned) 1 else 0

    init {
        setHasStableIds(true)
    }

    /** The line at adapter [position], -1 for the caption. */
    fun lineOf(position: Int): Int = position - header

    /** The adapter position of line [index]. */
    fun positionOf(index: Int): Int = index + header

    override fun getItemCount(): Int = if (layouts.ready) layouts.size + header else 0

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getItemViewType(position: Int): Int {
        val index = lineOf(position)
        if (index < 0) return CAPTION
        val line = layouts.lineAt(index)
        return when {
            line.isGap -> if (frame.synced) GAP else SPACER
            !frame.synced && isSectionHeader(line.text) -> PILL
            else -> LINE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val view: View = when (viewType) {
            LINE -> LyricLineView(context, frame)
            GAP -> GapDotsView(context, frame, gutterPx)
            PILL -> pill(parent)
            SPACER -> View(context)
            else -> caption(parent)
        }
        val height = if (viewType == SPACER) dp(parent, LyricsMotion.UNSYNCED_SPACER_DP) else ViewGroup.LayoutParams.WRAP_CONTENT
        view.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        val holder = Holder(view)
        if (view is LyricRowView) {
            view.setOnClickListener {
                val index = lineOf(holder.bindingAdapterPosition)
                if (index >= 0) rows.onLineTap(index)
            }
        }
        if (view is LyricLineView) {
            view.setOnLongClickListener {
                val index = lineOf(holder.bindingAdapterPosition)
                index >= 0 && rows.onLineLongPress(index)
            }
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val index = lineOf(position)
        when (val view = holder.itemView) {
            is LyricLineView -> view.bind(index, layouts.at(index), nextStart(index))
            is GapDotsView -> view.bind(index, layouts.lineAt(index).timeMs, nextStart(index))
            is FrameLayout -> bindPill(view, index)
            is TextView -> {
                view.setTextColor(ColorUtils.setAlphaComponent(frame.color, CAPTION_ALPHA))
            }
        }
    }

    /** The page's colour moved (every frame of a crossfade): what is drawn takes it, nothing is bound again. */
    fun repaint(list: RecyclerView) {
        for (i in 0 until list.childCount) repaint(list.getChildAt(i))
    }

    private fun repaint(row: View) {
        when (row) {
            is LyricRowView -> row.invalidate()
            is FrameLayout -> paintPill(row.getChildAt(0) as TextView)
            is TextView -> row.setTextColor(ColorUtils.setAlphaComponent(frame.color, CAPTION_ALPHA))
        }
    }

    /** A row kept aside while the colour moved comes back in the colour now. */
    override fun onViewAttachedToWindow(holder: Holder) = repaint(holder.itemView)

    private fun paintPill(text: TextView) {
        text.setTextColor(ColorUtils.setAlphaComponent(frame.color, PILL_TEXT_ALPHA))
        (text.background as GradientDrawable).setColor(ColorUtils.setAlphaComponent(frame.color, PILL_FILL_ALPHA))
    }

    private fun nextStart(index: Int): Long = if (index + 1 < layouts.size) layouts.lineAt(index + 1).timeMs else Long.MAX_VALUE

    private fun bindPill(view: FrameLayout, index: Int) {
        val text = view.getChildAt(0) as TextView
        val name = layouts.lineAt(index).text.trim().removePrefix("[").removeSuffix("]").trim()
        text.text = name.uppercase(Locale.getDefault())
        paintPill(text)
        val top = dp(view, if (index == 0) PILL_FIRST_TOP_DP else PILL_TOP_DP)
        view.setPadding(gutterPx, top, gutterPx, dp(view, PILL_BOTTOM_DP))
    }

    private fun pill(parent: ViewGroup): FrameLayout {
        val context = parent.context
        val text = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, PILL_TEXT_SP)
            letterSpacing = PILL_TRACKING_EM
            typeface = OneUiFont.of(OneUiFont.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(parent, 11f), dp(parent, 4f), dp(parent, 11f), dp(parent, 4f))
            background = GradientDrawable().apply { cornerRadius = dp(parent, 6f).toFloat() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        return FrameLayout(context).apply {
            addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START))
        }
    }

    private fun caption(parent: ViewGroup) = TextView(parent.context).apply {
        setText(R.string.lyrics_not_synced)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CAPTION_SP)
        setPadding(gutterPx, dp(parent, 4f), gutterPx, dp(parent, 16f))
    }

    private fun dp(view: View, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, view.resources.displayMetrics).roundToInt()

    companion object {
        const val LINE = 0
        const val GAP = 1
        const val PILL = 2
        const val SPACER = 3
        const val CAPTION = 4

        private const val PILL_TEXT_SP = 11.5f
        private const val PILL_TRACKING_EM = 1.3f / 11.5f
        private const val PILL_TEXT_ALPHA = 0xE6
        private const val PILL_FILL_ALPHA = 0x24
        private const val PILL_FIRST_TOP_DP = 6f
        private const val PILL_TOP_DP = 24f
        private const val PILL_BOTTOM_DP = 8f
        private const val CAPTION_SP = 14f
        private const val CAPTION_ALPHA = 0xB3
    }
}
