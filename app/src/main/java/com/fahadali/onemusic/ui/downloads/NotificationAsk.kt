package com.fahadali.onemusic.ui.downloads

import android.Manifest
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.google.android.material.snackbar.Snackbar

/**
 * The one time a download asks for notifications (Android 13 and later): on the first Download tap in the app's life, when they are
 * neither allowed nor refused for good, Android's prompt opens. The download never waits for it: it has started already. A refusal
 * gets one snackbar ("Downloads continue without a progress notification") and is never asked about again by a download; the
 * Downloads page then shows a quiet row while something runs.
 *
 * [ask] opens Android's prompt and hands the answer to its callback; [refused] says so. Kept apart from Android so its rule is tested
 * on its own ([NotificationAskTest]).
 */
class NotificationAsk(
    private val device: SettingsStore,
    private val permissionNeeded: Boolean,
    private val access: () -> Access,
    private val ask: (onAnswer: (granted: Boolean) -> Unit) -> Unit,
    private val refused: () -> Unit,
) {

    /** A Download was tapped. Returns whether Android's prompt was opened. Never blocks, never decides whether the download runs. */
    fun onDownloadTapped(): Boolean {
        if (device[DeviceKeys.DOWNLOAD_NOTIF_ASKED]) return false
        // Asked or not, never again: a first tap with notifications already on needs no later prompt either.
        device[DeviceKeys.DOWNLOAD_NOTIF_ASKED] = true
        if (!shouldAsk(permissionNeeded, access())) return false
        ask { granted -> if (!granted) refused() }
        return true
    }

    companion object {
        /** Whether the prompt opens: only where notifications are a permission, and only while Android would show its prompt. */
        fun shouldAsk(permissionNeeded: Boolean, access: Access): Boolean = permissionNeeded && access == Access.ASK

        /**
         * The ask for [activity]: Android's prompt through a launcher registered for this one answer (a menu or a page action has no
         * launcher of its own), with the answer kept as the onboarding page keeps it; a refusal says so in a snackbar at [anchor].
         */
        fun of(activity: ComponentActivity, device: SettingsStore, anchor: () -> View?): NotificationAsk = NotificationAsk(
            device = device,
            permissionNeeded = Permissions.notificationsAreAPermission,
            access = { Permissions.notifications(activity, device) },
            ask = { onAnswer ->
                val permission = Manifest.permission.POST_NOTIFICATIONS
                Permissions.beforeAsking(activity, device, permission, DeviceKeys.NOTIFICATIONS)
                var launcher: ActivityResultLauncher<String>? = null
                launcher = activity.activityResultRegistry.register(REGISTRY_KEY, ActivityResultContracts.RequestPermission()) { granted ->
                    Permissions.afterAnswer(activity, device, permission, DeviceKeys.NOTIFICATIONS, granted)
                    launcher?.unregister()
                    onAnswer(granted)
                }
                launcher.launch(permission)
            },
            refused = {
                val view = anchor() ?: activity.findViewById<View>(android.R.id.content)
                view.snack(R.string.downloads_notifications_refused, Snackbar.LENGTH_LONG)
            },
        )

        private const val REGISTRY_KEY = "onemusic.downloads.notifications"
    }
}
