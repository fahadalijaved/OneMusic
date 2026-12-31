package com.fahadali.onemusic.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The home screen has another wallpaper: the widgets are drawn again, as their words may need to be others on it ([WidgetWallpaper]).
 * One UI tells its own widgets so, also as a foldable turns to its other screen, and its word reaches apps of which nothing runs; other
 * phones don't send it.
 */
class WallpaperReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val app = context.applicationContext
        if (MusicWidgets.ids(app).isEmpty() && PlaylistWidgets.ids(app).isEmpty() && ListeningWidgets.ids(app).isEmpty()) return
        // Null when the broadcast did not come through the system (a test calling this itself).
        val pending: PendingResult? = goAsync()
        // Folded and unfolded quickly, or one wallpaper after the other: drawn once, after the last of them.
        redraw?.cancel()
        redraw = scope.launch {
            try {
                delay(SETTLES_MS)
                withTimeoutOrNull(TIMEOUT_MS) {
                    MusicWidgets.update(app)
                    PlaylistWidgets.update(app)
                    ListeningWidgets.update(app)
                }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        internal const val ACTION = "com.sec.android.intent.action.WALLPAPER_CHANGED"

        /** One UI looks at the new wallpaper only after it has told of it: half a second on a Fold8 Ultra. */
        internal const val SETTLES_MS = 2_500L

        /** With that, inside a broadcast's time. */
        private const val TIMEOUT_MS = 6_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var redraw: Job? = null
    }
}
