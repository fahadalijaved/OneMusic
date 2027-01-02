package com.fahadali.onemusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The playlist widget's provider (res/xml/widget_playlists); it draws with [PlaylistWidgets], and the app draws it again as playlists change. */
class PlaylistWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        redraw(context, ids)
        PlaylistWidgets.follow(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context, intArrayOf(id))

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { WidgetStore.forget(context, it) }

    private fun redraw(context: Context, ids: IntArray) {
        // Null when the broadcast did not come through the system (a test calling onUpdate itself).
        val pending: PendingResult? = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MS) { PlaylistWidgets.update(context, ids) }
            } finally {
                pending?.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        const val TIMEOUT_MS = 8_000L
    }
}

/**
 * A tile was tapped: it plays from its first song, or shuffled if its widget is set so, with no screen opening, and its ring turns until it does. Or "More": the next page of lists.
 * Reached only through the app's own PendingIntents.
 */
class PlaylistPlayReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action == ACTION_PAGE) return turn(app, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))
        val key = intent.data?.schemeSpecificPart?.takeIf { intent.action == ACTION || intent.action == ACTION_SHUFFLED } ?: return
        val title = intent.getStringExtra(TITLE).orEmpty()
        val online = intent.getBooleanExtra(ONLINE, false)
        val shuffle = intent.action == ACTION_SHUFFLED
        // Kept open while the songs are found and the service starts: a widget's tap may only start music as long as this runs.
        val pending: PendingResult? = goAsync()
        // The last tap counts: the one before it stops looking for its songs.
        tapped?.cancel()
        tapped = app.graph.appScope.launch(Dispatchers.Main) {
            try {
                // Beside it, never before it: the music does not wait for a picture.
                app.graph.appScope.launch { PlaylistWidgets.setStarting(app, key) }
                val playing = withTimeoutOrNull(TIMEOUT_MS) { app.graph.musicRequests.play(key, title, online, shuffle) } == true
                if (playing) delay(SETTLE_MS) else Toast.makeText(app, app.getString(R.string.playlists_widget_failed, title), Toast.LENGTH_SHORT).show()
            } finally {
                app.graph.appScope.launch { PlaylistWidgets.startingOver(app, key) }
                pending?.finish()
            }
        }
    }

    private fun turn(app: Context, id: Int) {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        WidgetStore.nextPage(app, id)
        val pending: PendingResult? = goAsync()
        app.graph.appScope.launch(Dispatchers.Main) {
            try {
                withTimeoutOrNull(TIMEOUT_MS) { PlaylistWidgets.update(app, intArrayOf(id)) }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private var tapped: Job? = null

        private const val ACTION_PAGE = "com.fahadali.onemusic.widget.action.NEXT_LISTS"
        private const val ACTION = "com.fahadali.onemusic.widget.action.PLAY_LIST"
        private const val ACTION_SHUFFLED = "com.fahadali.onemusic.widget.action.SHUFFLE_LIST"
        private const val TITLE = "title"
        private const val ONLINE = "online"

        /** Well inside a broadcast's time. */
        private const val TIMEOUT_MS = 7_000L

        /** The service is still finding the stream before it goes to the foreground and keeps itself up. */
        private const val SETTLE_MS = 1_500L

        /** The next page of lists on the widget [id]. */
        fun nextPage(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
            context, id,
            Intent(context, PlaylistPlayReceiver::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND).setAction(ACTION_PAGE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** The key is the intent's address, so that every tile has one of its own; [shuffle] is another action, for two widgets with the same list. */
        fun pendingIntent(context: Context, tile: PlaylistTile, shuffle: Boolean = false): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, PlaylistPlayReceiver::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND).setAction(if (shuffle) ACTION_SHUFFLED else ACTION).setData(Uri.fromParts("onemusic-list", tile.key, null))
                .putExtra(TITLE, tile.title).putExtra(ONLINE, tile.online),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
