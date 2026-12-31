package com.fahadali.onemusic.engine.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.BoundedContextPersistence
import com.fahadali.onemusic.engine.playback.queue.BoundedContextPlan
import com.fahadali.onemusic.engine.playback.queue.BoundedContextRequests
import com.fahadali.onemusic.engine.playback.queue.BoundedQueueEditState
import com.fahadali.onemusic.engine.playback.queue.BoundedQueueEdits
import com.fahadali.onemusic.engine.playback.queue.BoundedQueuePlanner
import com.fahadali.onemusic.engine.playback.queue.ContextRegistry
import com.fahadali.onemusic.engine.playback.queue.ContinuationPage
import com.fahadali.onemusic.engine.playback.queue.ContinuationResultStatus
import com.fahadali.onemusic.engine.playback.queue.LOW_WATER
import com.fahadali.onemusic.engine.playback.queue.LastPlayed
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.playback.queue.QueueWindow
import com.fahadali.onemusic.engine.playback.queue.QueueWindowEntry
import com.fahadali.onemusic.engine.playback.queue.contextCycleId
import com.fahadali.onemusic.engine.playback.queue.contextEntryKey
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.random.Random

/**
 * The service's bounded context: an album, playlist or list too long to hand to the player whole. The whole list stays in a
 * [ContextRegistry] (growing as continuation pages arrive) and its logical order and cursor in a [QueueWindow]; the player holds only
 * the recent history, the current track and the next stretch of it, topped up as playback moves on.
 *
 * Everything here runs on the main thread and edits the deck directly, never through the session's player: these are the service's
 * own corrections, not the listener's actions, so they must not count as user intent.
 *
 * In a party the phone the list was started on goes on topping it up for everybody, until another song or list takes its place.
 */
