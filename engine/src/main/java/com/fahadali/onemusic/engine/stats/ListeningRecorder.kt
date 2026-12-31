package com.fahadali.onemusic.engine.stats

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import kotlin.math.min

/** Fills in what a song did not bring with it (an album, links) before it is recorded. Never blocks: it gives what it has. */
fun interface TrackEnricher {
    fun enrich(song: Song): Song
}

/**
 * Turns playback's ticks into [ListeningStore]'s numbers.
 *
 * It samples rather than measures: each tick (only while sound comes out) adds the clock time since the last tick, capped at
 * [MAX_STEP_MS] so the gap across a pause or a doze never counts as listening. The song's position is never read, so seeking does not
 * add or take away. The first tick of each track only anchors the clock, which undercounts by at most one tick per track: the right
 * way to be wrong.
 *
 * Minutes add up continuously; a *play* counts once per listen, when at least half the track (at most [PLAY_CEILING_MS]) and never
 * less than [PLAY_FLOOR_MS] has been heard. Nothing is recorded while [enabled] says no (listening history paused).
 *
 * [clock] is a monotonic one (elapsed time), so a change of the phone's time cannot make a step.
 */
class ListeningRecorder(
    private val store: ListeningStore,
    private val clock: () -> Long,
    private val enabled: () -> Boolean = { true },
    private val enricher: TrackEnricher? = null,
) {
    private var currentId: String? = null
    private var lastSampleAt = 0L
    private var playedThisTrack = 0L
    private var playCounted = false
    private var samplesSinceFlush = 0

    /** One tick while [song] plays. [durationMs] is the player's length for it (0 when not known yet). */
    @Synchronized
    fun onSample(song: Song, durationMs: Long) {
        if (!enabled()) {
            reset()
            return
        }
        val now = clock()
        if (song.videoId != currentId) {
            currentId = song.videoId
            lastSampleAt = now
            playedThisTrack = 0L
            playCounted = false
            return
        }
        val step = (now - lastSampleAt).coerceIn(0L, MAX_STEP_MS)
        lastSampleAt = now
        if (step <= 0L) return
        playedThisTrack += step

        val length = durationMs.takeIf { it > 0 } ?: song.durationMillis()
        val threshold = if (length > 0) min(length / 2, PLAY_CEILING_MS).coerceAtLeast(PLAY_FLOOR_MS) else PLAY_FLOOR_MS
        val counts = !playCounted && playedThisTrack >= threshold
        if (counts) playCounted = true

        store.record(enricher?.enrich(song) ?: song, step, counts)
        if (++samplesSinceFlush >= FLUSH_EVERY) {
            samplesSinceFlush = 0
            store.flush()
        }
    }

    /** Playback paused, stopped or moved to another track: the next tick anchors again, and what was heard is written. */
    @Synchronized
    fun onStopped() {
        reset()
        store.flush()
    }

    private fun reset() {
        currentId = null
        playedThisTrack = 0L
        playCounted = false
        samplesSinceFlush = 0
    }

    companion object {
        /** The most one tick may add: a little over the tick interval, so a late tick still counts in full. */
        const val MAX_STEP_MS = 8_000L

        /** Under half a minute is not a listen. */
        const val PLAY_FLOOR_MS = 30_000L

        /** Past four minutes heard, it is a listen however long the track. */
        const val PLAY_CEILING_MS = 4 * 60 * 1_000L

        /** Ticks between writes: about half a minute of listening. */
        const val FLUSH_EVERY = 6
    }
}
