package com.fahadali.onemusic.sleep

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.SleepTimer
import com.fahadali.onemusic.graph
import dev.oneuiproject.oneui.R as OneUiR
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The sleep timer counting down outside the app, with more time and "Turn off" at hand: a notification that is under way ("promoted"), which
 * Android 16 and later show as a chip in the status bar and One UI in its Now Bar too. The system draws the running time itself. Only for a
 * stop at a time: songs and the queue have none to count.
 */
class SleepTimerNotification(private val context: Context, private val timer: SleepTimer, private val open: () -> PendingIntent) : ServiceFeature {

    private val manager = NotificationManagerCompat.from(context)
    private var job: Job? = null

    override fun onAttach(host: ServiceHost) {
        job = host.scope.launch { timer.deadline.collect { deadline -> if (deadline == null) manager.cancel(ID) else show(deadline) } }
    }

    override fun onDetach() {
        job?.cancel()
        job = null
        manager.cancel(ID)
    }

    private fun show(deadline: Long) {
        if (!manager.areNotificationsEnabled()) return
        channel()
        try {
            manager.notify(ID, build(context, System.currentTimeMillis() + deadline - SystemClock.elapsedRealtime(), open()))
        } catch (e: SecurityException) {
            Log.w(TAG, "not allowed: ${e::class.simpleName}")
        }
    }

    /** Of ordinary importance but without a sound: One UI leaves quieter ones out of the lock screen for people who hide those there. */
    private fun channel() {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        if (system.getNotificationChannel(CHANNEL) != null) return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.settings_sleep_timer), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.sleep_timer_channel_about)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    companion object {
        private const val TAG = "SleepTimer"
        const val CHANNEL = "sleep_timer"
        const val ID = 4_717

        /** [at]: when the music stops, on the wall clock. */
        internal fun build(context: Context, at: Long, open: PendingIntent): Notification {
            val left = (at - System.currentTimeMillis()).coerceAtLeast(0L)
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(OneUiR.drawable.ic_oui_timer)
                .setContentTitle(context.getString(R.string.settings_sleep_timer))
                .setContentText(context.getString(R.string.sleep_timer_running))
                .setWhen(at)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                // Playback that dies takes the timer with it, but not the notification: that ends by itself.
                .setTimeoutAfter(left + AFTER_MS)
                .addAction(action(context, SleepTimerReceiver.MORE, context.getString(R.string.sleep_timer_extend_label, SleepTimer.EXTEND_MINUTES)))
                .addAction(action(context, SleepTimerReceiver.OFF, context.getString(R.string.sleep_timer_turn_off)))
                .setContentIntent(open)
                .setOngoing(true)
                .setRequestPromotedOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        }

        private fun action(context: Context, name: String, label: String): NotificationCompat.Action {
            val intent = Intent(context, SleepTimerReceiver::class.java).setAction(name)
            val tap = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Action.Builder(0, label, tap).build()
        }

        private const val AFTER_MS = 5_000L
    }
}

/** The buttons of [SleepTimerNotification] (the app's own notification only). */
class SleepTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val timer = context.graph.sleepTimer
        when (intent.action) {
            MORE -> timer.extend(SleepTimer.EXTEND_MINUTES)
            OFF -> timer.cancel()
        }
    }

    companion object {
        const val MORE = "com.fahadali.onemusic.sleep.MORE"
        const val OFF = "com.fahadali.onemusic.sleep.OFF"
    }
}
