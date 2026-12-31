package com.fahadali.onemusic.engine.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

/**
 * The custom commands OneMusic's media session takes, with the argument keys they read. Shuffle and Repeat are the notification's
 * buttons, so every controller the session lets in may send those two ([BUTTON_ACTIONS]); the rest only OneMusic itself sends (the
 * session's onConnect hands them to the app and to nobody else).
 *
 * Every command that edits the queue goes through the service, which owns the player: items read back through a controller have
 * lost their playback URI and the queue metadata only the service keeps.
 */
object SessionCommands {

    private const val ACTION = "com.fahadali.onemusic.action."
    private const val EXTRA = "com.fahadali.onemusic.extra."

    /**
     * Start a bounded context (an album, playlist or list too long to hand to the player whole). The request itself stays in this
     * process ([com.fahadali.onemusic.engine.playback.queue.BoundedContextRequests]); the command carries its handoff token.
     */
    const val START_BOUNDED_CONTEXT = ACTION + "START_BOUNDED_CONTEXT"
    const val CLEAR_BOUNDED_CONTEXT = ACTION + "CLEAR_BOUNDED_CONTEXT"
    const val EXTRA_BOUNDED_CONTEXT_TOKEN = EXTRA + "boundedContext.token"

    /** Shuffle on or off, as an edit to the queue ([com.fahadali.onemusic.engine.playback.queue.QueueShuffle]). */
    const val TOGGLE_SHUFFLE = ACTION + "TOGGLE_SHUFFLE"

    /** Repeat off, all, one, in that order; for a Repeat button on the notification. */
    const val CYCLE_REPEAT = ACTION + "CYCLE_REPEAT"

    /** The current song into or out of the favourites; for the Favourite button (songs on the phone only). */
    const val TOGGLE_FAVORITE = ACTION + "TOGGLE_FAVORITE"

    /** Move an existing queue occurrence to the user's queue without resolving or copying its media source. */
    const val QUEUE_MOVE_TO_USER = ACTION + "QUEUE_MOVE_TO_USER"
    const val EXTRA_QUEUE_MOVE_INDEX = EXTRA + "queueMove.index"
    const val EXTRA_QUEUE_MOVE_ENTRY = EXTRA + "queueMove.entry"
    const val EXTRA_QUEUE_MOVE_MEDIA = EXTRA + "queueMove.media"

    /**
     * Optional, for [QUEUE_MOVE_TO_USER]: true moves the row to the front of the user's queue (play next), false to its end. Left
     * out, the swipe setting ([com.fahadali.onemusic.engine.settings.Keys.SWIPE_TO_PLAY_NEXT]) decides.
     */
    const val EXTRA_QUEUE_MOVE_NEXT = EXTRA + "queueMove.next"

    /**
     * Play a history row again from the queue page, keeping later history as history. Takes the same index/entry/media extras as
     * [QUEUE_MOVE_TO_USER].
     */
    const val QUEUE_REPLAY_HISTORY = ACTION + "QUEUE_REPLAY_HISTORY"

    /** Remove queue rows, or clear the queue, with an undo the queue page offers in a snackbar. */
    const val QUEUE_REMOVE_WITH_UNDO = ACTION + "QUEUE_REMOVE_WITH_UNDO"
    const val QUEUE_REMOVE_ENTRIES_WITH_UNDO = ACTION + "QUEUE_REMOVE_ENTRIES_WITH_UNDO"
    const val QUEUE_CLEAR_WITH_UNDO = ACTION + "QUEUE_CLEAR_WITH_UNDO"
    /** As the clear above, but everything after the song playing now, and the rest of the list it came from. */
    const val QUEUE_CLEAR_UPCOMING_WITH_UNDO = ACTION + "QUEUE_CLEAR_UPCOMING_WITH_UNDO"
    const val QUEUE_UNDO = ACTION + "QUEUE_UNDO"
    const val EXTRA_QUEUE_UNDO_TOKEN = EXTRA + "queueUndo.token"
    const val EXTRA_QUEUE_BULK_MEDIA_IDS = EXTRA + "queueBulk.mediaIds"
    const val EXTRA_QUEUE_BULK_ENTRY_IDS = EXTRA + "queueBulk.entryIds"
    const val EXTRA_QUEUE_BULK_ENTRY_ID_PRESENT = EXTRA + "queueBulk.entryIdPresent"
    const val EXTRA_QUEUE_BULK_OCCURRENCES = EXTRA + "queueBulk.occurrences"

