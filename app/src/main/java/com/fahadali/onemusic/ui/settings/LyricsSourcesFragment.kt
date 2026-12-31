package com.fahadali.onemusic.ui.settings

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.lyrics.LyricsSourceSheet
import dev.oneuiproject.oneui.utils.ItemDecorRule
import dev.oneuiproject.oneui.utils.SemItemDecoration

/**
 * Settings > Lyrics > Sources: which lyrics sources are asked, and in what order. A switch per source (on = asked), a handle to drag
 * it up or down; each change is stored at once ([Keys.LYRICS_SOURCES]: the sources on, in the order shown). The rows keep their place
 * while the page is open, so a source turned off stays where it was until the page opens again (then the ones off come last).
 */
class LyricsSourcesFragment : Fragment(R.layout.fragment_lyrics_sources) {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var list: RecyclerView
    private val adapter = Adapter()
    private val order = mutableListOf<LyricsSource>()
    private val on = mutableSetOf<LyricsSource>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val words = settings[Keys.LYRICS_SOURCES]
        order += LyricsSource.ordered(words)
        on += LyricsSource.enabled(words)

        list = view.findViewById(R.id.lyrics_sources_list)
        list.dissolveAtEnds(underBar = false)
        list.layoutManager = LinearLayoutManager(view.context)
        list.adapter = adapter
        list.itemAnimator = DefaultItemAnimator().apply { supportsChangeAnimations = false }
        list.addItemDecoration(
            GroupDividers(
                view.context,
                dividerRule = ItemDecorRule.SELECTED { adapter.isRow(it.bindingAdapterPosition) && adapter.isRow(it.bindingAdapterPosition + 1) },
                subHeaderRule = ItemDecorRule.SELECTED { it is CaptionHolder },
            ),
        )
        reorder.attachToRecyclerView(list)
        val end = resources.getDimensionPixelSize(R.dimen.space_xl)
        ViewCompat.setOnApplyWindowInsetsListener(list) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom + end)
            insets
        }
    }

    /** What is stored: the sources on, in the order shown. */
    private fun store() {
        settings[Keys.LYRICS_SOURCES] = order.filter { it in on }.map { it.word }
    }

    private val reorder = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        private var moved = false

        override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
            if (vh is RowHolder) makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0

        override fun canDropOver(rv: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = target is RowHolder

        override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
            adapter.move(vh.bindingAdapterPosition, target.bindingAdapterPosition).also { if (it) moved = true }

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun isLongPressDragEnabled() = true

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            if (moved) {
                moved = false
                store()
            }
            list.invalidateItemDecorations()
        }
    })

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        init {
            setHasStableIds(true)
        }

        fun isRow(position: Int) = position in order.indices

        fun move(from: Int, to: Int): Boolean {
            if (!isRow(from) || !isRow(to) || from == to) return false
            order.add(to, order.removeAt(from))
            notifyItemMoved(from, to)
            return true
        }

        override fun getItemCount() = order.size + 1
        override fun getItemViewType(position: Int) = if (isRow(position)) 0 else 1
        override fun getItemId(position: Int) = if (isRow(position)) order[position].ordinal.toLong() else -1L

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == 0) RowHolder(inflater.inflate(R.layout.item_lyrics_source_setting, parent, false))
            else CaptionHolder(inflater.inflate(R.layout.item_lyrics_sources_caption, parent, false))
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is RowHolder) holder.bind(order[position])
        }
    }

    private class CaptionHolder(view: View) : RecyclerView.ViewHolder(view)

    @SuppressLint("ClickableViewAccessibility")
    private inner class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val handle: ImageView = view.findViewById(R.id.lyrics_sources_handle)
        private val name: TextView = view.findViewById(R.id.lyrics_sources_name)
        private val caption: TextView = view.findViewById(R.id.lyrics_sources_caption)
        private val switch: SwitchCompat = view.findViewById(R.id.lyrics_sources_switch)
        private var source: LyricsSource? = null
        private var actions = IntArray(0)

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            view.setOnClickListener {
                val s = source ?: return@setOnClickListener
                if (!on.remove(s)) on += s
                switch.isChecked = s in on
                store()
            }
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) reorder.startDrag(this)
                false
            }
            ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = SwitchCompat::class.java.name
                    info.isCheckable = true
                    @Suppress("DEPRECATION")
                    info.isChecked = switch.isChecked
                }
            })
        }

        fun bind(s: LyricsSource) {
            source = s
            val ctx = itemView.context
            name.setText(LyricsSourceSheet.nameOf(s))
            caption.setText(captionOf(s))
            switch.isChecked = s in on
            handle.contentDescription = ctx.getString(R.string.manage_tabs_drag, ctx.getString(LyricsSourceSheet.nameOf(s)))
            actions.forEach { ViewCompat.removeAccessibilityAction(itemView, it) }
            val added = ArrayList<Int>()
            val at = order.indexOf(s)
            if (at > 0) added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.manage_tabs_move_up)) { _, _ -> moveBy(s, -1) }
            if (at in 0 until order.lastIndex) {
                added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.manage_tabs_move_down)) { _, _ -> moveBy(s, 1) }
            }
            actions = added.toIntArray()
        }

        private fun moveBy(s: LyricsSource, by: Int): Boolean {
            val from = order.indexOf(s)
            if (!adapter.move(from, from + by)) return false
            store()
            adapter.notifyItemRangeChanged(0, order.size)
            return true
        }
    }

    private class GroupDividers(ctx: android.content.Context, dividerRule: ItemDecorRule, subHeaderRule: ItemDecorRule) :
        SemItemDecoration(ctx, dividerRule, subHeaderRule) {
        override fun onDraw(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) = Unit
        override fun onDrawOver(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) =
            super.onDraw(canvas, recyclerView, state)
    }

    companion object {
        /** What a source gives, under its name. */
        @StringRes
        fun captionOf(source: LyricsSource): Int = when (source) {
            LyricsSource.YOUTUBE_MUSIC -> R.string.lyrics_source_youtube_music_caption
            LyricsSource.LRCLIB -> R.string.lyrics_source_lrclib_caption
            LyricsSource.LRC_RED -> R.string.lyrics_source_lrc_red_caption
            LyricsSource.KUGOU -> R.string.lyrics_source_kugou_caption
            LyricsSource.EMBEDDED -> R.string.lyrics_source_embedded
        }
    }
}
