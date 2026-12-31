package com.fahadali.onemusic.engine.playback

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
 * Only this app, its system media surfaces, and the automotive and assistant controllers may connect. A random installed app must
 * not be able to browse the library or send transport and custom commands. [trusted] is Media3's own verdict (a system app, or one
 * holding MEDIA_CONTENT_CONTROL), which is what lets One UI's lock screen and Now Bar in.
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
