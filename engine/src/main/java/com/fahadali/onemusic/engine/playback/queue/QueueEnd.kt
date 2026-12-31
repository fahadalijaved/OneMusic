package com.fahadali.onemusic.engine.playback.queue

import androidx.media3.common.C
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.playback.fromAutoplay

/**
 * Whether the song playing is the queue's last, for a sleep timer that waits for the end of the queue: nothing follows it, or only
 * what the listener did not queue. That is AutoPlay's songs (one already playing is then the last), the next round of repeat-all, or the same song again
 * under repeat-one (which would otherwise never end).
 */
internal fun Player.isAtQueueEnd(): Boolean {
    if (repeatMode == Player.REPEAT_MODE_ONE) return true
    val at = currentMediaItemIndex
    val next = nextMediaItemIndex
    if (at !in 0 until mediaItemCount || next == C.INDEX_UNSET || next !in 0 until mediaItemCount) return true
    val following = getMediaItemAt(next)
    if (following.fromAutoplay) return true
    if (repeatMode != Player.REPEAT_MODE_ALL) return false
    // A long list's next round is lined up after this one: its rows say which round they are of.
    val round = following.contextCycleId
    if (round != null) {
        val mine = (at downTo 0).firstNotNullOfOrNull { getMediaItemAt(it).contextCycleId }
        if (mine != null && mine != round) return true
    }
    return next == currentTimeline.getFirstWindowIndex(shuffleModeEnabled)
}
