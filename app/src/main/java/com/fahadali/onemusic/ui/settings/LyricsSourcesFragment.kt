package com.fahadali.onemusic.ui.settings

import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.common.leaveBottomRoom
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.lyrics.LyricsSourceSheet

/**
 * Settings > Lyrics > Sources: which lyrics sources are asked, and in what order. A switch per source (on = asked), a handle to drag
 * it up or down; each change is stored at once ([Keys.LYRICS_SOURCES]: the sources on, in the order shown). The rows keep their place
 * while the page is open, so a source turned off stays where it was until the page opens again (then the ones off come last).
 */
class LyricsSourcesFragment : Fragment(R.layout.fragment_lyrics_sources) {

    private val settings: SettingsStore get() = requireContext().graph.settings

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val words = settings[Keys.LYRICS_SOURCES]
        val list = view.findViewById<RecyclerView>(R.id.lyrics_sources_list)
        list.dissolveAtEnds(underBar = false)
        ReorderSwitches(
            order = LyricsSource.ordered(words).toMutableList(),
            enabled = LyricsSource.enabled(words).toMutableSet(),
            nameOf = LyricsSourceSheet::nameOf,
            captionOf = ::captionOf,
            footer = R.layout.item_lyrics_sources_caption,
        ) { order, enabled ->
            settings[Keys.LYRICS_SOURCES] = order.filter { it in enabled }.map { it.word }
        }.attach(list)
        val end = resources.getDimensionPixelSize(R.dimen.space_xl)
        list.leaveBottomRoom(end)
    }

    companion object {
        /** What a source gives, under its name. */
        @StringRes
        fun captionOf(source: LyricsSource): Int = when (source) {
            LyricsSource.YOUTUBE_MUSIC -> R.string.lyrics_source_youtube_music_caption
            LyricsSource.LRCLIB -> R.string.lyrics_source_lrclib_caption
            LyricsSource.LRC_RED -> R.string.lyrics_source_lrc_red_caption
            LyricsSource.KUGOU -> R.string.lyrics_source_kugou_caption
            LyricsSource.NETEASE -> R.string.lyrics_source_netease_caption
            LyricsSource.EMBEDDED -> R.string.lyrics_source_embedded
        }
    }
}
