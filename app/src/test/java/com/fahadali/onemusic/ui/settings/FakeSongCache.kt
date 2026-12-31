package com.fahadali.onemusic.ui.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.IOException

/** A song cache that holds [bytes] and empties on clear, once the test lets [gate] go. For the Storage and data page. */
class FakeSongCache(@Volatile var bytes: Long) : SongCache {
    @Volatile var clears = 0
    var gate = CompletableDeferred<Unit>().apply { complete(Unit) }
    var sizeFails = false

    override suspend fun sizeBytes(): Long {
        if (sizeFails) throw IOException("unreadable")
        return bytes
    }

    override suspend fun clear() {
        clears++
        gate.await()
        bytes = 0
    }

    /** Song cache rows on this cache, worked on the main thread (a page test's looper runs them). */
    fun work(): SongCacheWork = SongCacheWork(CoroutineScope(SupervisorJob() + Dispatchers.Main)) { this }
}
