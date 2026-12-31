package com.fahadali.onemusic.ui.youtube

import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.RadioResult
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.snack
import kotlinx.coroutines.launch

/**
 * Start radio, from any menu: the song's radio replaces what plays next ([com.fahadali.onemusic.engine.playback.RadioFeature]). A song
 * on the phone is matched to its YouTube Music track first. Started: a snackbar over the page ([anchor]); no match, offline or a
 * failure: a toast, and nothing else changed.
 */
object Radio {

    fun start(
        activity: FragmentActivity,
        seed: Song,
        anchor: View? = null,
        radio: suspend (Song) -> RadioResult = { activity.graph.playbackActions.startRadio(it) },
    ) {
        activity.lifecycleScope.launch {
            val result = radio(seed)
            snackParent(activity, anchor).snack(messageOf(result))
        }
    }

    /**
     * Where the snackbar goes once the radio has loaded (seconds later): [anchor] only if it is still on screen. A menu's row or card
     * may have been scrolled away and recycled meanwhile, and a view out of the window has no parent to hold a snackbar.
     */
    fun snackParent(activity: FragmentActivity, anchor: View?): View =
        anchor?.takeIf { it.isAttachedToWindow && it.parent != null } ?: activity.findViewById(android.R.id.content)

    fun messageOf(result: RadioResult): Int = when (result) {
        RadioResult.STARTED -> R.string.radio_started
        RadioResult.NO_MATCH -> R.string.radio_no_match
        RadioResult.OFFLINE -> R.string.radio_offline
        RadioResult.FAILED -> R.string.radio_failed
    }
}
