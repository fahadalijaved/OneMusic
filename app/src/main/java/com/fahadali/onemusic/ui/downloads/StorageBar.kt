package com.fahadali.onemusic.ui.downloads

import android.content.res.ColorStateList
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SeslProgressBar
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors

/**
 * The Downloads page's storage card, as One UI's storage cards draw one: a determinate bar of the volume downloads go to (the
 * downloads in the accent, everything else used in grey, free space as the track), the key under it with a dot of each colour ("●
 * Downloads 1.4 GB  ● Other 98 GB  22.3 GB free"), an error row while the phone is too full to download, and the Download settings row.
 * The song cache is part of Other on the bar; the spoken description names it.
 */
object StorageBar {

    /** The bar's scale: per mille, so a few megabytes of downloads on a large phone still show. */
    const val MAX = 1000

    /** What the card shows: bytes of [downloads], of the [songCache], and the volume's [free] and [total]. */
    data class Numbers(val downloads: Long, val songCache: Long, val free: Long, val total: Long) {
        /** The downloads' part of the bar; at least a sliver once there are any. */
        val progress: Int
            get() {
                if (total <= 0 || downloads <= 0) return 0
                return (downloads.toDouble() / total * MAX).toInt().coerceIn(MIN_SLIVER, MAX)
            }

        /** Everything used (downloads, the song cache and every other app), never less than [progress]. */
        val secondary: Int
            get() {
                if (total <= 0) return progress
                return (used.toDouble() / total * MAX).toInt().coerceIn(progress, MAX)
            }

        /** Bytes used on the volume, never less than the downloads and the song cache together. */
        private val used: Long get() = (total - free).coerceAtLeast(downloads + songCache).coerceAtMost(total.coerceAtLeast(0))

        /** Everything used but the downloads (the song cache, other apps, the system): the bar's grey. */
        val other: Long get() = (used - downloads).coerceAtLeast(0)

        /** Whether two cards differ by enough to bind again (a megabyte either way, or the free space shown changed). */
        fun differsFrom(other: Numbers?): Boolean =
            other == null || kotlin.math.abs(downloads - other.downloads) >= MB || kotlin.math.abs(songCache - other.songCache) >= MB ||
                kotlin.math.abs(free - other.free) >= MB || total != other.total
    }

    /** The smallest visible part of the bar for downloads that exist: about 4dp on a phone, so a few songs still show. */
    const val MIN_SLIVER = 12

    /** The key's dot, before each coloured part's name in the line. */
    const val KEY_DOT = '\u25CF'

    private const val MB = 1024L * 1024

    /** The card's row in the list. */
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val accent = ThemeColors.attr(view.context, androidx.appcompat.R.attr.colorPrimary)
        private val grey = ColorUtils.setAlphaComponent(ThemeColors.textPrimary(view.context), OTHER_ALPHA)
        private val bar: SeslProgressBar = view.findViewById(R.id.storage_bar)
        private val line: TextView = view.findViewById(R.id.storage_line)
        private val full: View = view.findViewById(R.id.storage_full)
        private val fullText: TextView = view.findViewById(R.id.storage_full_text)
        private val settings: View = view.findViewById(R.id.storage_settings)
        private val settingsTitle: TextView = view.findViewById(R.id.storage_settings_title)
        private var shown: Numbers? = null

        /** Taps: the error row ([free] true) opens Android's storage page, the settings row the Downloads settings. */
        var onAction: ((free: Boolean) -> Unit)? = null

        init {
            val ctx = view.context
            view.setBackgroundColor(ThemeColors.card(ctx))
            bar.max = MAX
            bar.progressTintList = ColorStateList.valueOf(accent)
            bar.secondaryProgressTintList = ColorStateList.valueOf(grey)
            view.findViewById<ImageView>(R.id.storage_full_icon).imageTintList =
                ColorStateList.valueOf(ctx.getColor(dev.oneuiproject.oneui.design.R.color.oui_des_functional_red_color))
            full.setOnClickListener { onAction?.invoke(true) }
            settings.setOnClickListener { onAction?.invoke(false) }
        }

        fun bind(item: StorageItem) {
            settingsTitle.text = item.settings
            full.isVisible = item.full
            fullText.text = item.fullText
            if (!item.numbers.differsFrom(shown) && line.text == item.line) return
            shown = item.numbers
            bar.progress = item.numbers.progress
            bar.secondaryProgress = item.numbers.secondary
            line.text = keyed(item.line)
            bar.contentDescription = item.description
        }

        /** [line] with its key dots in the bar's colours: the first the downloads' accent, the second the grey of the rest. */
        private fun keyed(line: String): CharSequence {
            val first = line.indexOf(KEY_DOT)
            if (first < 0) return line
            val text = SpannableString(line)
            text.setSpan(ForegroundColorSpan(accent), first, first + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val second = line.indexOf(KEY_DOT, first + 1)
            if (second >= 0) text.setSpan(ForegroundColorSpan(grey), second, second + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return text
        }

        private companion object {
            /** The grey of everything else used: the text colour, lighter, so it reads against the track in both themes. */
            const val OTHER_ALPHA = 0x5C
        }
    }
}

/** The storage card's texts and numbers, written off the main thread. */
data class StorageItem(
    val numbers: StorageBar.Numbers,
    val line: String,
    val description: String,
    val full: Boolean,
    val fullText: String,
    val settings: String,
)
