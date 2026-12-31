package com.fahadali.onemusic.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.IntentCompat
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.update.AppUpdate
import com.fahadali.onemusic.graph
import java.io.File

/**
 * Hands the app's new version to Android's own installer, which takes only a file signed with the key of the app that is there. From
 * Android 12 on it need not ask once more after the listener's Install now; where it wants to, its question is shown. The app closes as it
 * is replaced; [UpdatedReceiver] is what the new version hears first.
 */
object UpdateInstall {
    private const val TAG = "OM/Update"

    /** Whether Android lets the app ask for an installation; [allow] is its page for that. */
    fun allowed(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun allow(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))

    /** Reads and writes the whole file: off the main thread. */
    fun start(context: Context, file: File, update: AppUpdate) {
        val installer = context.packageManager.packageInstaller
        // One left from before would keep its copy of the file.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("OneMusic-${update.version}", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Android fills in how it went, so this one must be changeable; it can reach nothing but the receiver below.
            val answer = PendingIntent.getBroadcast(
                context, id, Intent(context, UpdateReceiver::class.java).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
            )
            session.commit(answer.intentSender)
        }
    }

    /** What Android says of the installation it was handed ([start]). */
    internal fun answered(context: Context, intent: Intent) {
        val updates = context.graph.updates
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                runCatching { context.startActivity(requireNotNull(ask).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { updates.installEnded(UpdateCenter.Why.INSTALL) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.installEnded(null)
            else -> {
                Log.w(TAG, "the update was not installed: $status")
                updates.installEnded(if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) UpdateCenter.Why.OTHER_KEY else UpdateCenter.Why.INSTALL)
            }
        }
    }
}

/** Hears from Android's installer about the app's new version ([UpdateInstall]). */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = UpdateInstall.answered(context, intent)
}

/** The app was replaced by another version of itself. If that was its own update, it says so: it closed under the listener's hand. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val device = context.graph.device
        val started = device[DeviceKeys.UPDATE_STARTED]
        if (started.isEmpty()) return
        device[DeviceKeys.UPDATE_STARTED] = ""
        UpdateCenter.folder(context).deleteRecursively()
        UpdateNotification.updated(context, started)
    }
}