    /**
     * A radio from a song ([RadioFeature]): [EXTRA_RADIO_SEED] is the song as a bundle ([toSongBundle]); the result's extras carry
     * [EXTRA_RADIO_RESULT], a [RadioResult] name.
     */
    const val START_RADIO = ACTION + "START_RADIO"
    const val EXTRA_RADIO_SEED = EXTRA + "radio.seed"
    const val EXTRA_RADIO_RESULT = EXTRA + "radio.result"

    /**
     * Sent by the session to OneMusic's own controllers (never the other way): the current song's stream status, as
     * [com.fahadali.onemusic.engine.playback.stream.status.StreamStatus.toBundle] in the command's arguments.
     */
    const val STREAM_STATUS = ACTION + "STREAM_STATUS"

    /**
     * Sent by the session to OneMusic's own controllers (never the other way): the Song / Video switch for the current track, as
     * [com.fahadali.onemusic.engine.playback.video.VideoOffer.toBundle] in the command's arguments.
     */
    const val VIDEO_OFFER = ACTION + "VIDEO_OFFER"

    /** Now Playing's Song / Video switch: [EXTRA_VIDEO_ON] true for Video, false for Song, for the current track. */
    const val SET_VIDEO_MODE = ACTION + "SET_VIDEO_MODE"
    const val EXTRA_VIDEO_ON = EXTRA + "video.on"

    /** Now Playing is open on a song that has a music video: its picture is looked up ahead of the tap on Video. */
    const val PREPARE_VIDEO = ACTION + "PREPARE_VIDEO"

    /**
     * A song's info was edited: [EXTRA_SONG] is the song as it is now ([toSongBundle]), and the queue shows it. [EXTRA_FILE_MOVED]: the
     * bytes of its file have moved too, so it is opened anew.
     */
    const val SONG_CHANGED = ACTION + "SONG_CHANGED"
    const val EXTRA_SONG = EXTRA + "song"
    const val EXTRA_FILE_MOVED = EXTRA + "song.fileMoved"

    /** Every custom action, in the order onConnect grants them. */
    val ACTIONS: List<String> = listOf(
        START_BOUNDED_CONTEXT,
        CLEAR_BOUNDED_CONTEXT,
        TOGGLE_SHUFFLE,
        CYCLE_REPEAT,
        TOGGLE_FAVORITE,
        QUEUE_MOVE_TO_USER,
        QUEUE_REPLAY_HISTORY,
        QUEUE_REMOVE_WITH_UNDO,
        QUEUE_REMOVE_ENTRIES_WITH_UNDO,
        QUEUE_CLEAR_WITH_UNDO,
        QUEUE_CLEAR_UPCOMING_WITH_UNDO,
        QUEUE_UNDO,
        START_RADIO,
        SET_VIDEO_MODE,
        PREPARE_VIDEO,
        SONG_CHANGED,
    )

    /**
     * The commands behind the session's own buttons (Favourite, Shuffle, Repeat), which the system's media controls and a car send
     * too.
     */
    val BUTTON_ACTIONS: List<String> = listOf(TOGGLE_FAVORITE, TOGGLE_SHUFFLE, CYCLE_REPEAT)

    /** The command for [action], as controllers send it and the session grants it. */
    fun command(action: String): SessionCommand = SessionCommand(action, Bundle.EMPTY)
}
