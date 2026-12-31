package com.fahadali.onemusic.ui.common

import android.content.Context
import android.widget.Toast
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.stream.UnplayableNotice
import com.fahadali.onemusic.engine.runtime.RuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Says so when playback passes over a track that cannot be played (a live stream, an age-restricted track while signed out, a
 * takedown): a toast, since it can happen with any screen in front, or none. Playback itself has already moved on.
 */
object UnplayableNotices {

    /** Shows each new notice published to [runtime], for the life of [scope]. */
    fun follow(context: Context, runtime: RuntimeState, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch {
            // A notice already there was shown by whoever saw it first; only new ones from here.
            runtime.flow(PlaybackRuntime.UNPLAYABLE_NOTICE).drop(1).filterNotNull().collect { notice ->
                withContext(Dispatchers.Main) { Toast.makeText(app, text(app, notice), Toast.LENGTH_LONG).show() }
            }
        }
    }

    fun text(context: Context, notice: UnplayableNotice): String {
        val title = notice.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.unplayable_this_song)
        return context.getString(
            when (notice.kind) {
                UnplayableNotice.Kind.LIVE -> R.string.unplayable_live
                UnplayableNotice.Kind.SIGN_IN -> R.string.unplayable_sign_in
                UnplayableNotice.Kind.NO_STREAM -> R.string.unplayable_no_stream
                UnplayableNotice.Kind.NOT_TRUSTED -> R.string.unplayable_not_trusted
                UnplayableNotice.Kind.OTHER -> R.string.unplayable_other
            },
            title,
        )
    }
}
