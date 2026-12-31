package com.fahadali.onemusic.engine.playback

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import com.fahadali.onemusic.engine.R
import com.fahadali.onemusic.engine.model.Song

/**
 * The buttons the session offers beside previous, play / pause and next: Favourite (for a song on the phone), Shuffle and Repeat,
 * in that order (Samsung's own order; One UI decides how many the compact notification shows). The notification, the lock screen,
 * the Now Bar and a car draw them; each shows its state with its own icon and says it in its name.
 *
 * Previous and Next keep their places through the session's slot reservations (see the service), so these never move into Next's
 * place on the last song of a queue.
 */
internal object MediaButtonPreferences {

    /** [favourite]: whether the current song is a favourite; null when it cannot be one (no Favourite button then). */
    fun buttons(
        context: Context,
        icons: NotificationIcons,
        shuffle: Boolean,
        repeatMode: Int,
        favourite: Boolean? = null,
    ): List<CommandButton> {
        val shuffleButton = CommandButton.Builder(if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setCustomIconResId(if (shuffle) icons.shuffleOn else icons.shuffleOff)
            .setSessionCommand(SessionCommands.command(SessionCommands.TOGGLE_SHUFFLE))
            .setDisplayName(context.getString(if (shuffle) R.string.playback_shuffle_on else R.string.playback_shuffle_off))
            .build()
        val (repeatIcon, repeatIconRes, repeatName) = when (repeatMode) {
            Player.REPEAT_MODE_ALL -> Triple(CommandButton.ICON_REPEAT_ALL, icons.repeatAll, R.string.playback_repeat_all)
            Player.REPEAT_MODE_ONE -> Triple(CommandButton.ICON_REPEAT_ONE, icons.repeatOne, R.string.playback_repeat_one)
            else -> Triple(CommandButton.ICON_REPEAT_OFF, icons.repeatOff, R.string.playback_repeat_off)
        }
        val repeatButton = CommandButton.Builder(repeatIcon)
            .setCustomIconResId(repeatIconRes)
            .setSessionCommand(SessionCommands.command(SessionCommands.CYCLE_REPEAT))
            .setDisplayName(context.getString(repeatName))
            .build()
        val favouriteButton = favourite?.let { on ->
            CommandButton.Builder(if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .apply {
                    val icon = if (on) icons.favouriteOn else icons.favouriteOff
                    if (icon != 0) setCustomIconResId(icon)
                }
                .setSessionCommand(SessionCommands.command(SessionCommands.TOGGLE_FAVORITE))
                .setDisplayName(context.getString(if (on) R.string.playback_favourite_remove else R.string.playback_favourite_add))
                .build()
        }
        return listOfNotNull(favouriteButton, shuffleButton, repeatButton)
    }
}

/** Whether [song] can be a favourite from the player's buttons: a file on the phone, or a YouTube Music track. */
fun canFavourite(song: Song): Boolean = song.localUri != null || song.isOnline()

/** Repeat's next setting when it is tapped: off, then all, then this song, then off again. */
fun nextRepeatMode(repeatMode: Int): Int = when (repeatMode) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}
