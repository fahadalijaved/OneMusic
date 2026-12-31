package com.fahadali.onemusic.ui.permissions

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.PermissionRefusals
import com.fahadali.onemusic.engine.settings.SettingsStore

/** Where a permission stands, and so what its button does. */
enum class Access {
    /** Granted: nothing to ask. */
    ALLOWED,

    /** Android's prompt can be shown. */
    ASK,

    /** Android will not show its prompt again (refused for good, or switched off in Android): only its settings page can change it. */
    OPEN_SETTINGS,
}

/**
 * The two permissions OneMusic asks for. The phone's music ([musicPermission]) is the one the local library needs; notifications are
 * optional (download progress; playback controls do not need them) and asked only when the user taps their Allow button.
 *
 * Neither is ever asked without the user's own tap: Continue on the first-run permissions page, a page's Allow button, a row's Allow.
 */
object Permissions {

    /** Access to the phone's music: Android 13 split it out as "Music and audio"; before that it was the whole shared storage. */
    val musicPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    /** The name Android's permission page gives [musicPermission]. */
    @get:StringRes
    val musicPermissionName: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) R.string.permission_music
        else R.string.permission_music_legacy

    /** Notifications are a permission to ask for from Android 13; before that they are on unless switched off in Android. */
    val notificationsAreAPermission: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * The rule for a runtime permission. Not granted: Android shows its prompt unless the permission was refused for good
     * ([refusedForGood], worked out by [afterAnswer]); while Android says a reason should be given, it always still shows it.
     */
    fun decide(granted: Boolean, refusedForGood: Boolean, showRationale: Boolean): Access = when {
        granted -> Access.ALLOWED
        showRationale || !refusedForGood -> Access.ASK
        else -> Access.OPEN_SETTINGS
    }

    /** The stored state after a refusal: Android's prompt will still show, or it was refused for good. */
    data class Refusal(val quietRefusals: Int, val refusedForGood: Boolean)

    /**
     * Works out from Android's answer whether its prompt will show again. A refusal after which Android asks for a reason to be shown
     * leaves the prompt available. A second refusal (Android asked for a reason before the prompt opened, and no longer does) is for
     * good. A refusal with no reason asked before or after is "quiet": a first-time prompt dismissed with Back or a tap outside it
     * (Android 11 and later; the prompt still shows next time), or a refusal Android made without showing a prompt at all. One quiet
     * refusal keeps the prompt; [PermissionRefusals.MAX_QUIET] in a row count as for good, so the button never stays dead.
     */
    fun afterRefusal(askedWithReason: Boolean, reasonNow: Boolean, quietBefore: Int): Refusal = when {
        reasonNow -> Refusal(0, refusedForGood = false)
        askedWithReason -> Refusal(0, refusedForGood = true)
        else -> (quietBefore + 1).coerceAtMost(PermissionRefusals.MAX_QUIET).let { Refusal(it, it >= PermissionRefusals.MAX_QUIET) }
    }

    fun hasMusic(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, musicPermission) == PackageManager.PERMISSION_GRANTED

    fun music(activity: Activity, device: SettingsStore): Access = decide(
        granted = hasMusic(activity),
        refusedForGood = device[DeviceKeys.MUSIC_ACCESS.refusedForGood],
        showRationale = ActivityCompat.shouldShowRequestPermissionRationale(activity, musicPermission),
    )

    fun notifications(activity: Activity, device: SettingsStore): Access {
        val enabled = NotificationManagerCompat.from(activity).areNotificationsEnabled()
        if (!notificationsAreAPermission) return if (enabled) Access.ALLOWED else Access.OPEN_SETTINGS
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val granted = ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED
        // Granted, but every OneMusic notification switched off in Android: only Android's page turns them on again.
        if (granted) return if (enabled) Access.ALLOWED else Access.OPEN_SETTINGS
        return decide(false, device[DeviceKeys.NOTIFICATIONS.refusedForGood], ActivityCompat.shouldShowRequestPermissionRationale(activity, permission))
    }

    /** Call right before Android's prompt for [permission] opens: remembers whether Android asked for a reason then. */
    fun beforeAsking(activity: Activity, device: SettingsStore, permission: String, state: PermissionRefusals) {
        device[state.askedWithReason] = ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }

    /** Call with Android's answer to the prompt opened after [beforeAsking]: stores whether the prompt can still show. */
    fun afterAnswer(activity: Activity, device: SettingsStore, permission: String, state: PermissionRefusals, granted: Boolean) {
        val refusal = if (granted) Refusal(0, refusedForGood = false)
        else afterRefusal(
            askedWithReason = device[state.askedWithReason],
            reasonNow = ActivityCompat.shouldShowRequestPermissionRationale(activity, permission),
            quietBefore = device[state.quietRefusals],
        )
        device[state.quietRefusals] = refusal.quietRefusals
        device[state.refusedForGood] = refusal.refusedForGood
    }

    /** OneMusic's page in Android's settings (App info), where its permissions are. */
    fun openAppSettings(ctx: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
        start(ctx, intent)
    }

    /** OneMusic's notification page in Android's settings; App info when a phone has no such page. */
    fun openNotificationSettings(ctx: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        if (!start(ctx, intent)) openAppSettings(ctx)
    }

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        if (ctx !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
