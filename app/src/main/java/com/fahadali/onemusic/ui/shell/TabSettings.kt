package com.fahadali.onemusic.ui.shell

import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** The main screen's tab arrangement as the settings store keeps it (Manage tabs writes it, the main screen follows it). */
class TabSettings(private val settings: SettingsStore) {

    val current: TabArrangement get() = TabArrangement.resolve(settings[Keys.TAB_ORDER], settings[Keys.HIDDEN_TABS])

    val flow: Flow<TabArrangement> =
        combine(settings.flow(Keys.TAB_ORDER), settings.flow(Keys.HIDDEN_TABS)) { order, hidden -> TabArrangement.resolve(order, hidden) }

    fun save(arrangement: TabArrangement) {
        settings[Keys.TAB_ORDER] = arrangement.storedOrder
        settings[Keys.HIDDEN_TABS] = arrangement.storedHidden
    }
}
