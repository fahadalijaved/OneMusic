package com.fahadali.onemusic.ui.library.list

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import android.view.animation.RotateAnimation
import android.widget.ImageButton
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.DownloadRingDrawable
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.downloads.CollectionDownload
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.PageDownloads
import com.fahadali.onemusic.ui.oneui95.Press
import dev.oneuiproject.oneui.R as OuiR

/**
 * The line over a YouTube Music page's rows, as over every list's: round grey buttons at its end, Play last, Shuffle before it, and before
 * those the page's own (Save, Subscribe, Radio, Download). Their names are spoken. The page's own are made again only when the set of
 * them changes.
 */
class PageActionsHolder(view: View) : RecyclerView.ViewHolder(view) {
    private val main: ImageButton = view.findViewById(R.id.actions_main)
    private val second: ImageButton = view.findViewById(R.id.actions_second)
    private val row: ViewGroup = view.findViewById(R.id.actions_row)
    private var item: LibraryItem.PageActions? = null
    private var shown: List<PageAction>? = null
    private var download: PageAction? = null
    private var downloadButton: ImageButton? = null
    private var downloadState: CollectionDownload? = null
    private val ring = DownloadRingDrawable(view.context, DownloadRingDrawable.SIZE_ACTION_DP)
    private val listener: LibraryListAdapter.Listener? get() = (bindingAdapter as? LibraryListAdapter)?.listener

    init {
        circle(main)
        circle(second)
        main.setOnClickListener { if (!quiet) item?.let { listener?.onPageButton(it.main) } }
        second.setOnClickListener { if (!quiet) item?.second?.let { listener?.onPageButton(it) } }
    }

    /** While songs are selected these stand back: the page's bar at the bottom has what is done with them. */
    private var quiet = false

    fun bindSelecting(on: Boolean) {
        quiet = on
        for (view in listOf(main, second, row)) {
            view.alpha = if (on) QUIET_ALPHA else 1f
            view.importantForAccessibility = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    fun bind(item: LibraryItem.PageActions, marks: DownloadMarks = DownloadMarks.EMPTY) {
        this.item = item
        button(main, item.main, item.playable)
        second.isVisible = item.second != null
        item.second?.let { button(second, it, item.playable) }
        download = item.actions.firstOrNull { it.kind == PageAction.Kind.DOWNLOAD }
        val here = item.actions.filter { it.inPage }
        if (shown == here) {
            bindDownload(marks)
            return
        }
        shown = here
        row.removeAllViews()
        downloadButton = null
        downloadState = null
        val inflater = LayoutInflater.from(itemView.context)
        here.forEach { action ->
            val cell = inflater.inflate(R.layout.item_page_action, row, false) as ImageButton
            circle(cell)
            // The listener gets the action as bound now (Download's songs may have changed since the button was made).
            cell.setOnClickListener {
                if (quiet) return@setOnClickListener
                val now = if (action.kind == PageAction.Kind.DOWNLOAD) download ?: action else action
                listener?.onPageAction(now, it)
            }
            if (action.kind == PageAction.Kind.DOWNLOAD) {
                downloadButton = cell
            } else {
                if (action.busy) turn(cell) else cell.setImageResource(actionIcon(action))
                if (action.on && !action.busy) cell.imageTintList = ColorStateList.valueOf(ThemeColors.attr(itemView.context, androidx.appcompat.R.attr.colorPrimary))
                cell.contentDescription = itemView.context.getString(action.label)
                TooltipCompat.setTooltipText(cell, cell.contentDescription)
            }
            row.addView(cell)
        }
        bindDownload(marks)
    }

    /** A ring that turns until it is done: nobody knows how long that is. */
    private fun turn(cell: ImageButton) {
        cell.setImageDrawable(DownloadRingDrawable(cell.context, DownloadRingDrawable.SIZE_ACTION_DP).apply { set(TURN_ARC, paused = false, failed = false) })
        cell.imageTintList = null
        cell.startAnimation(
            RotateAnimation(0f, 360f, Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f).apply {
                duration = TURN_MS
                repeatCount = Animation.INFINITE
                interpolator = LinearInterpolator()
            },
        )
    }

    private fun button(view: ImageButton, button: PageButton, playable: Boolean) {
        view.setImageResource(
            when (button) {
                PageButton.PLAY -> OuiR.drawable.ic_oui_control_play
                PageButton.SHUFFLE -> OuiR.drawable.ic_oui_shuffle
                PageButton.RADIO -> R.drawable.ic_radio
            },
        )
        view.contentDescription = itemView.context.getString(label(button))
        TooltipCompat.setTooltipText(view, view.contentDescription)
        view.isEnabled = playable || button == PageButton.RADIO
    }

    /** Download as the page's songs stand: the glyph, its ring while they come in, filled once they are all here; TalkBack says which. */
    fun bindDownload(marks: DownloadMarks) {
        val action = download ?: return
        val button = downloadButton ?: return
        val state = DownloadMarks.page(marks, action.collection, action.songs)
        if (state == downloadState) return
        downloadState = state
        PageDownloads.bindIcon(button, ring, state, tintIdle = itemView.context.getColor(R.color.list_text))
        button.contentDescription = PageDownloads.label(itemView.context, state)
    }

    private fun label(button: PageButton) = when (button) {
        PageButton.PLAY -> R.string.page_play
        PageButton.SHUFFLE -> R.string.page_shuffle
        PageButton.RADIO -> R.string.page_play_radio
    }

    private fun actionIcon(action: PageAction) = when (action.kind) {
        PageAction.Kind.SAVE -> if (action.on) OuiR.drawable.ic_oui_heart else OuiR.drawable.ic_oui_heart_outline
        PageAction.Kind.SUBSCRIBE -> if (action.on) OuiR.drawable.ic_oui_notification else OuiR.drawable.ic_oui_notification_outline
        PageAction.Kind.EDIT -> OuiR.drawable.ic_oui_edit_outline
        PageAction.Kind.ADD_TO_PLAYLIST -> OuiR.drawable.ic_oui_list_add
        PageAction.Kind.SHARE -> OuiR.drawable.ic_oui_share_outline
        PageAction.Kind.DOWNLOAD -> OuiR.drawable.ic_oui_download
        PageAction.Kind.RADIO -> R.drawable.ic_radio
    }

    companion object {
        private const val QUIET_ALPHA = 0.4f
        private const val TURN_MS = 1_000L
        private const val TURN_ARC = 0.25f

        /** One UI 9.5's quiet round button over a list's rows: 34dp of grey in the middle of the 48dp that take the finger. */
        fun circle(button: ImageButton) {
            val ctx = button.context
            Press.button(button)
            val inset = ctx.resources.getDimensionPixelSize(R.dimen.library_header_circle_inset)
            fun oval(color: Int) = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            button.background = RippleDrawable(ColorStateList.valueOf(ctx.getColor(R.color.list_button_press)), oval(ctx.getColor(R.color.list_circle)), oval(Color.BLACK)).apply {
                for (layer in 0 until numberOfLayers) setLayerInset(layer, inset, inset, inset, inset)
            }
            button.imageTintList = ColorStateList.valueOf(ctx.getColor(R.color.list_text))
        }
    }
}