internal class BoundedContexts(
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer?,
    private val party: PartyGate,
    private val remote: RemoteOutput,
    private val transition: TransitionState,
    /** Where more of a context comes from; null while no source has continuations (local lists come whole). */
    private val continuation: ContinuationSource?,
    /** Whether a queue undo is putting the queue back right now: its events must not move the cursor or top the queue up. */
    private val isUndoRestoring: (ExoPlayer) -> Boolean,
    /** Shuffle changed through a bounded context: the session's buttons follow. */
    private val onShuffleChanged: () -> Unit,
) {

    val registry = ContextRegistry { snapshot ->
        scope.launch {
            val window = window ?: return@launch
            if (snapshot.contextToken != token) return@launch
            window.extendTo(snapshot.songs.size)
            request?.let { BoundedContextRequests.publish(it, snapshot) }
            player()?.let { saveSnapshot(it) }
            scheduleTopUp()
        }
    }

    /** The context's logical order and cursor; null while the queue is not a bounded context. */
    var window: QueueWindow? = null
    var token: String? = null
        private set
    var source: QueueSource? = null
        private set
    private var request: BoundedContextRequests.Request? = null
    private var canonicalJob: Job? = null
    private var continuationJob: Job? = null
    var topUpJob: Job? = null

    /**
     * The listener cleared what was still to come: nothing more of the context enters the queue. It is still the context (its rows
     * played before stay, and an undo opens it again), but the queue ends where the player's does.
     */
    var ended = false

    /** Edits waiting until no transition holds the players (coalesced; the latest wins). */
    var editState = BoundedQueueEditState()

    val active: Boolean get() = window != null

    /** The START_BOUNDED_CONTEXT command: the request handed over under [handoffToken] replaces the queue and plays. */
    fun start(handoffToken: String?) {
        val request = BoundedContextRequests.take(handoffToken) ?: return
        val result = prepare(request) ?: return
        val deck = player() ?: return
        transition.cancelVisual()
        deck.setMediaItems(result.mediaItems, result.startIndex, result.startPositionMs)
        saveSnapshot(deck)
        deck.prepare()
        deck.play()
    }

    /**
     * Registers [request] as the context and works out the first stretch of the player's queue; does not touch the player. The
     * user's own queued songs are kept after the selected one. Null when there is nothing to play or a remote speaker plays.
     */
    fun prepare(request: BoundedContextRequests.Request): MediaSession.MediaItemsWithStartPosition? {
        val deck = player() ?: return null
        if (remote.active) {
            request.handoffToken?.let(BoundedContextRequests::discard)
            return null
        }
        forgetSaved()
        editState = BoundedQueueEdits.invalidateContext(editState)

        val source = request.source
        val requestedSongs = request.songs.map {
            it.copy(
                queueTier = QueueTier.CONTEXT,
                playbackSource = source.title,
                playbackSourceType = source.type,
                playbackSourceId = source.id,
            )
        }
        if (requestedSongs.isEmpty()) return null

        val requestedIndex = request.startIndex.coerceIn(requestedSongs.indices)
        val selectedKey = requestedSongs[requestedIndex].contextEntryKey()
        val contextToken = "${source.type.name}:${source.id.orEmpty()}:${UUID.randomUUID()}"
        val registered = registry.register(
            contextToken = contextToken,
            sourceKey = "${source.type.name}:${source.id.orEmpty()}",
            browseId = source.id,
            songs = requestedSongs,
            continuationToken = request.continuationToken,
        )
        val selectedIndex = registered.songs.indexOfFirst { it.contextEntryKey() == selectedKey }.takeIf { it >= 0 } ?: 0
        // A fresh seed per start, so the same album shuffles differently each time it is played.
        val window = QueueWindow(registered.songs.size, shuffleSeed = Random.nextLong()).startAt(selectedIndex, request.shuffle)

        continuationJob?.cancel()
        this.window = window
        ended = false
        token = contextToken
        this.source = source
        this.request = request
        BoundedContextRequests.publish(request, registered)

        val currentIndex = deck.currentMediaItemIndex
        val upcoming = if (currentIndex in 0 until deck.mediaItemCount) {
            (currentIndex + 1 until deck.mediaItemCount).map(deck::getMediaItemAt)
        } else {
            emptyList()
        }
        val userQueue = upcoming.filter { it.queueTier == QueueTier.USER_QUEUE }.map(MediaItem::toSong)
        val plan = BoundedQueuePlanner.buildInitialPlan(
            contextSnapshot = registered,
            selectedIndex = selectedIndex,
            queueWindow = window,
            preservedUserQueue = userQueue,
            repeatAll = deck.repeatMode == Player.REPEAT_MODE_ALL,
        )

        // Off the main thread: the one step that scales with the whole list. A shuffle toggled before it lands reads the player's
        // own rows; this then replaces them.
        canonicalJob?.cancel()
        QueueShuffle.clearCanonicalContext()
        canonicalJob = scope.launch(Dispatchers.Default) {
            val canonical = canonicalItems(contextToken, registered.songs)
            if (isActive) QueueShuffle.setCanonicalContext(canonical)
        }

        val items = mediaItems(plan, window)
        startContinuationLoading(contextToken)
        return MediaSession.MediaItemsWithStartPosition(
            ImmutableList.copyOf(items),
            plan.history.size.coerceIn(items.indices),
            0L,
        )
    }

    /** Forgets the context before a queue that is not one replaces the player's. */
    fun clear() {
        forget()
        forgetSaved()
    }

    /** In a party what is saved is the listener's own queue from before it, which they get back. */
    private fun forgetSaved() {
        if (!party.inParty) BoundedContextPersistence.clearImmediately()
    }

    /** The player's queue is no longer this context's; what is saved of it stays. */
    fun forget() {
        editState = BoundedQueueEdits.invalidateContext(editState)
        request?.handoffToken?.let(BoundedContextRequests::discard)
        cancelJobs()
        registry.register(
            contextToken = "cleared:${UUID.randomUUID()}",
            sourceKey = "cleared",
            browseId = null,
            songs = emptyList(),
            continuationToken = null,
        )
        window = null
        ended = false
        token = null
        source = null
        request = null
        QueueShuffle.clearCanonicalContext()
    }

    fun cancelJobs() {
        canonicalJob?.cancel()
        canonicalJob = null
        continuationJob?.cancel()
        continuationJob = null
        topUpJob?.cancel()
        topUpJob = null
    }

    /**
     * Follows the context's continuation pages, whether or not the page that started it is still open. Dropped requests are tried
     * again ([CONTINUATION_RETRIES_MS]), then the walk is handed back to the page. With no [continuation] source there is nothing to
     * fetch, and a context that still has a token is handed back at once.
     */
    private fun startContinuationLoading(contextToken: String) {
        continuationJob?.cancel()
        val source = continuation
        if (source == null) {
            if (registry.snapshot()?.continuationToken != null) request?.handoffToken?.let(BoundedContextRequests::release)
            return
        }
        continuationJob = scope.launch {
            var failures = 0
            while (isActive && token == contextToken) {
                val claim = registry.claimContinuation(contextToken) ?: return@launch
                val page = withContext(Dispatchers.IO) { runCatching { source.more(claim.continuationToken) }.getOrNull() }
                if (page == null) {
                    registry.fail(claim)
                    if (++failures > CONTINUATION_RETRIES_MS.size) {
                        request?.handoffToken?.let(BoundedContextRequests::release)
                        return@launch
                    }
                    delay(CONTINUATION_RETRIES_MS[failures - 1])
                    continue
                }
                failures = 0
                val contextSource = this@BoundedContexts.source
                val songs = page.songs.map { song ->
                    if (contextSource == null) song else song.copy(
                        queueTier = QueueTier.CONTEXT,
                        playbackSource = contextSource.title,
                        playbackSourceType = contextSource.type,
                        playbackSourceId = contextSource.id,
                    )
                }
                val result = registry.complete(claim, ContinuationPage(songs = songs, continuationToken = page.nextToken))
                if (result.status != ContinuationResultStatus.COMPLETED) return@launch
            }
        }
    }

    /** [song]'s info was edited: rows still to come from the context have it too. */
    fun songChanged(song: Song) = registry.edit(song.videoId) {
        it.copy(title = song.title, artist = song.artist, albumName = song.albumName, thumbnailUrl = song.thumbnailUrl)
    }

    /** Tops the player's queue up from the window soon (coalesced), unless a transition or an undo holds the queue. */
    fun scheduleTopUp() {
        if (player()?.let(isUndoRestoring) == true) return
        if (window == null || token == null || ended) return
        editState = BoundedQueueEdits.requestTopUp(editState)
        if (topUpJob?.isActive == true) return
        topUpJob = scope.launch {
            if (transition.isTransitioning()) return@launch
            applyTopUp()
            editState = editState.copy(topUpPending = false)
        }
    }

    /** Appends the window's next entries the player does not hold yet, before any AutoPlay rows. */
    fun applyTopUp() {
        if (ended) return
        val deck = player() ?: return
        val window = window ?: return
        val snapshot = registry.snapshot() ?: return
        if (snapshot.contextToken != token) return
        window.extendTo(snapshot.songs.size)
        val anchor = anchor(deck) ?: window.currentCanonicalIndex ?: return
        if (window.currentCanonicalIndex != anchor) window.jumpTo(anchor)
        val now = deck.currentMediaItemIndex
        val afterCurrent = if (now in 0 until deck.mediaItemCount) {
            (now + 1 until deck.mediaItemCount).map(deck::getMediaItemAt)
        } else {
            emptyList()
        }
        val (theirs, existing) = afterCurrent.mapNotNull { entryOf(it, window) }.partition(window::isExcluded)
        // Rows a party put in its own order still have to play before more of the list is needed behind them.
        if (theirs.isNotEmpty() && theirs.size + existing.size >= LOW_WATER) return
        val repeatAll = deck.repeatMode == Player.REPEAT_MODE_ALL && BoundedQueuePlanner.canRepeat(snapshot.continuationState)
        val additions = BoundedQueuePlanner.topUpEntries(window = window, materialized = existing, repeatAll = repeatAll)
        if (additions.isEmpty()) return
        val autoplayIndex = (now + 1 until deck.mediaItemCount)
            .firstOrNull { deck.getMediaItemAt(it).queueTier == QueueTier.AUTOPLAY }
            ?: deck.mediaItemCount
        deck.addMediaItems(
            autoplayIndex,
            additions.map { entry -> mediaItem(snapshot.songs[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId) },
        )
        party.onQueueChanged()
    }

    /**
     * [rows] were put somewhere else by hand, or taken out or moved by somebody in a party, or cannot be played there: the window leaves
     * them out, so that what it adds later goes on after them and does not bring them back. Those still in the queue stay there as they
     * are, and as they play the window waits where it was.
     */
    fun letGo(rows: List<MediaItem>) {
        val window = window ?: return
        rows.forEach { row -> entryOf(row, window)?.let(window::exclude) }
    }

    /** Which occurrence in [window] a row is; null for one that is not from the context. */
    private fun entryOf(item: MediaItem, window: QueueWindow): QueueWindowEntry? {
        return QueueWindowEntry(canonicalIndexOf(item) ?: return null, item.contextCycleId ?: window.cycleId)
    }

    /** The canonical index of the context row playing now, or of the last one before it; not of a row the window let go of ([letGo]). */
    fun anchor(deck: ExoPlayer): Int? {
        for (index in deck.currentMediaItemIndex downTo 0) {
            val item = deck.getMediaItemAt(index)
            if (!isLetGo(item)) canonicalIndexOf(item)?.let { return it }
        }
        return null
    }

    private fun isLetGo(item: MediaItem): Boolean {
        val window = window ?: return false
        return entryOf(item, window)?.let(window::isExcluded) == true
    }

    /** The place of a context row in its context; null for any other. */
    private fun canonicalIndexOf(item: MediaItem): Int? = when {
        item.queueTier != QueueTier.CONTEXT -> null
        // A row somebody else in a party added is not the context's, though the same song may be in it.
        party.inParty && item.contextCycleId == null -> null
        else -> QueueShuffle.getCanonicalIndex(item)
    }

    /** A context row became current: the window's cursor moves to it. */
    fun syncCursor(deck: ExoPlayer, item: MediaItem?) {
        if (isUndoRestoring(deck)) return
        val window = window ?: return
        val canonicalIndex = canonicalIndexOf(item ?: return) ?: return
        if (isLetGo(item)) return
        val cycle = item.contextCycleId
        if (cycle != null) {
            window.commit(QueueWindowEntry(canonicalIndex, cycle))
        } else if (window.currentCanonicalIndex != canonicalIndex) {
            window.jumpTo(canonicalIndex)
        }
    }

    /**
     * Shuffle asked for while a bounded context plays: the window reorders and the player's upcoming context rows follow. False when
     * the queue is not a bounded context (the caller shuffles the plain queue).
     */
    fun toggleShuffle(): Boolean {
        val window = window ?: return false
        val target = !(editState.desiredShuffle ?: window.isShuffleEnabled)
        editState = BoundedQueueEdits.requestShuffle(editState, desiredShuffle = target)
        if (!transition.isTransitioning()) applyDeferredEdit()
        return true
    }

    /** Applies the waiting edits once, the latest of each kind; the logical order changes only here. */
    fun applyDeferredEdit() {
        val deck = player() ?: return
        val window = window ?: return
        if (transition.isTransitioning()) return
        val settlement = BoundedQueueEdits.settle(state = editState, settledGeneration = editState.contextGeneration)
        val edit = settlement.edit ?: return
        editState = settlement.state
        anchor(deck)?.let { anchor -> if (window.currentCanonicalIndex != anchor) window.jumpTo(anchor) }
        edit.desiredShuffle?.let { shuffle ->
            window.setShuffle(shuffle, shuffleSeed = Random.nextLong())
            QueueShuffle.setEnabled(shuffle)
            QueueShuffle.persistShuffle(shuffle)
            replaceUpcoming(deck, window)
        }
        if (edit.refresh) replaceUpcoming(deck, window)
        if (edit.topUp) applyTopUp()
        onShuffleChanged()
    }

    /** Replaces only the upcoming context rows, keeping history, the current row, the user's queue and AutoPlay. */
    private fun replaceUpcoming(deck: ExoPlayer, window: QueueWindow) {
        if (ended) return
        val snapshot = registry.snapshot() ?: return
        if (snapshot.contextToken != token) return
        window.extendTo(snapshot.songs.size)
        val from = deck.currentMediaItemIndex + 1
        if (from < 0) return
        val existing = (from until deck.mediaItemCount).map(deck::getMediaItemAt)
        val users = existing.filter { it.queueTier == QueueTier.USER_QUEUE }
        val autoplay = existing.filter { it.queueTier == QueueTier.AUTOPLAY }
        val existingContext = existing.filter { it.queueTier == QueueTier.CONTEXT }
            .associateBy { QueueWindowEntry(it.canonicalIndex ?: -1, it.contextCycleId ?: window.cycleId) }
        val context = BoundedQueuePlanner.physicalUpcoming(
            window = window,
            repeatAll = deck.repeatMode == Player.REPEAT_MODE_ALL && BoundedQueuePlanner.canRepeat(snapshot.continuationState),
        ).map { entry ->
            existingContext[entry] ?: mediaItem(snapshot.songs[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId)
        }
        // Rows a party put in its own order are not the window's any more, and no less in the queue for that.
        val theirs = existing.filter { row -> entryOf(row, window)?.let(window::isExcluded) == true }
            .let { if (window.isShuffleEnabled) it.shuffled() else it }
        QueueShuffle.replaceChanged(deck, from, deck.mediaItemCount, users + theirs + context + autoplay)
    }

    private fun mediaItems(plan: BoundedContextPlan, window: QueueWindow): List<MediaItem> {
        val canonical = plan.canonicalContext
        val history = plan.history.map { song ->
            mediaItem(song, canonical.indexOfFirst { it.contextEntryKey() == song.contextEntryKey() }, window.cycleId)
        }
        val current = mediaItem(plan.current, plan.currentCanonicalIndex, window.cycleId)
        val user = plan.userQueue.map { it.copy(queueEntryId = it.queueEntryId ?: UUID.randomUUID().toString()).toMediaItem() }
        val context = plan.contextUpcoming.map { entry ->
            mediaItem(canonical[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId)
        }
        val autoplay = plan.autoplay.map { it.copy(queueEntryId = it.queueEntryId ?: UUID.randomUUID().toString()).toMediaItem() }
        return history + listOf(current) + user + context + autoplay
    }

    /** A context row: a fresh entry id for this occurrence, with its place in the context and the cycle it belongs to. */
    fun mediaItem(song: Song, canonicalIndex: Int, cycleId: Long): MediaItem {
        val entry = song.copy(queueTier = QueueTier.CONTEXT, queueEntryId = "window:${UUID.randomUUID()}")
        return QueueShuffle.withQueueMetadata(
            entry.toMediaItem(),
            newEntryId = entry.queueEntryId,
            newCanonicalIndex = canonicalIndex,
            newTier = QueueTier.CONTEXT,
            newContextCycleId = cycleId,
        )
    }

    /**
     * Saves the context and the player's stretch of it, so it comes back after the process ends. One that has [ended] is not kept:
     * the plain saved queue is then all there is.
     */
    fun saveSnapshot(deck: ExoPlayer, immediately: Boolean = false) {
        if (party.inParty) return
        if (ended) {
            if (immediately) BoundedContextPersistence.clearImmediately() else BoundedContextPersistence.clear()
            return
        }
        val window = window ?: return
        val context = registry.snapshot() ?: return
        val source = source ?: return
        if (context.contextToken != token || context.songs.isEmpty()) return
        val currentIndex = safeCurrentIndex(deck.currentMediaItemIndex, deck.mediaItemCount)
        val range = LastPlayed.window(deck.mediaItemCount, currentIndex)
        if (range.isEmpty()) return
        val entries = range.map { index ->
            val item = deck.getMediaItemAt(index)
            val isContext = item.queueTier == QueueTier.CONTEXT
            BoundedContextPersistence.Entry(
                song = item.toSong(),
                canonicalIndex = if (isContext) item.canonicalIndex else null,
                cycleId = if (isContext) item.contextCycleId else null,
            )
        }
        val state = BoundedContextPersistence.State(
            context = context,
            source = source,
            window = window.snapshot(),
            entries = entries,
            currentIndex = currentIndex - range.first,
            positionMs = deck.currentPosition,
        )
        if (immediately) BoundedContextPersistence.saveImmediately(state) else BoundedContextPersistence.save(state)
    }

    /** Saves the current entry and position only (cheap, every few seconds while playing). */
    fun savePlaybackState(deck: ExoPlayer) {
        if (window == null || ended || party.inParty) return
        BoundedContextPersistence.savePlaybackState(currentEntryId = deck.currentMediaItem?.queueEntryId, positionMs = deck.currentPosition)
    }

    /**
     * Puts the saved context back into [deck] without preparing it. False when there is none or it cannot be trusted (the caller
     * then forgets it and falls back to the plain saved queue).
     */
    fun restore(deck: ExoPlayer): Boolean {
        val persisted = BoundedContextPersistence.load() ?: return false
        if (restore(deck, persisted)) return true
        BoundedContextPersistence.clearImmediately()
        return false
    }

    private fun restore(deck: ExoPlayer, persisted: BoundedContextPersistence.State): Boolean {
        val projected = BoundedContextPersistence.restoreProjection(
            persisted,
            repeatAll = deck.repeatMode == Player.REPEAT_MODE_ALL,
        ) ?: return false
        val restoredWindow = runCatching { QueueWindow.restore(projected.window) }.getOrNull() ?: return false
        if (restoredWindow.canonicalSize != projected.context.songs.size) return false
        val restoredCurrent = restoredWindow.currentCanonicalIndex ?: return false
        if (projected.currentIndex !in projected.entries.indices) return false
        val restoredContext = runCatching { registry.restore(projected.context) }.getOrNull() ?: return false
        if (restoredContext.songs.isEmpty()) return false

        val contextToken = restoredContext.contextToken
        QueueShuffle.setCanonicalContext(canonicalItems(contextToken, restoredContext.songs))
        val items = projected.entries.map { entry ->
            val canonicalIndex = entry.canonicalIndex
            if (canonicalIndex == null) {
                entry.song.toMediaItem()
            } else {
                mediaItem(entry.song.copy(queueTier = QueueTier.CONTEXT), canonicalIndex, entry.cycleId ?: restoredWindow.cycleId)
            }
        }
        window = restoredWindow
        ended = false
        token = contextToken
        source = persisted.source
        request = BoundedContextRequests.restore(
            BoundedContextRequests.Request(
                songs = restoredContext.songs,
                startIndex = restoredCurrent,
                source = persisted.source,
                continuationToken = restoredContext.continuationToken,
                shuffle = restoredWindow.isShuffleEnabled,
            ),
        )
        editState = BoundedQueueEdits.invalidateContext(editState)
        deck.setMediaItems(items, projected.currentIndex, projected.positionMs)
        startContinuationLoading(contextToken)
        return true
    }

    private fun canonicalItems(contextToken: String, songs: List<Song>): List<MediaItem> = songs.mapIndexed { index, song ->
        val canonical = song.copy(queueEntryId = "context:$contextToken:$index")
        QueueShuffle.withQueueMetadata(
            canonical.toMediaItem(),
            newEntryId = canonical.queueEntryId,
            newCanonicalIndex = index,
            newTier = QueueTier.CONTEXT,
        )
    }

    companion object {
        /** Waits before trying a failed continuation page again; after the last, the page that started the context takes over. */
        val CONTINUATION_RETRIES_MS = longArrayOf(2_000L, 5_000L, 15_000L)
    }
}
