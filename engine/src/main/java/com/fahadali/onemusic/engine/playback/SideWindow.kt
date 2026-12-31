package com.fahadali.onemusic.engine.playback

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo

/**
 * The app's windows that Recents never shows: a widget's settings, the one that opens a song from another app. Each is a task of its own, and
 * Android tidies it away by itself some seconds after it was left, with the same word to the service as when the app is swiped away.
 */
object SideWindow {
    /** Whether [root], the first screen of a task that was removed, is such a window. */
    fun isOne(context: Context, root: Intent?): Boolean {
        val screen = root?.component ?: return false
        if (root.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0) return true
        val info = runCatching { context.packageManager.getActivityInfo(screen, 0) }.getOrNull() ?: return false
        return info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0
    }
}
