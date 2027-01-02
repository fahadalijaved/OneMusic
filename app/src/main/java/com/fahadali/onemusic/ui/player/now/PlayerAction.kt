package com.fahadali.onemusic.ui.player.now

import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import dev.oneuiproject.oneui.R as Oui

/** The same action can live in the button row or the overflow menu. */
internal enum class PlayerAction(val key: String, val id: Int, val title: Int, val icon: Int, val fromMenu: Boolean = false) {
    QUEUE("queue", R.id.np_queue, R.string.mini_player_queue, Oui.drawable.ic_oui_list_audio),
    LYRICS("lyrics", R.id.np_lyrics, R.string.now_playing_lyrics, R.drawable.ic_lyrics),
    FAVOURITE("favourite", R.id.np_favourite, R.string.now_playing_favourite, Oui.drawable.ic_oui_heart_outline),
    OUTPUT("output", R.id.np_output, R.string.now_playing_output, Oui.drawable.ic_oui_device_outline),
    ADD("add", R.id.np_add, R.string.menu_add_to_playlist, Oui.drawable.ic_oui_list_add),
    RADIO("radio", R.id.np_menu_radio, R.string.menu_start_radio, R.drawable.ic_radio, true),
    RELATED("related", R.id.np_menu_related, R.string.menu_related, R.drawable.ic_related, true),
    DOWNLOAD("download", R.id.np_menu_download, R.string.download, Oui.drawable.ic_oui_download, true),
    TIMER("timer", R.id.np_menu_sleep_timer, R.string.menu_sleep_timer, Oui.drawable.ic_oui_timer, true),
    SPEED("speed", R.id.np_menu_play_speed, R.string.menu_play_speed, Oui.drawable.ic_oui_speed_player, true),
    TOGETHER("together", R.id.np_menu_together, R.string.listen_together_title, Oui.drawable.ic_oui_group_outline, true),
    SHARE("share", R.id.np_menu_share, R.string.menu_share, Oui.drawable.ic_oui_share_outline, true),
    DETAILS("details", R.id.np_menu_details, R.string.menu_details, Oui.drawable.ic_oui_info_outline, true),
    SETTINGS("settings", R.id.np_menu_settings, R.string.settings_title, Oui.drawable.ic_oui_settings_outline, true);

    val supportsConnect: Boolean
        get() = this != SPEED && this != TIMER && this != TOGETHER && this != RADIO

    companion object {
        const val LIMIT = 6
        val menuActions = entries.filter { it.fromMenu }

        fun buttons(settings: SettingsStore): List<PlayerAction> =
            settings[Keys.PLAYER_SHORTCUTS].mapNotNull { key -> entries.find { it.key == key } }
                .distinct().filterNot { it == FAVOURITE && !settings[Keys.PLAYER_FAVOURITE] }.take(LIMIT)
                .ifEmpty { listOf(QUEUE) }
    }
}
