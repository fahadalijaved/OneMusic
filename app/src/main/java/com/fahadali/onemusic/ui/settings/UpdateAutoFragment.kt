package com.fahadali.onemusic.ui.settings

import android.os.Bundle
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph

/** App update > Automatic updates (res/xml/prefs_update_auto.xml): what the app does about newer versions by itself. */
class UpdateAutoFragment : SettingsPageFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_update_auto)
        val settings = requireContext().graph.settings
        val device = requireContext().graph.device
        switch("update_wifi", settings, Keys.UPDATE_ON_WIFI)
        switch("update_daily", settings, Keys.UPDATE_CHECK)
        // Only for whoever has had an alpha: nobody else is to come across test builds here.
        switch("update_tests", device, DeviceKeys.UPDATE_TESTS).isVisible = device[DeviceKeys.UPDATE_TESTER]
        preferenceScreen.addBottomInset()
    }

    private fun switch(name: String, store: SettingsStore, key: BooleanKey): TwoStatePreference =
        requireNotNull(findPreference<TwoStatePreference>(name)) { "no row $name" }.apply {
            isChecked = store[key]
            setOnPreferenceChangeListener { _, on -> store[key] = on as Boolean; true }
        }
}
