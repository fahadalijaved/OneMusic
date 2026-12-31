package com.fahadali.onemusic.downloads

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.fahadali.onemusic.graph

/**
 * The Download on Smart downloads' ask ("Evening Drive has 64 new songs"): Smart downloads runs again with that playlist allowed,
 * through the background job (on Wi-Fi; never the foreground service). Not exported: only the app's own notification sends it.
 */
class SmartDownloadsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_COLLECTION) ?: return
        context.getSystemService(NotificationManager::class.java)?.cancel(DownloadNotifications.askId(id))
        context.graph.downloadHost.runSmartNow(approved = id, needsCharging = false)
    }

    companion object {
        const val EXTRA_COLLECTION = "com.fahadali.onemusic.extra.SMART_COLLECTION"
    }
}
