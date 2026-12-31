package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.shell.TabHost

/**
 * The YouTube Music tab's and Explore's empty state offline with nothing to show: "You're offline" with Go to Downloads, or
 * "Offline mode is on" ([manual]) with Turn off Offline mode.
 */
object OfflineEmpty {

    fun bind(empty: EmptyStateView, manual: Boolean, host: TabHost?) {
        if (manual) {
            empty.bind(R.string.ytm_offline_mode_title, R.string.ytm_offline_mode_text)
            empty.setAction(R.string.ytm_offline_turn_off, tonal = true) { empty.context.graph.device[DeviceKeys.OFFLINE_MODE] = false }
        } else {
            empty.bind(R.string.ytm_offline_title, R.string.ytm_offline_ready_text)
            empty.setAction(R.string.ytm_offline_action, tonal = true) { host?.openDownloads() }
        }
    }
}
