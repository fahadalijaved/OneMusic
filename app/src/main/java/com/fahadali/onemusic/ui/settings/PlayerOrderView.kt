package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.now.PlayerRow

/** Keep the order of hidden rows too, so a switch restores its row in place. */
class PlayerOrderView(context: Context, attrs: AttributeSet?) : RecyclerView(context, attrs) {
    init {
        val settings = context.graph.settings
        ReorderSwitches(
            order = PlayerRow.ordered(settings[Keys.PLAYER_ORDER]).toMutableList(),
            enabled = PlayerRow.entries.filterTo(mutableSetOf()) { settings[it.setting] },
            nameOf = { row ->
                when (row) {
                    PlayerRow.TITLE -> R.string.player_title_artist
                    PlayerRow.INFO -> R.string.player_information
                    PlayerRow.ACTIONS -> R.string.player_actions
                    PlayerRow.PROGRESS -> R.string.player_progress
                    PlayerRow.PLAYBACK -> R.string.player_transport
                    PlayerRow.VOLUME -> R.string.player_volume
                }
            },
        ) { rows, enabled ->
            val keys = rows.map { it.key }
            if (settings[Keys.PLAYER_ORDER] != keys) settings[Keys.PLAYER_ORDER] = keys
            for (row in rows) {
                val show = row in enabled
                if (settings[row.setting] != show) settings[row.setting] = show
            }
        }.attach(this)
    }
}
