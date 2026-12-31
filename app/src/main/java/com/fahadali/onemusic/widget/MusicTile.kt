package com.fahadali.onemusic.widget

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fahadali.onemusic.R
import dev.oneuiproject.oneui.R as OneUiR

/**
 * The Quick Settings button: play or pause from anywhere, with the song's name under it. It shows what the widgets show ([NowPlaying])
 * and does what their play button does, so it works with the app closed as well. Held, it opens the app.
 */
class MusicTile : TileService() {

    override fun onTileAdded() {
        WidgetStore.setTile(this, true)
        now()
    }

    override fun onTileRemoved() = WidgetStore.setTile(this, false)

    override fun onStartListening() = now()

    private fun now() = draw(NowPlaying.read(WidgetStore.prefs(this)))

    override fun onClick() {
        val now = NowPlaying.read(WidgetStore.prefs(this))
        // Shown at once; the service says how it went a moment later, and when it says nothing (it could not play) this looks again.
        draw(now.copy(playing = !now.playing), pressed = true)
        WidgetActionReceiver.pendingIntent(this, WidgetActionReceiver.ACTION_PLAY_PAUSE).send()
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { now() } }, LOOK_AGAIN_MS)
    }

    private fun draw(now: NowPlaying, pressed: Boolean = false) {
        val tile = qsTile ?: return
        val on = now.playing && (pressed || !now.idle)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, if (on) OneUiR.drawable.ic_oui_control_pause else R.drawable.ic_playlist_outline)
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (now.idle) getString(R.string.widget_idle_title) else now.title
        }
        tile.contentDescription = getString(if (on) R.string.mini_player_pause else R.string.mini_player_play)
        tile.updateTile()
    }

    companion object {
        private const val LOOK_AGAIN_MS = 4_000L

        /** What plays has changed: an open Quick Settings panel draws the button again. */
        fun update(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, MusicTile::class.java)) }
        }
    }
}
