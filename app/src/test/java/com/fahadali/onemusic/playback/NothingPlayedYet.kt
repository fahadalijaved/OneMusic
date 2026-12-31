package com.fahadali.onemusic.playback

import android.content.Context
import com.fahadali.onemusic.engine.playback.queue.BoundedContextPersistence
import com.fahadali.onemusic.engine.playback.queue.LastPlayed

/**
 * Forgets the queue a test before this one played. The two stores live as long as the process, which tests share, so the service of the
 * next test would start with it.
 */
fun nothingPlayedYet(context: Context) {
    LastPlayed.init(context)
    LastPlayed.clearImmediately()
    BoundedContextPersistence.init(context)
    BoundedContextPersistence.clearImmediately()
}
