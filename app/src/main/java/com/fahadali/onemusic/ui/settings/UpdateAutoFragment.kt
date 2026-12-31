package com.fahadali.onemusic.ui.settings

import android.os.Bundle
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph

/** App update > Auto download (res/xml/prefs_update_auto.xml): what the app does about newer versions by itself. */
class UpdateAutoFragment : SettingsPageFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_update_auto)
        val settings = requireContext().graph.settings
        for ((name, key) in listOf("update_wifi" to Keys.UPDATE_ON_WIFI, "update_daily" to Keys.UPDATE_CHECK)) {
            requireNotNull(findPreference<TwoStatePreference>(name)) { "no row $name" }.apply {
                isChecked = settings[key]
                setOnPreferenceChangeListener { _, on -> settings[key] = on as Boolean; true }
            }
        }
        preferenceScreen.addBottomInset()
    }
}
