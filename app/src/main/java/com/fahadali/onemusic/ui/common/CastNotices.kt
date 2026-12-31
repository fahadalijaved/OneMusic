package com.fahadali.onemusic.ui.common

import android.content.Context
import android.widget.Toast
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastNotice
import com.fahadali.onemusic.engine.cast.CastSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What the listener hears in passing about the TV or speaker the music plays on. As toasts, since any screen may be in front. */
object CastNotices {

    fun follow(context: Context, cast: CastSession, scope: CoroutineScope) {
        val app = context.applicationContext
        var last: Toast? = null
        scope.launch(Dispatchers.Main) {
            cast.notices.collect {
                // Several songs passed over at once: the newest word is the one that counts.
                last?.cancel()
                last = Toast.makeText(app, text(app, it), Toast.LENGTH_LONG).also(Toast::show)
            }
        }
    }

    fun text(context: Context, notice: CastNotice): String = when (notice) {
        is CastNotice.NotReached -> context.getString(R.string.cast_not_reached, notice.device.name)
        is CastNotice.Lost -> context.getString(R.string.cast_lost, notice.device.name)
        is CastNotice.Taken -> context.getString(R.string.cast_taken, notice.device.name)
        is CastNotice.PlaysNone -> context.getString(R.string.cast_plays_none, notice.device.name)
        is CastNotice.CannotPlay -> context.getString(R.string.cast_cannot_play, notice.device.name, notice.title)
    }
}
