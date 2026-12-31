package com.fahadali.onemusic.ui.downloads

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.DownloadRingDrawable
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.R as OuiR

/**
 * How downloads look where they are not the page's subject: an album's or playlist's Download action and button, and a row's badge.
 * Every call sets what changed on views that already exist; nothing is inflated or measured for a change of progress.
 */
object PageDownloads {

    /** The Download action's name for [state]: Download, "Downloading 4 of 12", Downloaded, "Download 3 more". */
    fun label(context: Context, state: CollectionDownload): String = when (state) {
        CollectionDownload.Off -> context.getString(R.string.download)
        is CollectionDownload.Running -> context.getString(R.string.download_page_running, current(state), state.total)
        CollectionDownload.Done -> context.getString(R.string.download_page_done)
        is CollectionDownload.Partial -> context.getString(R.string.download_page_more, state.more)
    }

    /** The song under way in "Downloading 4 of 12": the first not yet downloaded. */
    fun current(state: CollectionDownload.Running): Int = (state.done + 1).coerceAtMost(state.total).coerceAtLeast(1)

    /**
     * [icon] for [state]: the download glyph ([tintIdle]) to start or finish one, the [ring] while the songs come in, the filled glyph
     * in the accent once all are here.
     */
    fun bindIcon(icon: ImageView, ring: DownloadRingDrawable, state: CollectionDownload, tintIdle: Int) {
        when (state) {
            is CollectionDownload.Running -> {
                ring.set(state.fraction, paused = state.paused, failed = false, waiting = state.waiting)
                if (icon.drawable !== ring) {
                    icon.imageTintList = null
                    icon.setImageDrawable(ring)
                }
            }
            CollectionDownload.Done -> {
                icon.setImageResource(OuiR.drawable.ic_oui_download_circle_filled)
                icon.imageTintList = ColorStateList.valueOf(ThemeColors.attr(icon.context, androidx.appcompat.R.attr.colorPrimary))
            }
            else -> {
                icon.setImageResource(OuiR.drawable.ic_oui_download)
                icon.imageTintList = ColorStateList.valueOf(tintIdle)
            }
        }
    }

    /**
     * A row's 14dp badge for [badge]: the filled download glyph in the accent (downloaded), the ring (running or paused, from [ring]),
     * the clock (waiting), the error glyph in red (failed); gone otherwise.
     */
    fun bindBadge(view: ImageView, badge: RowBadge, ring: () -> DownloadRingDrawable) {
        val ctx = view.context
        when (badge.mark) {
            DownloadMark.NONE -> {
                if (view.visibility != View.GONE) view.visibility = View.GONE
                return
            }
            DownloadMark.DONE -> {
                view.setImageResource(OuiR.drawable.ic_oui_download_circle_filled)
                view.imageTintList = ColorStateList.valueOf(ThemeColors.attr(ctx, androidx.appcompat.R.attr.colorPrimary))
            }
            DownloadMark.RUNNING, DownloadMark.PAUSED -> {
                val drawable = ring()
                drawable.set(badge.fraction, paused = badge.mark == DownloadMark.PAUSED, failed = false)
                if (view.drawable !== drawable) {
                    view.imageTintList = null
                    view.setImageDrawable(drawable)
                }
            }
            DownloadMark.QUEUED -> {
                view.setImageResource(OuiR.drawable.ic_oui_time_outline)
                view.imageTintList = ColorStateList.valueOf(ThemeColors.textSecondary(ctx))
            }
            DownloadMark.FAILED -> {
                view.setImageResource(OuiR.drawable.ic_oui_error)
                view.imageTintList = ColorStateList.valueOf(ctx.getColor(dev.oneuiproject.oneui.design.R.color.oui_des_functional_red_color))
            }
        }
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
    }

    /** [description] with what the badge says, for TalkBack ("Song, Artist, Downloaded"). */
    fun describe(context: Context, description: String, badge: RowBadge): String {
        val word = when (badge.mark) {
            DownloadMark.NONE -> return description
            DownloadMark.DONE -> R.string.download_badge_done
            DownloadMark.RUNNING -> R.string.download_badge_running
            DownloadMark.PAUSED -> R.string.download_badge_paused
            DownloadMark.QUEUED -> R.string.download_badge_waiting
            DownloadMark.FAILED -> R.string.download_badge_failed
        }
        return context.getString(R.string.download_badge_description, description, context.getString(word))
    }
}
