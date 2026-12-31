package com.fahadali.onemusic.engine.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The heart on a YouTube Music track, on the account too: whenever a track goes into OneMusic's favourites it is liked on the
 * signed-in account, and taken out it is un-liked ([LikeStatus.INDIFFERENT]). The new rating shows at once ([LikeState]) and is put
 * back if YouTube refuses it; the favourite itself stays as the listener left it. Signed out, or for a file on the phone, nothing is
 * sent: the heart is OneMusic's own.
 *
 * Called from every heart (the player's, a list's menu, the notification's), on any thread; the request runs in [scope].
 */
class LikeSync(
    private val scope: CoroutineScope,
    private val signedIn: () -> Boolean,
    private val rate: suspend (videoId: String, status: LikeStatus) -> Result<Unit> = { id, status -> OnlineMusic.rate(id, status) },
    private val likes: LikeState = LikeState,
) {
    /** The request under way per track: a second tap replaces the first. */
    private val pending = ConcurrentHashMap<String, Job>()

    /** [song] went into ([favourite]) or out of the favourites. */
    fun changed(song: Song, favourite: Boolean) {
        if (!song.isOnline() || !signedIn()) return
        val videoId = song.videoId
        val previous = likes.overrides.value[videoId]
        val target = if (favourite) LikeStatus.LIKE else LikeStatus.INDIFFERENT
        if (previous == target) return
        likes.set(videoId, target)
        pending.remove(videoId)?.cancel()
        pending[videoId] = scope.launch {
            rate(videoId, target).onFailure {
                // Put back what was there, unless another tap has changed it since.
                if (likes.overrides.value[videoId] == target) likes.restore(videoId, previous)
                TrackLog.w(TAG, "the account did not take the rating: ${it.message}", about = videoId)
            }
        }
    }

    /** Several songs at once (a selection added to or taken out of the favourites). */
    fun changed(songs: Collection<Song>, favourite: Boolean) = songs.forEach { changed(it, favourite) }

    private companion object {
        const val TAG = "OM/Likes"
    }
}
