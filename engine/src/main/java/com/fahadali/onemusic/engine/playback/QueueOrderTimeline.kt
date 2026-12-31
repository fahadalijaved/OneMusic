package com.fahadali.onemusic.engine.playback

import androidx.annotation.OptIn
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ForwardingTimeline

/**
 * A timeline that always walks in queue order, whatever shuffle flag it is asked with.
 *
 * OneMusic shuffles by reordering the queue itself ([com.fahadali.onemusic.engine.playback.queue.QueueShuffle]); ExoPlayer's own
 * shuffle mode stays off. The session still reports the app's shuffle as on to controllers, and a player resolving next and
 * previous with that flag would walk ExoPlayer's unused random order instead, picking (or refusing) the wrong track. Wrapping the
 * facade's timeline in this keeps every next, previous, first and last in the order the queue shows.
 */
@OptIn(UnstableApi::class)
class QueueOrderTimeline(timeline: Timeline) : ForwardingTimeline(timeline) {

    override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
        timeline.getNextWindowIndex(windowIndex, repeatMode, /* shuffleModeEnabled = */ false)

    override fun getPreviousWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
        timeline.getPreviousWindowIndex(windowIndex, repeatMode, /* shuffleModeEnabled = */ false)

    override fun getFirstWindowIndex(shuffleModeEnabled: Boolean): Int =
        timeline.getFirstWindowIndex(/* shuffleModeEnabled = */ false)

    override fun getLastWindowIndex(shuffleModeEnabled: Boolean): Int =
        timeline.getLastWindowIndex(/* shuffleModeEnabled = */ false)
}
