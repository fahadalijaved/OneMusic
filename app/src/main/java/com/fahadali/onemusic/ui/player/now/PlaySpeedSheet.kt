package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SeslSeekBar
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.oneui95.OneSheet
import dev.oneuiproject.oneui.widget.SwitchItemView
import kotlinx.coroutines.launch
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * Play speed: a slider from 0.5x to 2x in steps of 0.05x, heard as it moves (the playback service puts the stored speed on the
 * player), the usual speeds as chips, and Skip silence.
 */
class PlaySpeedSheet : OneSheet(R.layout.sheet_play_speed) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        val settings = ctx.graph.settings
        val actions = ctx.graph.playbackActions
        val value = view.findViewById<TextView>(R.id.speed_value)
        val seek = view.findViewById<SeslSeekBar>(R.id.speed_seek)
        seek.max = MAX_STEP - MIN_STEP
        seek.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) actions.setSpeed(speedOf(progress + MIN_STEP))
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) = Unit
        })
        val row = view.findViewById<LinearLayout>(R.id.speed_chips)
        val gap = resources.getDimensionPixelSize(R.dimen.online_chip_gap)
        val chips = USUAL.mapIndexed { i, speed ->
            val chip = Chips.make(ctx, label(ctx, speed)) {
                Haptics.tick(it)
                actions.setSpeed(speed)
            }
            Chips.share(chip)
            row.addView(chip, LinearLayout.LayoutParams(0, resources.getDimensionPixelSize(R.dimen.touch_min), 1f).apply { if (i > 0) marginStart = gap })
            speed to chip
        }
        val silence = view.findViewById<SwitchItemView>(R.id.speed_skip_silence)
        silence.isChecked = settings[Keys.SKIP_SILENCE]
        // Its switch is a stop of its own for TalkBack, and said only "Off".
        silence.descendants.firstOrNull { it is SwitchCompat }?.contentDescription = silence.title
        silence.onCheckedChangedListener = { _, on -> settings[Keys.SKIP_SILENCE] = on }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.flow(Keys.PLAY_SPEED).collect { speed ->
                    value.text = label(ctx, speed)
                    if (seek.progress != step(speed) - MIN_STEP) seek.progress = step(speed) - MIN_STEP
                    for ((of, chip) in chips) Chips.mark(chip, step(of) == step(speed))
                }
            }
        }
    }

    companion object {
        const val TAG = "play_speed"

        /** The slider's steps: 10 is 0.5x, 40 is 2x. */
        const val MIN_STEP = 10
        const val MAX_STEP = 40
        private const val STEPS_IN_ONE = 20
        private val USUAL = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

        fun step(speed: Float): Int = (speed * STEPS_IN_ONE).roundToInt().coerceIn(MIN_STEP, MAX_STEP)

        fun speedOf(step: Int): Float = step.coerceIn(MIN_STEP, MAX_STEP) / STEPS_IN_ONE.toFloat()

        /** "1.5x", "1.25x", with the phone's decimal mark. */
        fun label(ctx: Context, speed: Float): String {
            val format = NumberFormat.getNumberInstance(ctx.resources.configuration.locales[0]).apply {
                minimumFractionDigits = 1
                maximumFractionDigits = 2
            }
            return ctx.getString(R.string.play_speed_value, format.format(speed))
        }
    }
}
