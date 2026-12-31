package com.fahadali.onemusic.widget

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.view.ViewCompat
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors

/**
 * How solid a widget's card is: a slider with the four stops of [WidgetLook.STOPS], and before it a small picture as see-through as the
 * choice. The number is for TalkBack only.
 */
class OpacityPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {

    var opacity = WidgetLook.DEFAULT_OPACITY
        set(value) {
            field = value
            write()
        }
    var onOpacity: (Int) -> Unit = {}
    private var slider: SeslSeekBar? = null
    private var picture: ImageView? = null

    init {
        layoutResource = R.layout.pref_widget_opacity
        isSelectable = false
        isPersistent = false
        isIconSpaceReserved = false
    }

    private fun write() {
        picture?.imageAlpha = opacity * 255 / 100
        val slider = slider ?: return
        ViewCompat.setStateDescription(slider, context.getString(R.string.widget_settings_opacity_value, opacity))
        val stop = WidgetLook.STOPS.indexOf(opacity)
        if (slider.progress != stop) slider.progress = stop
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        // The library takes a row that can't be tapped for a caption, in the accent colour.
        (holder.findViewById(android.R.id.title) as TextView).setTextColor(ThemeColors.textPrimary(context))
        holder.itemView.alpha = if (isEnabled) 1f else OFF
        picture = holder.findViewById(R.id.opacity_picture) as ImageView
        val bar = holder.findViewById(R.id.opacity_slider) as SeslSeekBar
        bar.setOnSeekBarChangeListener(null)
        bar.max = WidgetLook.STOPS.lastIndex
        bar.contentDescription = title
        slider = bar
        write()
        bar.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                opacity = WidgetLook.STOPS[progress]
                onOpacity(opacity)
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) = Unit
        })
    }

    private companion object {
        /** The row while there is no card. */
        const val OFF = 0.4f
    }
}
