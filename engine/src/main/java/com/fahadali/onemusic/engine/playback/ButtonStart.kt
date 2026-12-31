package com.fahadali.onemusic.engine.playback

import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.fahadali.onemusic.engine.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A headset's or car's button that starts [service] starts it in the foreground, and Android ends the app when no notification follows
 * within ten seconds. The player's own comes with the music; a press that brings none (nothing is there to play, or a car's is passed
 * over, see [BluetoothStart]) would end the app. So [WAIT_MS] after such a start, with the player silent, one is shown and taken away.
 */
internal class ButtonStart(
    private val service: Service,
    private val scope: CoroutineScope,
    private val channelId: String,
    private val icon: Int,
    private val playing: () -> Boolean,
) {
    private var owed = false

    fun onButton() {
        owed = true
        scope.launch {
            delay(WAIT_MS)
            settle()
        }
    }

    /** Keeps what a button's start promised, if the player has not. Before the service stops too: Android asks for it then as well. */
    fun settle() {
        if (!owed) return
        owed = false
        if (inForeground()) return
        NotificationManagerCompat.from(service).createNotificationChannel(
            NotificationChannelCompat.Builder(channelId, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(service.getString(R.string.playback_channel_name)).build(),
        )
        val notification = NotificationCompat.Builder(service, channelId)
            .setSmallIcon(icon)
            .setContentTitle(service.getString(R.string.playback_channel_name))
            .setSilent(true)
            // Android holds such a one back for a moment, so it is gone before it is seen.
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        try {
            ServiceCompat.startForeground(service, NOTIFICATION_ID, notification, type)
        } catch (_: IllegalStateException) {
            // The player's own came and went in the meantime: nothing is owed, and from the background nothing more is allowed.
            return
        }
        ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun inForeground(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) service.foregroundServiceType != 0 else playing()

    companion object {
        const val WAIT_MS = 5_000L

        /** Apart from the player's own (1001), which may stand there paused. */
        private const val NOTIFICATION_ID = 1002
    }
}
