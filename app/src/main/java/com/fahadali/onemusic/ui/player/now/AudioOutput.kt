package com.fahadali.onemusic.ui.player.now

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings

/**
 * The phone's own panel for where the music plays, the one its media notification opens: OneMusic's sheet ([OutputSheet]) leads to
 * it for what only the phone can reach (TVs and speakers on the network). Before Android 11 there is none, so Bluetooth's settings
 * open instead.
 */
object AudioOutput {

    fun phonePanel(activity: Activity) {
        val shown = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                runCatching { MediaRouter2.getInstance(activity).showSystemOutputSwitcher() }.getOrDefault(false)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> broadcast(activity)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                start(activity, Intent("com.android.settings.panel.action.MEDIA_OUTPUT").putExtra("com.android.settings.panel.extra.PACKAGE_NAME", activity.packageName))
            else -> false
        }
        if (!shown) start(activity, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    /** Android 12 and 13: System UI opens its panel when asked by broadcast. */
    private fun broadcast(activity: Activity): Boolean {
        val ask = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui")
            .putExtra("package_name", activity.packageName)
        @Suppress("DEPRECATION")
        if (activity.packageManager.queryBroadcastReceivers(ask, 0).isEmpty()) return false
        activity.sendBroadcast(ask)
        return true
    }

    private fun start(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
