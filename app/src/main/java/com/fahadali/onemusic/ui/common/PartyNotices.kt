package com.fahadali.onemusic.ui.common

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.content.Context
import android.widget.Toast
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.party.PartyNotice
import com.fahadali.onemusic.engine.party.PartyProblem
import com.fahadali.onemusic.engine.party.PartySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * What a listener hears in passing about the session they are in: who came and went, that only the host chooses, that a song is only on
 * this phone, that the session is over. As toasts, since any screen may be in front; who came and went only while the app is.
 */
object PartyNotices {

    fun follow(context: Context, party: PartySession, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch(Dispatchers.Main) {
            party.notices.collect { notice ->
                val inPassing = notice is PartyNotice.Joined || notice is PartyNotice.Left
                if (!inPassing || inFront()) Toast.makeText(app, text(app, notice), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun text(context: Context, notice: PartyNotice): String = when (notice) {
        is PartyNotice.Joined -> context.getString(R.string.listen_together_joined, notice.name)
        is PartyNotice.Left -> context.getString(R.string.listen_together_left, notice.name)
        PartyNotice.NowHost -> context.getString(R.string.listen_together_now_host)
        is PartyNotice.OnlyHost -> context.getString(R.string.listen_together_only_host, notice.host)
        PartyNotice.OnlyHere -> context.getString(R.string.listen_together_only_here)
        is PartyNotice.Ended -> context.getString(if (notice.why == PartyProblem.REMOVED) R.string.listen_together_removed else R.string.listen_together_ended)
    }

    private fun inFront(): Boolean =
        RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND
}
