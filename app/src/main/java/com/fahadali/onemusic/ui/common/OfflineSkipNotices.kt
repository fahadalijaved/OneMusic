package com.fahadali.onemusic.ui.common

import android.content.Context
import android.widget.Toast
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.OfflineSkipNotice
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.runtime.RuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Says so when, offline, the player passes over songs that are not on the phone: "Skipped 3 songs that aren't on this phone" as a
 * toast (it can happen with any screen in front, or none). When nothing ahead in the queue is on the phone the player stops, and the
 * main screen (while it is in front: [screen]) offers to play the downloads instead; with no screen, a toast says so.
 */
object OfflineSkipNotices {

    /**
     * The screen that shows "Nothing in this queue is on your phone" with Play downloads, while it is in front; true when it did.
     * Main thread only.
     */
    var screen: ((OfflineSkipNotice) -> Boolean)? = null

    /** Shows each new notice published to [runtime], for the life of [scope]. */
    fun follow(context: Context, runtime: RuntimeState, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch {
            // A notice already there was shown by whoever saw it first; only new ones from here.
            runtime.flow(PlaybackRuntime.OFFLINE_SKIPS).drop(1).filterNotNull().collect { notice ->
                withContext(Dispatchers.Main) {
                    if (notice.nothingReady && screen?.invoke(notice) == true) return@withContext
                    Toast.makeText(app, text(app, notice), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun text(context: Context, notice: OfflineSkipNotice): String =
        if (notice.nothingReady) context.getString(R.string.offline_nothing_ready)
        else context.resources.getQuantityString(R.plurals.offline_skipped, notice.skipped, notice.skipped)
}
