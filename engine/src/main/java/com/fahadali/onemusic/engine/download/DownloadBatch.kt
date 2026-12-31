package com.fahadali.onemusic.engine.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * The downloads asked for since the app was opened, as one batch: what the notification ("Downloading 3 of 12"), the Downloads
 * page's In progress header and a detail page's "Downloading 4 of 12" count.
 *
 * Deliberately not persisted: it is a record of one sitting. After a restart what is on disk is the whole truth and the Downloads page
 * is where to read it.
 *
 * ### Why [State.visible] is not just "something is downloading"
 *
 * A download is the one thing a user starts and walks away from, so the moment it finishes is a moment nobody is watching. The batch
 * stays visible until it has been seen after it went quiet ([markSeen]): a look while it still runs is checking in, not signing off.
 */
class DownloadBatch {

    /** Where one song of the batch has got to. */
    sealed interface Step {
        data object Queued : Step

        /** [fraction] is 0 until the length is known; [bytes] of [total]. */
        data class Running(val fraction: Float, val bytes: Long = 0, val total: Long = 0) : Step

        data object Done : Step

        data class Failed(val reason: DownloadFailure) : Step

        /** Neither waiting nor coming back: nothing left to watch. */
        val settled: Boolean get() = this is Done || this is Failed
    }

    data class Item(
        /** The id the tap used, which everything here is keyed by. */
        val videoId: String,
        val title: String,
        val step: Step,
        /** The collection it was asked with, when it was. */
        val from: String? = null,
        /** Ask order, so the list reads the way the queue drains. */
        val sequence: Long,
    )

    data class State(
        val items: List<Item> = emptyList(),
        /** When the batch was last looked at, on the batch's own clock. */
        val seenAt: Long = 0L,
        /** When the last song of it stopped moving, on the same clock. */
        val settledAt: Long = 0L,
    ) {
        val waiting: Int get() = items.count { !it.step.settled }
        val finished: Int get() = items.count { it.step is Step.Done }
        val failed: Int get() = items.count { it.step is Step.Failed }

        /** Whether anything is still queued or running. */
        val busy: Boolean get() = waiting > 0

        /** Songs settled (done or failed), for "Downloading 4 of 12". */
        val settled: Int get() = items.count { it.step.settled }

        /** Bytes landed and expected across the running songs. */
        val bytesDone: Long get() = items.sumOf { (it.step as? Step.Running)?.bytes ?: 0L }
        val bytesTotal: Long get() = items.sumOf { (it.step as? Step.Running)?.total ?: 0L }

        /**
         * How far through the whole batch this is, a settled song counting whole whichever way it settled: a failure is not progress,
         * but a bar that can never fill because one song died reads as a download still going.
         */
        val fraction: Float
            get() {
                if (items.isEmpty()) return 0f
                val total = items.sumOf { item ->
                    when (val step = item.step) {
                        is Step.Running -> step.fraction.toDouble()
                        Step.Queued -> 0.0
                        else -> 1.0
                    }
                }
                return (total / items.size).toFloat().coerceIn(0f, 1f)
            }

        /** Not "is downloading" but "is unaccounted for". */
        val visible: Boolean get() = items.isNotEmpty() && (busy || seenAt < settledAt)
    }

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    /**
     * A logical clock for the ask order and both timestamps. Not a wall clock: these values are only compared with each other, and a
     * clock set backwards would hide a finished batch. Atomic because several workers report at once and `update` may retry.
     */
    private val clock = AtomicLong(0L)

    private fun tick(): Long = clock.incrementAndGet()

    /** A song was accepted into the queue. Asking again for a song already listed resets its row rather than adding a second. */
    fun queued(videoId: String, title: String, from: String? = null) {
        mutable.update { state ->
            val existing = state.items.indexOfFirst { it.videoId == videoId }
            val item = Item(
                videoId = videoId,
                title = title,
                step = Step.Queued,
                from = from ?: state.items.getOrNull(existing)?.from,
                sequence = if (existing >= 0) state.items[existing].sequence else tick(),
            )
            val items = if (existing >= 0) state.items.toMutableList().also { it[existing] = item } else state.items + item
            state.copy(items = items)
        }
    }

    fun running(videoId: String, bytes: Long, total: Long) {
        val fraction = if (total <= 0) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
        set(videoId, Step.Running(fraction, bytes, total))
    }

    /** As [running], with a fraction only. */
    fun running(videoId: String, fraction: Float) = set(videoId, Step.Running(fraction))

    fun done(videoId: String) = set(videoId, Step.Done)

    fun failed(videoId: String, reason: DownloadFailure) = set(videoId, Step.Failed(reason))

    /** The song being fetched is another than the one tapped (a music video's song version): the row is renamed, not added. */
    fun retitle(videoId: String, title: String) {
        mutable.update { state ->
            val index = state.items.indexOfFirst { it.videoId == videoId }
            if (index < 0) return@update state
            state.copy(items = state.items.toMutableList().also { it[index] = it[index].copy(title = title) })
        }
    }

    /** Drops a row entirely: a download called off. Removing the last unsettled row is the batch going quiet. */
    fun forget(videoId: String) {
        mutable.update { state ->
            val items = state.items.filterNot { it.videoId == videoId }
            if (items.size == state.items.size) return@update state
            state.copy(items = items, settledAt = if (items.none { !it.step.settled }) tick() else state.settledAt)
        }
    }

    /** The batch was looked at (the Downloads page open). */
    fun markSeen() {
        mutable.update { it.copy(seenAt = tick()) }
    }

    /** Empties the batch. */
    fun clear() {
        mutable.value = State()
    }

    private fun set(videoId: String, step: Step) {
        mutable.update { state ->
            val index = state.items.indexOfFirst { it.videoId == videoId }
            if (index < 0) return@update state
            val items = state.items.toMutableList().also { it[index] = it[index].copy(step = step) }
            // Only the last song settling closes the batch.
            val quiet = items.none { !it.step.settled }
            state.copy(items = items, settledAt = if (step.settled && quiet) tick() else state.settledAt)
        }
    }
}
