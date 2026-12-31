package com.fahadali.onemusic.engine.playback

import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.media3.common.Player

/**
 * Shuffle and repeat between the phone and a car or speaker with buttons for them (Bluetooth's player settings). One UI's Bluetooth
 * sends the listener's choice to the media session as the custom action [ACTION], with [SHUFFLE] or [REPEAT] in it, and hears of a
 * change made on the phone from the session event of the same name with both. Android's own Bluetooth uses the session's shuffle and
 * repeat modes, which [SessionPlayer] answers.
 *
 * Whether One UI does this for every player is up to it; without a request only the event is sent, and only on a change.
 */
internal object CarModes {
    const val ACTION = "com.samsung.android.bt.AVRCP"
    private const val SHUFFLE = "shuffle"
    private const val REPEAT = "repeat"

    /** Both, as the event has them. */
    fun state(shuffle: Boolean, repeatMode: Int): Bundle = bundleOf(SHUFFLE to if (shuffle) 1 else 0, REPEAT to repeatOf(repeatMode))

    /** Whether [args] turn shuffle on or off; null when they are not about it. */
    fun shuffleIn(args: Bundle): Boolean? = if (args.containsKey(SHUFFLE)) args.getInt(SHUFFLE) != 0 else null

    /** The player's repeat mode [args] ask for; null when they are not about it. */
    fun repeatIn(args: Bundle): Int? = if (args.containsKey(REPEAT)) modeOf(args.getInt(REPEAT)) else null

    // Off, one and all, in the order One UI counts them: the player's own.
    internal fun repeatOf(mode: Int): Int = when (mode) {
        Player.REPEAT_MODE_ONE -> 1
        Player.REPEAT_MODE_ALL -> 2
        else -> 0
    }

    internal fun modeOf(value: Int): Int? = when (value) {
        0 -> Player.REPEAT_MODE_OFF
        1 -> Player.REPEAT_MODE_ONE
        2 -> Player.REPEAT_MODE_ALL
        else -> null
    }
}
