package com.fahadali.onemusic.ui.sound

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.sound.SoundPreset
import com.fahadali.onemusic.engine.sound.SoundSettings
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.Haptics

/** The Sound page's equalizer: the ready-made curves as chips, over the curve itself ([EqualizerView]). */
class EqualizerPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {

    var onPreset: ((SoundPreset) -> Unit)? = null
    var onBands: ((List<Float>) -> Unit)? = null

    private var sound = SoundSettings()
    private var preset = SoundPreset.FLAT
    private var view: EqualizerView? = null
    private var chips: List<Pair<SoundPreset, TextView>> = emptyList()

    init {
        layoutResource = R.layout.pref_equalizer
        isSelectable = false
        isPersistent = false
    }

    /** Shows [sound] with [preset]'s chip marked. */
    fun show(sound: SoundSettings, preset: SoundPreset) {
        val moved = preset != this.preset
        this.sound = sound
        this.preset = preset
        render(animate = true)
        if (moved) bringForward()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.setDividerAllowedAbove(false)
        holder.setDividerAllowedBelow(false)
        val root = holder.itemView
        if (view !== root.findViewById<EqualizerView>(R.id.equalizer)) {
            view = root.findViewById<EqualizerView>(R.id.equalizer).also { it.onBands = { bands -> onBands?.invoke(bands) } }
            fillChips(root.findViewById(R.id.equalizer_presets))
            bringForward()
        }
        render(animate = false)
    }

    private fun fillChips(row: LinearLayout) {
        row.removeAllViews()
        val res = context.resources
        chips = SoundPreset.entries.mapIndexed { i, preset ->
            val chip = Chips.make(context, context.getString(nameOf(preset))) {
                Haptics.tick(it)
                onPreset?.invoke(preset)
            }
            row.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.touch_min)).apply {
                if (i > 0) marginStart = res.getDimensionPixelSize(R.dimen.online_chip_gap)
            })
            preset to chip
        }
    }

    private fun render(animate: Boolean) {
        // The curve shows what is chosen, dimmed while the equalizer is off.
        view?.show(sound.bands, animate)
        view?.alpha = if (sound.on) 1f else DIMMED
        for ((of, chip) in chips) {
            val chosen = of == preset
            Chips.mark(chip, chosen)
            chip.alpha = if (sound.on || chosen.not()) 1f else CHIP_DIMMED
        }
    }

    /** The marked chip scrolls into view. */
    private fun bringForward() {
        val chip = chips.firstOrNull { it.first == preset }?.second ?: return
        chip.post {
            val scroll = chip.parent?.parent as? HorizontalScrollView ?: return@post
            val to = chip.left - (scroll.width - chip.width) / 2
            if (scroll.isLaidOut && scroll.visibility == View.VISIBLE) scroll.smoothScrollTo(to, 0) else scroll.scrollTo(to, 0)
        }
    }

    companion object {
        private const val DIMMED = 0.45f
        private const val CHIP_DIMMED = 0.6f

        fun nameOf(preset: SoundPreset): Int = when (preset) {
            SoundPreset.FLAT -> R.string.sound_preset_flat
            SoundPreset.BASS -> R.string.sound_preset_bass
            SoundPreset.CLEAR_VOCALS -> R.string.sound_preset_vocals
            SoundPreset.BRIGHT -> R.string.sound_preset_bright
            SoundPreset.POP -> R.string.sound_preset_pop
            SoundPreset.ROCK -> R.string.sound_preset_rock
            SoundPreset.HIP_HOP -> R.string.sound_preset_hiphop
            SoundPreset.ELECTRONIC -> R.string.sound_preset_electronic
            SoundPreset.ACOUSTIC -> R.string.sound_preset_acoustic
            SoundPreset.CLASSICAL -> R.string.sound_preset_classical
            SoundPreset.JAZZ -> R.string.sound_preset_jazz
            SoundPreset.SPOKEN -> R.string.sound_preset_spoken
            SoundPreset.CUSTOM -> R.string.sound_preset_custom
        }
    }
}
