package com.fahadali.onemusic.ui.settings

import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceGroup
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.QueueOnTap
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabSettings
import kotlinx.coroutines.launch

/**
 * Settings > Queue settings (res/xml/prefs_queue.xml): what tapping a song in a list does (radio rows: the whole list from it, that song
 * alone, or into the queue), where a song swiped in the queue goes, whether the queue shows the songs already played, and whether the queue
 * and a playlist may hold a song twice. Each row reads and writes the settings store and follows it.
 */
class QueueSettingsFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var onTap: RadioChoice
    private val switches = ArrayList<Pair<TwoStatePreference, BooleanKey>>()

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_queue)
        onTap = RadioChoice(requireNotNull(findPreference<PreferenceGroup>("on_tap")), QueueOnTap.ALL) { settings[Keys.QUEUE_ON_TAP] = it }
        onTap.say(::onTapLabel)
        bind("swipe_next", Keys.SWIPE_TO_PLAY_NEXT)
        bind("show_history", Keys.SHOW_QUEUE_HISTORY)
        bind("no_duplicates", Keys.NO_DUPLICATES_IN_QUEUE)
        bind("playlist_duplicates", Keys.NO_DUPLICATES_IN_PLAYLIST)
        requireNotNull(findPreference<androidx.preference.Preference>("manage_playlists")).setOnPreferenceClickListener {
            startActivity(MainActivity.managePlaylists(requireContext()))
            true
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    val manage = requireNotNull(findPreference<androidx.preference.Preference>("manage_playlists"))
                    TabSettings(settings).flow.collect { manage.isVisible = MainTab.PLAYLISTS in it.visible }
                }
                launch { settings.flow(Keys.QUEUE_ON_TAP).collect(onTap::mark) }
                for ((row, key) in switches) launch { settings.flow(key).collect { row.isChecked = it } }
            }
        }
    }

    private fun bind(row: String, key: BooleanKey) {
        val pref = requireNotNull(findPreference<TwoStatePreference>(row)) { "no row $row" }
        pref.isChecked = settings[key]
        pref.setOnPreferenceChangeListener { _, v ->
            settings[key] = v as Boolean
            true
        }
        switches += pref to key
    }

    companion object {
        /** What a [QueueOnTap] value is called. */
        @StringRes
        fun onTapLabel(value: String): Int = when (value) {
            QueueOnTap.PLAY_ONE -> R.string.queue_on_tap_play_one
            QueueOnTap.ADD_TO_QUEUE -> R.string.queue_on_tap_add
            else -> R.string.queue_on_tap_play_all
        }
    }
}
