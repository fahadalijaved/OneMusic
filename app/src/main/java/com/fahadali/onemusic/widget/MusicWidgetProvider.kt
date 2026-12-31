package com.fahadali.onemusic.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The music widget's provider: one widget in every size (res/xml/widget_music), its form following the size the launcher gives it
 * ([WidgetForm]); it draws with [MusicWidgets]. Between updates from the playback service they draw the last
 * [NowPlaying] it published, so they show the right song after a restart, a resize or a fold.
 */
abstract class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context, ids)

    /** Resized, or moved to the other screen of a foldable: the forms follow the new sizes. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        redraw(context, intArrayOf(id))

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) WidgetStore.forget(context, id)
    }

    /** Draws [ids] with their covers, loaded off the main thread, within the broadcast's time. */
    private fun redraw(context: Context, ids: IntArray) {
        // Null when the broadcast did not come through the system (a test calling onUpdate itself).
        val pending: PendingResult? = goAsync()
        scope.launch {
            try {
                val app = context.applicationContext
                val drawn = withTimeoutOrNull(REDRAW_TIMEOUT_MS) { MusicWidgets.update(app, ids) }
                // Covers too slow to load: drawn without them for now (the service's next update brings them).
                if (drawn == null) MusicWidgets.updateNow(app, WidgetStore.nowPlaying(app), ids)
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private const val REDRAW_TIMEOUT_MS = 8_000L
    }
}

/**
 * The music widget, placed at 4x2 (One UI's picker offers every size). The class keeps the name of the first widgets' 4x2 provider,
 * so widgets placed from it before stay on the home screen.
 */
class WideMusicWidget : MusicWidgetProvider()
