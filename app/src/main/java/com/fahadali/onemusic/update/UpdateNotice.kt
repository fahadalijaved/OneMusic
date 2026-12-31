package com.fahadali.onemusic.update

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.settings.SettingsActivity
import kotlinx.coroutines.launch

/** Says once of each newer version that it is there, when the main screen is opened. After that it is told by Settings and About. One that
 *  is being fetched by itself is told of when its file is there. */
object UpdateNotice {

    fun follow(activity: AppCompatActivity) {
        val graph = activity.graph
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                graph.updates.lookIfDue()
                graph.updates.state.collect { state ->
                    if (state !is UpdateCenter.State.Available && state !is UpdateCenter.State.Ready) return@collect
                    val update = (state as UpdateCenter.State.Newer).update
                    if (graph.device[DeviceKeys.UPDATE_TOLD] == update.version) return@collect
                    graph.device[DeviceKeys.UPDATE_TOLD] = update.version
                    ask(activity, update.version, ready = state is UpdateCenter.State.Ready)
                }
            }
        }
    }

    private fun ask(activity: AppCompatActivity, version: String, ready: Boolean) {
        OneDialog(activity)
            .setTitle(R.string.update_dialog_title)
            .setMessage(activity.getString(if (ready) R.string.update_dialog_ready else R.string.update_dialog_available, version))
            .setNegativeButton(R.string.update_later, null)
            .setPositiveButton(R.string.update_update) { _, _ -> SettingsActivity.open(activity, SettingsActivity.Page.UPDATE) }
            .show()
    }
}
