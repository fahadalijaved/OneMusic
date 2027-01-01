package com.fahadali.onemusic.engine.playback

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.media3.common.Player

/** The session wrapper when present, because it routes pause to whatever is playing (the local player now, a speaker later). */
internal fun sleepPauseTarget(sessionPlayer: Player?, localPlayer: Player?): Player? = sessionPlayer ?: localPlayer

/** A valid index even when the player is empty. */
internal fun safeCurrentIndex(current: Int, count: Int): Int =
    if (count <= 0) 0 else current.coerceIn(0, count - 1)

/** System and companion controllers that legitimately drive the media session. */
private val TRUSTED_CONTROLLER_PACKAGES = setOf(
    "android",
    "com.android.systemui",
    "com.android.bluetooth",
    "com.google.android.gms",
    "com.google.android.googlequicksearchbox",
    "com.google.android.projection.gearhead",
    "com.google.android.wearable.app",
)

/**
 * Whether the listener let [packageName] read the phone's notifications. Android hands such an app every player's controls (an island
 * over the camera, a watch's companion), and Media3 would trust it too, but looks the app up first, and since Android 11 one app does
 * not see most others: it takes them for missing and refuses them.
 */
fun readsNotifications(context: Context, packageName: String): Boolean =
    runCatching {
        // Read each time (NotificationManagerCompat keeps the last list when there is none any more).
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty().split(':')
            .any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    }.getOrDefault(false)

/**
 * Only this app, its system media surfaces, and the automotive and assistant controllers may connect. A random installed app must
 * not be able to browse the library or send transport and custom commands. [trusted] is Media3's own verdict (a system app, or one
 * holding MEDIA_CONTENT_CONTROL), which is what lets One UI's lock screen and Now Bar in, or [readsNotifications].
 */
internal fun isControllerAllowed(
    packageName: String,
    ownPackage: String,
    trusted: Boolean,
    automotive: Boolean,
    autoCompanion: Boolean,
): Boolean = packageName == ownPackage ||
    trusted ||
    automotive ||
    autoCompanion ||
    packageName in TRUSTED_CONTROLLER_PACKAGES
