package com.fahadali.onemusic.ui.player.lyrics

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SeslSeekBar
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsChoices
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.oneui95.OneSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Lyrics timing: moves the lyrics earlier or later, for this song or for every song.
 *
 * The line being sung with the timing applied shows on top, so the listener hears and sees the change together. −0.1 s and +0.1 s
 * step (with One UI's tick), the slider runs from −5 s to +5 s in tenths. This song keeps its own timing ([LyricsChoices], on top of
 * every song's), All songs sets Settings > Lyrics > Default timing. Reset puts the shown one back to 0.
 */
class LyricsOffsetSheet : OneSheet(R.layout.sheet_lyrics_offset) {

    private val viewModel: LyricsViewModel by activityViewModels { LyricsViewModel.Factory }

    private lateinit var line: TextView
    private lateinit var value: TextView
    private lateinit var seek: SeslSeekBar
    private var allSongs = false
    private var markScope: () -> Unit = {}
    private var lines: List<LyricLine> = emptyList()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        line = view.findViewById(R.id.lyrics_offset_line)
        value = view.findViewById(R.id.lyrics_offset_value)
        seek = view.findViewById(R.id.lyrics_offset_seek)
        allSongs = savedInstanceState?.getBoolean(KEY_ALL) ?: false

        val scope = view.findViewById<LinearLayout>(R.id.lyrics_offset_scope)
        val chips = listOf(false to R.string.lyrics_timing_this_song, true to R.string.lyrics_timing_all_songs).map { (all, label) ->
            val chip = Chips.make(view.context, getString(label)) {
                Haptics.tick(it)
                allSongs = all
                markScope()
                showValue()
            }
            Chips.share(chip)
            scope.addView(chip, LinearLayout.LayoutParams(0, resources.getDimensionPixelSize(R.dimen.touch_min), 1f).apply {
                if (all) marginStart = resources.getDimensionPixelSize(R.dimen.online_chip_gap)
            })
            all to chip
        }
        markScope = { for ((all, chip) in chips) Chips.mark(chip, all == allSongs) }
        markScope()

        seek.max = 2 * STEPS
        seek.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) set((progress - STEPS) * STEP_MS)
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) = Unit
        })
        view.findViewById<View>(R.id.lyrics_offset_minus).setOnClickListener {
            Haptics.tick(it)
            set(shown() - STEP_MS)
        }
        view.findViewById<View>(R.id.lyrics_offset_plus).setOnClickListener {
            Haptics.tick(it)
            set(shown() + STEP_MS)
        }
        view.findViewById<View>(R.id.lyrics_offset_reset).setOnClickListener { set(0) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.ui.collect { ui ->
                        lines = (ui.content as? LyricsContent.Lines)?.lines.orEmpty()
                        showValue()
                        showLine()
                    }
                }
                // The line under way, a few times a second while the sheet shows (never per frame).
                launch {
                    while (true) {
                        showLine()
                        delay(LINE_TICK_MS)
                    }
                }
            }
        }
    }

    /** The timing the sheet shows now: this song's own, or every song's. */
    private fun shown(): Int {
        val ui = viewModel.ui.value
        return if (allSongs) ui.globalOffsetMs else ui.songOffsetMs ?: 0
    }

    private fun set(ms: Int) {
        val clamped = ((ms.toFloat() / STEP_MS).roundToInt() * STEP_MS).coerceIn(-LyricsChoices.MAX_OFFSET_MS, LyricsChoices.MAX_OFFSET_MS)
        if (allSongs) viewModel.setGlobalOffset(clamped) else viewModel.setSongOffset(clamped.takeIf { it != 0 })
        showValue()
        showLine()
    }

    private fun showValue() {
        if (!::value.isInitialized) return
        val ms = shown()
        value.text = format(requireContext(), ms)
        seek.progress = ms / STEP_MS + STEPS
    }

    private fun showLine() {
        if (!::line.isInitialized) return
        val reading = requireContext().graph.playbackClient.position.value
        val at = adjustedLyricsPosition(reading.positionAt(SystemClock.elapsedRealtime()), viewModel.ui.value.offsetMs)
        val text = lineAt(lines, at)
        line.text = text ?: getString(R.string.lyrics_timing_no_line)
        line.alpha = if (text == null) NO_LINE_ALPHA else 1f
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ALL, allSongs)
    }

    companion object {
        const val TAG = "lyrics_timing"
        private const val KEY_ALL = "lyrics_timing:all"
        const val STEP_MS = 100
        private const val STEPS = LyricsChoices.MAX_OFFSET_MS / STEP_MS
        private const val LINE_TICK_MS = 100L
        private const val NO_LINE_ALPHA = 0.6f

        /** A timing as the sheet and Settings show it: "+0.3 s", "−1.2 s", "0.0 s". */
        fun format(context: android.content.Context, ms: Int): String =
            context.getString(R.string.lyrics_timing_value, ms / 1000f).replace('-', '−').let { if (ms == 0) it.removePrefix("+") else it }

        /** The words of the line sung at [atMs] (lyrics time), or null before the first or in a break. */
        fun lineAt(lines: List<LyricLine>, atMs: Long): String? {
            var found: LyricLine? = null
            for (l in lines) {
                if (l.timeMs > atMs) break
                found = l
            }
            return found?.text?.takeIf { it.isNotBlank() }
        }
    }
}
