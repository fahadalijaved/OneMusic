package com.fahadali.onemusic.ui.player.now

import android.app.Activity
import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.settings.SettingsActivity

/**
 * Opens the sleep timer ([com.fahadali.onemusic.ui.settings.SleepTimerFragment], a settings page) from wherever it is asked for: with the
 * activity at hand, or through a fragment manager, for which this stands in as a fragment for a moment.
 */
class SleepTimerSheet : Fragment() {

    fun show(manager: FragmentManager, tag: String?) {
        if (manager.isStateSaved) return
        manager.beginTransaction().add(this, tag).commit()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) show(requireActivity())
        parentFragmentManager.beginTransaction().remove(this).commitAllowingStateLoss()
    }

    companion object {
        const val TAG = "sleep_timer"

        fun show(activity: Activity) = SettingsActivity.open(activity, SettingsActivity.Page.SLEEP_TIMER, SubPages.Place.MIDDLE)
    }
}
