package com.fahadali.onemusic.engine.playback.cache

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import java.util.TreeSet

/**
 * Media3's least-recently-used evictor, except the ceiling is a `var` rather than fixed at construction.
 *
 * A SimpleCache can be opened once per process, so a change of the cache size setting cannot build a new one with another evictor:
 * this lets the limit move without tearing the cache down (which would orphan the data sources the player already holds).
 *
 * ## The opening of a track
 *
 * Plain LRU has a pathology here. A track's first bytes are read once, when playback starts, and never again; its tail is read on
 * and on as the listener keeps listening. So the head is always the oldest span a track owns, and plain LRU always evicts it first:
 * with a full cache most tracks sit on disk almost whole with their openings gone, and every replay has to wait on the network for
 * its first second.
 *
 * So head spans are held back from eviction, up to [headBudgetBytes] in total. The budget matters: heads are never re-read, so
 * nothing would ever age them out, and an unbounded exemption would fill the cache with openings. Past the budget the oldest
 * protected head goes back to ordinary LRU, which is both a bound and about the right policy: the tracks played longest ago are the
 * ones least likely to come round again.
 *
 * Called by the cache under its own lock; [applyNow] must be called holding it too.
 */
@OptIn(UnstableApi::class)
class DynamicLruCacheEvictor(
    @Volatile var maxBytes: Long,
    /** How far into a track counts as its head. */
    private val headBytes: Long = DEFAULT_HEAD_BYTES,
    /** Ceiling on the total held back. */
    private val headBudgetBytes: Long = DEFAULT_HEAD_BUDGET_BYTES,
) : CacheEvictor {

    private val leastRecentlyUsed = TreeSet<CacheSpan>(::compare)

    /** Head spans exempt from eviction, oldest first. */
    private val protectedHeads = TreeSet<CacheSpan>(::compare)
    private var protectedSize = 0L
    private var currentSize = 0L

    private fun isHead(span: CacheSpan): Boolean = span.position < headBytes

    override fun requiresCacheSpanTouches() = true

    override fun onCacheInitialized() = Unit

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evictCache(cache, length)
    }

    /**
     * Told the key of an entry whose spans were added or removed (not merely touched by a read), under the cache's lock: it must only
     * note the key and return.
     */
    @Volatile
    var onSpansChanged: ((key: String) -> Unit)? = null

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        added(cache, span)
        onSpansChanged?.invoke(span.key)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        removed(span)
        onSpansChanged?.invoke(span.key)
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        removed(oldSpan)
        added(cache, newSpan)
    }

    private fun added(cache: Cache, span: CacheSpan) {
        if (isHead(span) && protectedSize + span.length <= headBudgetBytes) {
            protectedHeads.add(span)
            protectedSize += span.length
        } else {
            leastRecentlyUsed.add(span)
        }
        currentSize += span.length
        evictCache(cache, 0)
    }

    private fun removed(span: CacheSpan) {
        if (protectedHeads.remove(span)) {
            protectedSize -= span.length
        } else {
            leastRecentlyUsed.remove(span)
        }
        currentSize -= span.length
    }

    /** Reclaims space at once when [maxBytes] drops, rather than at the next write. */
    fun applyNow(cache: Cache) = evictCache(cache, 0)

    private fun evictCache(cache: Cache, requiredSpace: Long) {
        while (currentSize + requiredSpace > maxBytes) {
            if (leastRecentlyUsed.isNotEmpty()) {
                cache.removeSpan(leastRecentlyUsed.first())
                continue
            }
            // Nothing left but protected heads: the oldest goes back to ordinary LRU, so the exemption can never hold the cache
            // above its own ceiling; the next pass evicts it like any other span.
            val oldest = protectedHeads.pollFirst() ?: return
            protectedSize -= oldest.length
            leastRecentlyUsed.add(oldest)
        }
    }

    private companion object {
        /** A few seconds of any compressed stream, comfortably. */
        const val DEFAULT_HEAD_BYTES = 4L * 1024 * 1024

        /** Total held back: roughly a hundred openings, without denting the cache. */
        const val DEFAULT_HEAD_BUDGET_BYTES = 96L * 1024 * 1024

        fun compare(lhs: CacheSpan, rhs: CacheSpan): Int {
            val delta = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
            return when {
                delta == 0L -> lhs.compareTo(rhs)
                delta < 0L -> -1
                else -> 1
            }
        }
    }
}
