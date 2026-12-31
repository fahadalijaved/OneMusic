package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.runtime.RuntimeKey

/** The playback values the app shares while it runs (through RuntimeState) and never stores. */
object PlaybackRuntime {

    /**
     * The audio session id of the player that holds the session, for equalizer apps and the sound settings. 0 (C.AUDIO_SESSION_ID_UNSET)
     * while no player exists.
     */
    val AUDIO_SESSION_ID = RuntimeKey("audio_session_id", 0)

    /** The latest queue edit the queue page can undo, or null once it can no longer be undone. */
    val QUEUE_UNDO_NOTICE = RuntimeKey<QueueUndoNotice?>("queue_undo_notice", null)

    /** The last track passed over because it cannot be played, for the app to say so; null until one was. */
    val UNPLAYABLE_NOTICE = RuntimeKey<com.fahadali.onemusic.engine.playback.stream.UnplayableNotice?>("unplayable_notice", null)

    /**
     * The last run of queue songs passed over offline ([OfflineSkipFeature]), for the app to say so once; null until one was. A
     * notice with [OfflineSkipNotice.nothingReady] means nothing in the queue plays offline and playback paused.
     */
    val OFFLINE_SKIPS = RuntimeKey<OfflineSkipNotice?>("offline_skips", null)

    /**
     * Whether the song playing (a YouTube Music song) is loading: finding its stream, connecting or buffering. Downloads stand aside
     * between their ranges while it is, so a download never makes the song stall.
     */
    val STREAM_LOADING = RuntimeKey("stream_loading", false)
}
