package com.fahadali.onemusic.engine.playback

import android.app.AlarmManager
import android.app.Service
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.media3.common.Player

/**
 * Paused, [service] stays in the foreground for ten minutes, so that it goes on at once when the listener comes back; after that it is no
 * longer one of the phone's active apps. The player's library counts those minutes too, but its count stands still while the phone sleeps:
 * paused and put away, they lasted for hours. An alarm counts the phone's sleep as well. The notification stays, to play from.
 */
internal class PausedRest(private val service: Service, private val player: () -> Player?) : Player.Listener {
    private val alarms = service.getSystemService(AlarmManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val rest = AlarmManager.OnAlarmListener {
        if (!playing()) ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_DETACH)
    }

    private var waiting = false

    /** Meant to play, here or on a cast device, and with something to play. */
    private fun playing() = player()?.let { it.playWhenReady && it.playbackState != Player.STATE_IDLE && it.playbackState != Player.STATE_ENDED } == true

    /** Playback may have begun or stopped: the ten minutes count from when it stopped, and no longer once it goes on. */
    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) return
        val wait = !playing()
        if (wait == waiting) return
        waiting = wait
        if (wait) alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + AFTER_MS, TAG, rest, handler) else alarms.cancel(rest)
    }

    fun release() = alarms.cancel(rest)

    companion object {
        const val AFTER_MS = 10 * 60_000L
        private const val TAG = "onemusic:paused"
    }
}
