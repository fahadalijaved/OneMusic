package com.fahadali.onemusic.ui.player.lyrics

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsSync
import com.fahadali.onemusic.engine.lyrics.ProviderState
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.oneui95.OneSheet
import com.fahadali.onemusic.ui.oneui95.RadioRow
import kotlinx.coroutines.launch

/**
 * Lyrics source: which source this song's lyrics come from. Automatic (the best the sources have) or one source picked, kept for the
 * song. Each source turned on shows how it fared: Searching, Word by word, Line by line, Text only, Not found; one the search did not
 * reach is asked when picked. Search again forgets this song's lyrics and its pick and asks the sources afresh; the link at the
 * bottom opens Settings > Lyrics.
 */
class LyricsSourceSheet : OneSheet(R.layout.sheet_lyrics_source) {

    private val viewModel: LyricsViewModel by activityViewModels { LyricsViewModel.Factory }

    private lateinit var rows: ViewGroup
    private val shown = mutableListOf<Pair<LyricsSource?, View>>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rows = view.findViewById(R.id.lyrics_source_rows)
        val inflater = LayoutInflater.from(view.context)
        for (source in listOf<LyricsSource?>(null) + viewModel.sourcesShown()) {
            val row = inflater.inflate(R.layout.item_lyrics_source, rows, false)
            row.findViewById<TextView>(R.id.lyrics_source_name).setText(source?.let(::nameOf) ?: R.string.lyrics_source_automatic)
            row.setOnClickListener { pick(source) }
            RadioRow.of(row, row.findViewById(R.id.lyrics_source_check))
            rows.addView(row)
            shown += source to row
        }
        view.findViewById<View>(R.id.lyrics_source_again).setOnClickListener { viewModel.searchAgain() }
        view.findViewById<View>(R.id.lyrics_source_settings).setOnClickListener {
            SettingsActivity.open(requireActivity(), SettingsActivity.Page.LYRICS, SubPages.Place.MIDDLE)
            dismiss()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.ui.collect(::render)
            }
        }
    }

    private fun pick(source: LyricsSource?) {
        val ui = viewModel.ui.value
        if (source != null && ui.states[source].let { it == null || it == ProviderState.NOT_FETCHED }) viewModel.fetchOne(source)
        if (ui.chosen != source) viewModel.choose(source)
    }

    private fun render(ui: LyricsUi) {
        for ((source, row) in shown) {
            row.findViewById<RadioButton>(R.id.lyrics_source_check).isChecked = ui.chosen == source
            val state = row.findViewById<TextView>(R.id.lyrics_source_state)
            state.setText(if (source == null) automaticState(ui) else stateOf(ui, source))
        }
    }

    @StringRes
    private fun automaticState(ui: LyricsUi): Int = when {
        ui.content is LyricsContent.Loading -> R.string.lyrics_source_searching
        ui.chosen == null -> syncOf(ui) ?: R.string.lyrics_source_automatic_summary
        else -> R.string.lyrics_source_automatic_summary
    }

    companion object {
        const val TAG = "lyrics_source"

        /** A source's name as Settings and this sheet show it. */
        @StringRes
        fun nameOf(source: LyricsSource): Int = when (source) {
            LyricsSource.EMBEDDED -> R.string.lyrics_source_embedded
            LyricsSource.YOUTUBE_MUSIC -> R.string.lyrics_source_youtube_music
            LyricsSource.LRCLIB -> R.string.lyrics_source_lrclib
            LyricsSource.LRC_RED -> R.string.lyrics_source_lrc_red
            LyricsSource.KUGOU -> R.string.lyrics_source_kugou
            LyricsSource.NETEASE -> R.string.lyrics_source_netease
        }

        /** How [source] fared for the song: the timing of the lyrics shown when they are its, else whether it has any. */
        @StringRes
        fun stateOf(ui: LyricsUi, source: LyricsSource): Int {
            // The song's own file is always read first: with lyrics from elsewhere, it had none.
            if (source == LyricsSource.EMBEDDED && ui.states[source] == null && ui.content !is LyricsContent.Loading) {
                return if (ui.source == source) syncOf(ui) ?: R.string.lyrics_source_found else R.string.lyrics_source_not_found
            }
            return stateFromRace(ui, source)
        }

        @StringRes
        private fun stateFromRace(ui: LyricsUi, source: LyricsSource): Int = when (ui.states[source]) {
            ProviderState.FETCHING -> R.string.lyrics_source_searching
            ProviderState.FOUND -> (if (ui.source == source) syncOf(ui) else null) ?: R.string.lyrics_source_found
            ProviderState.NOT_FOUND -> R.string.lyrics_source_not_found
            else -> if (ui.content is LyricsContent.Loading) R.string.lyrics_source_searching else R.string.lyrics_source_not_asked
        }

        @StringRes
        private fun syncOf(ui: LyricsUi): Int? = when ((ui.content as? LyricsContent.Lines)?.sync) {
            LyricsSync.WORD -> R.string.lyrics_source_word
            LyricsSync.LINE -> R.string.lyrics_source_line
            LyricsSync.NONE -> R.string.lyrics_source_text
            null -> null
        }
    }
}
