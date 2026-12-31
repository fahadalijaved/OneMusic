package com.fahadali.onemusic.update

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.update.AppUpdate
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.settings.UpdateFragment
import com.fahadali.onemusic.ui.shell.MainActivity
import dev.oneuiproject.oneui.R as OneUiR

/** The app's update in the notification shade: that it is ready to install, unless the app is on screen and says so itself, and that it was installed. */
object UpdateNotification {
    private const val TAG = "OM/Update"
    const val CHANNEL_ID = "app_updates"
    const val ID = 0x0D18

    fun ready(context: Context, update: AppUpdate) {
        if (onScreen()) return
        post(context, build(context, context.getString(R.string.update_note_ready, update.version), context.getString(R.string.update_note_ready_text), page(context)))
    }

    fun updated(context: Context, version: String) =
        post(context, build(context, context.getString(R.string.update_note_done), context.getString(R.string.update_note_done_text, version), main(context)))

    fun clear(context: Context) = NotificationManagerCompat.from(context).cancel(ID)

    internal fun build(context: Context, title: String, text: String, open: Intent): Notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(OneUiR.drawable.ic_oui_audio_filled)
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .build()

    private fun page(context: Context) = SettingsActivity.intent(context, SettingsActivity.Page.UPDATE)
        .putExtra(UpdateFragment.EXTRA_LOOK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun main(context: Context) = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** One of the app's screens is in front; the music playing behind another app does not count. */
    private fun onScreen(): Boolean = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance ==
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    private fun post(context: Context, notification: Notification) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        runCatching { manager.notify(ID, notification) }.onFailure { Log.w(TAG, "could not say the update: ${it::class.simpleName}") }
    }
}
