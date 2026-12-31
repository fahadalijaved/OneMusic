package com.fahadali.onemusic.engine.playback

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.R
import com.fahadali.onemusic.engine.model.QueueEntryIdentity
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.playback.queue.BoundedQueueEditState
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.playback.queue.QueueWindow
import com.fahadali.onemusic.engine.playback.queue.QueueWindowEntry
import com.fahadali.onemusic.engine.playback.queue.QueueWindowSnapshot
import com.fahadali.onemusic.engine.playback.queue.contextCycleId
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * The queue page's edits that the service carries out itself, because only it holds the real items (a controller's copies have lost
 * their playback URIs and the queue metadata): moving a row into the user's queue, playing a history row again, and removing rows or
 * clearing the user's queue with an undo.
 *
 * An undo is offered for a short while ([UNDO_WINDOW_MS]) and only while nothing else has touched the queue: any listener action, a
 * seek, a track change or a repeat change withdraws it ([invalidate]), and so does any difference between the queue now and the
 * queue the removal left ([Fingerprint]). Putting rows back never restarts the playing track unless the removal took it away.
 *
 * Edits run one at a time ([run]); all of it on the main thread.
 */
internal class QueueEditor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer?,
    /** The session's inner player: a history replay goes through it, as a listener's choice. */
    private val sessionPlayer: () -> SessionPlayer?,
    private val bounded: BoundedContexts,
    private val party: PartyGate,
    private val remote: RemoteOutput,
    private val transition: TransitionState,
    private val settings: SettingsStore,
    private val runtime: RuntimeState,
    /** Saves the queue at once (a deliberate edit is a cold-start boundary). */
    private val saveQueueNow: (ExoPlayer) -> Unit,
    /** Tells controllers a row's tier changed in place (the timeline alone does not show it). */
    private val publishQueueRefresh: (entryId: String, mediaId: String, tier: QueueTier) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {

    /** What the queue looked like, and everything that would make an undo put back the wrong thing. */
    private data class Fingerprint(
        val player: ExoPlayer,
        val items: List<MediaItem>,
        val currentIndex: Int,
        val repeatMode: Int,
        val playWhenReady: Boolean,
        val contextToken: String?,
        val contextRegistryToken: String?,
        val contextVersion: Long?,
        val window: QueueWindowSnapshot?,
        val contextEnded: Boolean,
        val edits: BoundedQueueEditState,
        val source: QueueSource?,
        val routeRevision: Long,
        val remoteActive: Boolean,
        val inParty: Boolean,
        val controlsLocked: Boolean,
    )

    private data class Edit(
        val token: String,
        val before: Fingerprint,
        val positionMs: Long,
        val removedCurrent: Boolean,
        val after: Fingerprint,
        val expiresAt: Long,
    )

    /** An undo putting rows back: until its events have been delivered, they are not a listener's or the queue's own moves. */
    private class RestoreBatch(val player: ExoPlayer, val items: List<MediaItem>, val index: Int) {
        var applying = true
        val settled = CompletableDeferred<Unit>()
        fun matches(active: ExoPlayer): Boolean = player === active &&
            active.currentMediaItemIndex == index && active.mediaItemCount == items.size &&
            items.indices.all { active.getMediaItemAt(it) === items[it] }
    }

    private val mutex = Mutex()
    private var edit: Edit? = null
    private var expiryJob: Job? = null
    private var restoreBatch: RestoreBatch? = null
    private var routeRevision = 0L
    private var invalidationRevision = 0L
    private var mutationSettled: CompletableDeferred<Unit>? = null

    /** Runs one queue command, after any other still running. True when the queue changed as asked. */
    suspend fun run(action: String, args: Bundle): Boolean = mutex.withLock {
        when (action) {
            SessionCommands.QUEUE_UNDO -> undo(args)
            SessionCommands.QUEUE_REMOVE_ENTRIES_WITH_UNDO -> removeEntriesWithUndo(args)
            SessionCommands.QUEUE_REMOVE_WITH_UNDO -> removeWithUndo(args, clear = false)
            SessionCommands.QUEUE_CLEAR_WITH_UNDO -> removeWithUndo(args, clear = true)
            SessionCommands.QUEUE_CLEAR_UPCOMING_WITH_UNDO -> clearUpcomingWithUndo()
            SessionCommands.QUEUE_MOVE_TO_USER -> moveToUser(args)
            SessionCommands.QUEUE_REPLAY_HISTORY -> replayFromHistory(args)
            else -> false
        }
    }

    /** The player's events were delivered: an edit or an undo waiting for them can finish, and the undo is checked again. */
    fun onEvents(active: ExoPlayer) {
        mutationSettled?.complete(Unit)
        restoreBatch?.takeIf { it.matches(active) }?.settled?.complete(Unit)
        checkValidity()
    }

    /** Whether an undo is putting rows back into [active] right now. */
    fun isRestoring(active: ExoPlayer): Boolean = restoreBatch?.let { it.player === active && (it.applying || it.matches(active)) } == true

    /** The sound now goes somewhere else (a new output, a remote speaker): an undo made before cannot be trusted. */
    fun onRouteChanged() {
        routeRevision++
        invalidate()
    }

    /** Withdraws the undo on offer, if any. */
    fun invalidate() {
        invalidationRevision++
        edit = null
        expiryJob?.cancel()
        expiryJob = null
        runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = null
    }

    fun checkValidity() {
        val current = edit ?: return
        if (clock() >= current.expiresAt || transition.isTransitioning() || fingerprint() != current.after) invalidate()
    }

    fun release() {
        invalidate()
        restoreBatch = null
        mutationSettled = null
    }

    private fun fingerprint(): Fingerprint? {
        val raw = player() ?: return null
        val context = bounded.registry.snapshot()
        return Fingerprint(
            player = raw,
            items = (0 until raw.mediaItemCount).map(raw::getMediaItemAt),
            currentIndex = raw.currentMediaItemIndex,
            repeatMode = raw.repeatMode,
            playWhenReady = if (remote.active) remote.playWhenReady else raw.playWhenReady,
            contextToken = bounded.token,
            contextRegistryToken = context?.contextToken,
            contextVersion = context?.version,
            window = bounded.window?.snapshot(),
            contextEnded = bounded.ended,
            edits = bounded.editState,
            source = bounded.source,
            routeRevision = routeRevision,
            remoteActive = remote.active,
            inParty = party.inParty,
            controlsLocked = party.controlsLocked,
        )
    }

    /** Waits for a transition between tracks to finish (asking it to), so the queue edited is the one that keeps playing. */
    private suspend fun settle(): Boolean = withTimeoutOrNull(SETTLE_TIMEOUT_MS) {
        if (transition.isTransitioning()) transition.onSkipRequested()
        while (transition.isTransitioning()) delay(16L)
        true
    } ?: false

    private fun positionOf(raw: ExoPlayer): Long = (if (remote.active) remote.positionMs else raw.currentPosition).coerceAtLeast(0L)

    private fun sameRoute(before: Fingerprint, current: Fingerprint): Boolean =
        before.player === current.player &&
            before.contextToken == current.contextToken &&
            before.contextRegistryToken == current.contextRegistryToken &&
            before.source == current.source &&
            before.routeRevision == current.routeRevision &&
            before.remoteActive == current.remoteActive &&
            before.inParty == current.inParty &&
            before.controlsLocked == current.controlsLocked

    private fun entryIdentities(args: Bundle): List<QueueEntryIdentity>? {
        val mediaIds = args.getStringArrayList(SessionCommands.EXTRA_QUEUE_BULK_MEDIA_IDS) ?: return null
        val entryIds = args.getStringArrayList(SessionCommands.EXTRA_QUEUE_BULK_ENTRY_IDS) ?: return null
        val hasEntryIds = args.getBooleanArray(SessionCommands.EXTRA_QUEUE_BULK_ENTRY_ID_PRESENT) ?: return null
        val occurrences = args.getIntArray(SessionCommands.EXTRA_QUEUE_BULK_OCCURRENCES) ?: return null
        return queueEntryIdentities(mediaIds, entryIds, hasEntryIds, occurrences)
    }

    /** The rows [identities] name in [before], sorted; with a [window], a later context row only when it can leave its occurrence out. */
    private fun resolveIndices(before: Fingerprint, identities: List<QueueEntryIdentity>, window: QueueWindow?): List<Int> {
        val candidates = HashMap<Pair<String, String?>, MutableList<Int>>()
        before.items.forEachIndexed { index, item ->
            candidates.getOrPut(item.mediaId to item.queueEntryId) { mutableListOf() } += index
        }
        val requested = HashSet<QueueEntryIdentity>()
        val indices = mutableListOf<Int>()
        identities.forEach { identity ->
            if (!requested.add(identity)) return@forEach
            val index = candidates[identity.mediaId to identity.queueEntryId]?.getOrNull(identity.occurrence) ?: return@forEach
            val item = before.items[index]
            if (window != null && index > before.currentIndex && item.queueTier == QueueTier.CONTEXT) {
                val canonicalIndex = item.canonicalIndex
                val cycleId = item.contextCycleId
                if (canonicalIndex == null || cycleId == null ||
                    !window.exclude(QueueWindowEntry(canonicalIndex, cycleId))
                ) return@forEach
            }
            indices += index
        }
        return indices.sorted()
    }

    private suspend fun removeEntriesWithUndo(args: Bundle): Boolean {
        if (party.controlsLocked) return false
        val requested = fingerprint() ?: return false
        val identities = entryIdentities(args) ?: return false
        if (!settle()) return false
        val before = fingerprint() ?: return false
        if (!sameRoute(requested, before) || party.controlsLocked) return false
        if (before.window != null && (before.contextToken != before.contextRegistryToken || bounded.window == null)) return false

        val contextWindow = before.window?.let { QueueWindow.restore(it) }
        val indices = resolveIndices(before, identities, contextWindow)
        if (indices.isEmpty()) return false
        val raw = before.player
        val oldPosition = positionOf(raw)
        val removedCurrent = before.currentIndex in indices
        invalidate()
        bounded.window = contextWindow
        val settled = CompletableDeferred<Unit>()
        mutationSettled = settled
        try {
            var end = indices.size
            while (end > 0) {
                var start = end - 1
                while (start > 0 && indices[start - 1] == indices[start] - 1) start--
                raw.removeMediaItems(indices[start], indices[end - 1] + 1)
                end = start
            }
        } catch (error: Exception) {
            mutationSettled = null
            bounded.window = before.window?.let { QueueWindow.restore(it) }
            throw error
        }
        val removedCount = before.items.size - raw.mediaItemCount
        if (removedCount <= 0) {
            mutationSettled = null
            bounded.window = before.window?.let { QueueWindow.restore(it) }
            return false
        }
        return finishRemoval(before, raw, oldPosition, removedCurrent, settled) {
            context.resources.getQuantityString(R.plurals.playback_queue_removed_count, removedCount, removedCount)
        }
    }

    /** One row (by index, checked against its ids) or, with [clear], every upcoming row of the user's queue. */
    private suspend fun removeWithUndo(args: Bundle, clear: Boolean): Boolean {
        if (party.controlsLocked) return false
        val requested = fingerprint() ?: return false
        val requestedIndex = args.getInt(SessionCommands.EXTRA_QUEUE_MOVE_INDEX, -1)
        if (!clear) {
            val item = requested.items.getOrNull(requestedIndex) ?: return false
            if (item.mediaId != args.getString(SessionCommands.EXTRA_QUEUE_MOVE_MEDIA) ||
                item.queueEntryId != args.getString(SessionCommands.EXTRA_QUEUE_MOVE_ENTRY)
            ) return false
        }
        if (!settle() || fingerprint() != requested) return false
        val before = fingerprint() ?: return false
        if (before.window != null && before.contextToken != before.contextRegistryToken) return false
        val raw = before.player
        val indices = if (clear) {
            (before.currentIndex + 1 until before.items.size).filter { before.items[it].queueTier == QueueTier.USER_QUEUE }
        } else {
            listOf(requestedIndex)
        }
        if (indices.isEmpty()) return false
        val oldPosition = positionOf(raw)
        val removedCurrent = before.currentIndex in indices
        invalidate()
        if (!clear) {
            // The window leaves the row out: what it adds later does not bring it back.
            before.window?.let { QueueWindow.restore(it) }?.let { window ->
                val row = before.items[requestedIndex]
                val canonicalIndex = row.canonicalIndex
                val cycleId = row.contextCycleId
                if (row.queueTier == QueueTier.CONTEXT && canonicalIndex != null && cycleId != null) window.exclude(QueueWindowEntry(canonicalIndex, cycleId))
                bounded.window = window
            }
        }
        val settled = CompletableDeferred<Unit>()
        mutationSettled = settled
        try {
            if (clear) QueueCoordinator.clearUserQueue(raw) else raw.removeMediaItem(requestedIndex)
        } catch (error: Exception) {
            mutationSettled = null
            bounded.window = before.window?.let { QueueWindow.restore(it) }
            throw error
        }
        if (raw.mediaItemCount == before.items.size) {
            mutationSettled = null
            bounded.window = before.window?.let { QueueWindow.restore(it) }
            return false
        }
        val removedCount = before.items.size - raw.mediaItemCount
        return finishRemoval(before, raw, oldPosition, removedCurrent, settled) {
            when {
                clear -> context.getString(R.string.playback_queue_cleared)
                removedCount == 1 -> context.getString(
                    R.string.playback_queue_removed_song,
                    before.items[requestedIndex].mediaMetadata.title?.toString().orEmpty(),
                )
                else -> context.resources.getQuantityString(R.plurals.playback_queue_removed_count, removedCount, removedCount)
            }
        }
    }

    /**
     * Everything after the song playing now goes. The player holds only the next stretch of a long list, so its context ends here
     * too ([BoundedContexts.ended]): the rest would otherwise come in as the music plays on.
     */
    private suspend fun clearUpcomingWithUndo(): Boolean {
        if (party.controlsLocked) return false
        val requested = fingerprint() ?: return false
        if (!settle()) return false
        val before = fingerprint() ?: return false
        if (!sameRoute(requested, before) || party.controlsLocked) return false
        val raw = before.player
        val from = before.currentIndex + 1
        if (from >= before.items.size) return false
        val oldPosition = positionOf(raw)
        invalidate()
        bounded.topUpJob?.cancel()
        bounded.topUpJob = null
        val settled = CompletableDeferred<Unit>()
        mutationSettled = settled
        bounded.ended = true
        try {
            raw.removeMediaItems(from, before.items.size)
        } catch (error: Exception) {
            mutationSettled = null
            bounded.ended = before.contextEnded
            throw error
        }
        return finishRemoval(before, raw, oldPosition, removedCurrent = false, settled) { context.getString(R.string.playback_queue_cleared) }
    }

    /**
     * The removal is done: once its events have arrived and the queue has settled (a bounded top-up included), the undo is offered
     * for [UNDO_WINDOW_MS], unless something else changed the queue meanwhile. True either way: the removal itself happened.
     */
    private suspend fun finishRemoval(
        before: Fingerprint,
        raw: ExoPlayer,
        oldPosition: Long,
        removedCurrent: Boolean,
        settled: CompletableDeferred<Unit>,
        message: () -> String,
    ): Boolean {
        party.onLocalIntent()
        saveQueueNow(raw)
        val synchronousAfter = fingerprint() ?: return true
        val settlingRevision = invalidationRevision
        bounded.topUpJob?.join()
        val arrived = withTimeoutOrNull(EVENTS_TIMEOUT_MS) { settled.await(); true } ?: false
        if (mutationSettled === settled) mutationSettled = null
        if (!arrived) return true
        delay(1L)
        val after = fingerprint() ?: return true
        if (invalidationRevision != settlingRevision ||
            after != synchronousAfter.copy(items = after.items, window = after.window, edits = after.edits) ||
            after.edits.contextGeneration != synchronousAfter.edits.contextGeneration ||
            !isSubsequence(synchronousAfter.items, after.items)
        ) return true
        val token = UUID.randomUUID().toString()
        val offered = Edit(token, before, oldPosition, removedCurrent, after, clock() + UNDO_WINDOW_MS)
        edit = offered
        runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice(token, message())
        expiryJob = scope.launch {
            while (edit === offered) {
                delay(minOf(100L, (offered.expiresAt - clock()).coerceAtLeast(1L)))
                checkValidity()
            }
        }
        return true
    }

    /** Puts back what the undo named by [args] removed. */
    private suspend fun undo(args: Bundle): Boolean {
        checkValidity()
        val offered = edit ?: return false
        if (args.getString(SessionCommands.EXTRA_QUEUE_UNDO_TOKEN) != offered.token) return false
        if (!settle()) return false
        checkValidity()
        if (edit !== offered) return false
        val raw = player() ?: return false
        val before = offered.before
        val restoredWindow = before.window?.let { QueueWindow.restore(it) }
        val reinsertOnly = !offered.removedCurrent && isSubsequence(offered.after.items, before.items)
        val position = if (offered.removedCurrent) offered.positionMs else positionOf(raw)
        invalidate() // Consumed before any callback: putting rows back is never itself undoable.
        bounded.topUpJob?.cancel()
        bounded.topUpJob = null
        bounded.window = restoredWindow
        bounded.ended = before.contextEnded
        bounded.editState = before.edits
        val batch = RestoreBatch(raw, before.items, before.currentIndex)
        restoreBatch = batch
        try {
            if (reinsertOnly) {
                var index = 0
                while (index < before.items.size) {
                    if (index < raw.mediaItemCount && raw.getMediaItemAt(index) === before.items[index]) {
                        index++
                    } else {
                        val start = index
                        val nextHeld = if (index < raw.mediaItemCount) raw.getMediaItemAt(index) else null
                        while (index < before.items.size && before.items[index] !== nextHeld) index++
                        raw.addMediaItems(start, before.items.subList(start, index))
                    }
                }
            } else {
                // Never the session player's indexed seek: that would be a jump, not putting the queue back.
                raw.setMediaItems(before.items, before.currentIndex, position)
                raw.prepare()
                raw.playWhenReady = !remote.active && before.playWhenReady
            }
            // The guard holds through the batch of events these edits queue, not only through the calls.
            batch.applying = false
            val arrived = withTimeoutOrNull(EVENTS_TIMEOUT_MS) { batch.settled.await(); true } ?: false
            if (!arrived) return false
            if (!batch.matches(raw) || player() !== raw) return false
            saveQueueNow(raw)
            party.onLocalIntent()
            return true
        } finally {
            if (restoreBatch === batch) restoreBatch = null
        }
    }

    /**
     * The row [args] names, by its ids, when it is still where the page saw it (or the only one with those ids). Null when it moved
     * or is gone.
     */
    private fun findRow(player: androidx.media3.common.Player, args: Bundle): Int? {
        val requestedIndex = args.getInt(SessionCommands.EXTRA_QUEUE_MOVE_INDEX, -1)
        val entryId = args.getString(SessionCommands.EXTRA_QUEUE_MOVE_ENTRY)
        val mediaId = args.getString(SessionCommands.EXTRA_QUEUE_MOVE_MEDIA)
        val candidates = (0 until player.mediaItemCount).filter { index ->
            val candidate = player.getMediaItemAt(index)
            candidate.mediaId == mediaId && candidate.queueEntryId == entryId
        }
        return if (entryId != null) {
            candidates.singleOrNull() ?: candidates.firstOrNull { it == requestedIndex }
        } else {
            candidates.firstOrNull { it == requestedIndex }
        }
    }

    /**
     * A history row tapped on the queue page plays again at the playhead, later history staying history. Refused in a party and
     * for a bounded context's own rows (its cursor follows the context's order): the page then seeks to the row instead.
     */
    private suspend fun replayFromHistory(args: Bundle): Boolean {
        if (party.controlsLocked || party.inParty) return false
        val before = sessionPlayer() ?: return false
        val originalIndex = findRow(before, args) ?: return false
        if (originalIndex >= before.currentMediaItemIndex) return false
        val original = before.getMediaItemAt(originalIndex)
        if (bounded.active && original.queueTier == QueueTier.CONTEXT) return false
        val contextGeneration = bounded.editState.contextGeneration
        if (!settle() || party.controlsLocked || party.inParty || bounded.editState.contextGeneration != contextGeneration) return false
        val active = sessionPlayer() ?: return false
        val from = (0 until active.mediaItemCount).singleOrNull { active.getMediaItemAt(it) === original } ?: return false
        if (!active.replayFromHistory(from)) return false
        player()?.let(saveQueueNow)
        return true
    }

    /**
     * Moves an occurrence already in the queue into the user's queue: retiered in place and moved, never resolved or copied again.
     * It goes to the front of the user's queue (play next) or its end; [SessionCommands.EXTRA_QUEUE_MOVE_NEXT] says which, else the
     * swipe setting does. A bounded context's later occurrence is left out of the window so a top-up never brings it back.
     */
    private suspend fun moveToUser(args: Bundle): Boolean {
        if (party.controlsLocked) return false
        val before = sessionPlayer() ?: return false
        val originalIndex = findRow(before, args) ?: return false
        if (originalIndex == before.currentMediaItemIndex) return false
        val original = before.getMediaItemAt(originalIndex)
        val wasHistory = originalIndex < before.currentMediaItemIndex
        val contextGeneration = bounded.editState.contextGeneration
        val wasInParty = party.inParty
        if (!settle() || party.controlsLocked || party.inParty != wasInParty ||
            bounded.editState.contextGeneration != contextGeneration
        ) return false
        val active = sessionPlayer() ?: return false
        val from = (0 until active.mediaItemCount).singleOrNull { active.getMediaItemAt(it) === original } ?: return false
        if (from == active.currentMediaItemIndex || (from < active.currentMediaItemIndex) != wasHistory) return false
        val item = active.getMediaItemAt(from)
        val timeline = (0 until active.mediaItemCount).map { active.getMediaItemAt(it).toSong() }
        val isNext = if (args.containsKey(SessionCommands.EXTRA_QUEUE_MOVE_NEXT)) {
            args.getBoolean(SessionCommands.EXTRA_QUEUE_MOVE_NEXT)
        } else {
            settings[Keys.SWIPE_TO_PLAY_NEXT]
        }
        val insertion = QueueCoordinator.findUserQueueInsertionIndex(
            timeline = timeline,
            currentIndex = active.currentMediaItemIndex,
            isNext = isNext,
        )
        val target = if (from < insertion) insertion - 1 else insertion
        if (item.queueTier == QueueTier.USER_QUEUE && from == target) return false
        val window = bounded.window
        if (!wasHistory && item.queueTier == QueueTier.CONTEXT && window != null) {
            if (bounded.token == null || bounded.registry.snapshot()?.contextToken != bounded.token) return false
            val canonicalIndex = item.canonicalIndex ?: return false
            val cycleId = item.contextCycleId ?: return false
            // The canonical index names this occurrence even when the context holds the same song twice. Leaving it out of its
            // cycle stops a top-up or refresh bringing the moved row back. The last planned occurrence of the next cycle is kept
            // rather than strand the refill: then this one song can show twice.
            val excluded = window.snapshot().excludedEntries
            val lastPlannedOccurrence = cycleId > window.cycleId &&
                (0 until window.canonicalSize).none { index ->
                    index != canonicalIndex && QueueWindowEntry(index, cycleId) !in excluded
                }
            if (!lastPlannedOccurrence && !window.exclude(QueueWindowEntry(canonicalIndex, cycleId))) return false
        }
        // The session's own player, not a controller round trip: the item keeps its URI, metadata and occurrence id.
        active.replaceMediaItems(from, from + 1, listOf(QueueShuffle.withQueueMetadata(item, newTier = QueueTier.USER_QUEUE)))
        if (from != target) {
            active.moveMediaItem(from, target)
        } else {
            item.queueEntryId?.let { entryId -> publishQueueRefresh(entryId, item.mediaId, QueueTier.USER_QUEUE) }
        }
        // Retiering the first context row can leave its index as it was; it is still a deliberate edit.
        party.onLocalIntent()
        player()?.let(saveQueueNow)
        return true
    }

    companion object {
        /** How long a removal can be undone. */
        const val UNDO_WINDOW_MS = 4_500L

        /** The longest an edit waits for a transition between tracks to finish. */
        const val SETTLE_TIMEOUT_MS = 5_000L

        /** The longest an edit waits for the player to deliver its events. */
        const val EVENTS_TIMEOUT_MS = 1_000L

        /** Whether [held]'s items appear in [original] in the same order (by identity): putting rows back alone restores it. */
        internal fun isSubsequence(held: List<MediaItem>, original: List<MediaItem>): Boolean {
            var next = 0
            original.forEach { if (next < held.size && held[next] === it) next++ }
            return next == held.size
        }

        /**
         * The rows a bulk removal names, read from its four parallel arrays: media id, entry id (blank when [hasEntryIds] says
         * none) and which occurrence of that pair. Null when the arrays disagree in size or hold an invalid row.
         */
        internal fun queueEntryIdentities(
            mediaIds: List<String>,
            entryIds: List<String>,
            hasEntryIds: BooleanArray,
            occurrences: IntArray,
        ): List<QueueEntryIdentity>? {
            if (mediaIds.isEmpty() || mediaIds.size != entryIds.size ||
                mediaIds.size != hasEntryIds.size || mediaIds.size != occurrences.size
            ) return null
            if (mediaIds.indices.any {
                    mediaIds[it].isBlank() || occurrences[it] < 0 ||
                        (hasEntryIds[it] && entryIds[it].isEmpty()) ||
                        (!hasEntryIds[it] && entryIds[it].isNotEmpty())
                }
            ) return null
            return mediaIds.indices.map { index ->
                QueueEntryIdentity(mediaIds[index], entryIds[index].takeIf { hasEntryIds[index] }, occurrences[index])
            }
        }
    }
}
