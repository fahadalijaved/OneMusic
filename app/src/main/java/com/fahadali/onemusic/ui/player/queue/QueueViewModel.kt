package com.fahadali.onemusic.ui.player.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.engine.model.QueueEntryIdentity
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The queue page's rows and what can be done with them. The rows come from the shared playback connection ([PlaybackClient]), which the
 * page holds while it is started; every change goes to the playback service ([PlaybackActions]), and the rows follow the player.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class QueueViewModel(
    private val client: PlaybackClient,
    private val actions: PlaybackActions,
    private val settings: SettingsStore,
    runtime: RuntimeState,
    /** Offline, the YouTube Music songs that still play (downloaded or whole in the song cache); online, null. */
    offlineReady: Flow<Set<String>?> = flowOf(null),
) : ViewModel() {

    /** "Show played songs" (the queue's history above the current song). */
    val showHistory: StateFlow<Boolean> get() = settings.flow(Keys.SHOW_QUEUE_HISTORY)

    val page: StateFlow<QueuePage> = combine(client.snapshot, settings.flow(Keys.SHOW_QUEUE_HISTORY), offlineReady.distinctUntilChanged()) { snapshot, history, ready ->
        QueuePage.from(snapshot, history, unavailable = { song -> ready != null && song.isOnline() && song.videoId !in ready })
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, QueuePage.from(client.snapshot.value, settings[Keys.SHOW_QUEUE_HISTORY]))

    private val picks = MutableStateFlow<Set<String>?>(null)

    /** The rows picked while the queue is being edited, by their keys; null: it is not. Kept through turning and folding the phone. */
    val picked: StateFlow<Set<String>?> get() = picks

    /** Editing begins, with [track] picked. */
    fun edit(track: QueueTrack? = null) {
        if (picks.value == null) picks.value = setOfNotNull(track?.key)
    }

    /** The same with the row of this [key]. */
    fun edit(key: String) {
        if (picks.value == null) picks.value = setOf(key)
    }

    fun pick(track: QueueTrack) {
        val now = picks.value ?: return
        picks.value = if (track.key in now) now - track.key else now + track.key
    }

    fun pickAll(all: Boolean) {
        if (picks.value != null) picks.value = if (all) page.value.tracks.rows.mapTo(HashSet()) { it.key } else emptySet()
    }

    fun endEditing() {
        picks.value = null
    }

    /** The picked rows that are still there, in the order they play. The song playing now is none of them. */
    fun pickedTracks(page: QueuePage = this.page.value): List<QueueTrack> = picks.value.orEmpty().let { keys -> page.tracks.rows.filter { it.key in keys } }

    /** Takes the picked rows out, with one undo for them all. */
    fun removePicked() {
        val queue = client.snapshot.value.queue
        val entries = pickedTracks().mapNotNull { track ->
            val at = track.timelineIndex
            val song = queue.getOrNull(at)?.takeIf { it.videoId == track.song.videoId && it.queueEntryId == track.song.queueEntryId } ?: return@mapNotNull null
            QueueEntryIdentity(song.videoId, song.queueEntryId, (0 until at).count { queue[it].videoId == song.videoId && queue[it].queueEntryId == song.queueEntryId })
        }
        launch { actions.removeEntriesWithUndo(entries) }
    }

    /** The latest removal the page can undo, or null once it cannot. */
    val undoNotice: StateFlow<QueueUndoNotice?> = runtime.flow(PlaybackRuntime.QUEUE_UNDO_NOTICE)

    /** The playhead, for the time left (ticks only while something collects it). */
    val position: StateFlow<PositionReading> get() = client.position

    /** The app's shuffle is on. */
    val shuffle: Boolean get() = client.snapshot.value.shuffle

    /** A row was tapped: a later one plays now (the rows before it are passed over), a history row plays again. */
    fun play(row: QueueItem.Row) = launch {
        val track = row.track
        when (row.place) {
            RowPlace.NOW -> Unit
            RowPlace.HISTORY -> if (!actions.replayFromHistory(track.timelineIndex, track.song)) actions.playQueueRow(track.timelineIndex, start = true)
            else -> actions.playQueueRow(track.timelineIndex, start = true)
        }
    }

    /** A row was swiped away; the service then offers an undo ([undoNotice]). */
    fun remove(track: QueueTrack) = launch { actions.removeWithUndo(track.timelineIndex, track.song) }

    /** A row was swiped into the user's queue (Play next or the end of it, as the swipe setting says). */
    fun moveToUserQueue(track: QueueTrack) = launch { actions.moveToUserQueue(track.timelineIndex, track.song) }

    /**
     * A row's Play next ([next]) or Add to queue. A song still to come moves: this very row, though it be queued twice, and never as a
     * second copy. The one playing now, or one played before, is queued to play again. False when nothing could be done.
     */
    suspend fun enqueue(row: QueueItem.Row, next: Boolean): Boolean {
        val song = row.track.song
        if (row.place.draggable) return actions.moveToUserQueue(row.track.timelineIndex, song, next)
        // An entry of its own: a list tells its rows apart by it.
        return actions.addToQueue(song.copy(queueEntryId = null), next) != QueueAddResult.FAILED
    }

    /** A dragged row was dropped: it moves from timeline index [from] to [to]. */
    fun move(from: Int, to: Int) = launch { actions.moveQueueRow(from, to) }

    fun undo(token: String) = launch { actions.undo(token) }

    /** Clears the user's queue (Play next / Add to queue), with an undo. */
    fun clearUserQueue() = launch { actions.clearUserQueueWithUndo() }

    /** Removes everything after the current song, with an undo. The current song plays on. */
    fun clearUpcoming() = launch { actions.clearUpcomingWithUndo() }

    fun setShowHistory(on: Boolean) {
        settings[Keys.SHOW_QUEUE_HISTORY] = on
    }

    fun toggleShuffle() = launch { actions.toggleShuffle() }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val graph = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!.graph
                QueueViewModel(
                    graph.playbackClient, graph.playbackActions, graph.settings, graph.runtime,
                    offlineReady = graph.runtime.network.map { it == NetworkState.OFFLINE }.distinctUntilChanged().flatMapLatest { offline ->
                        if (offline) graph.offlineReady.readyIds else flowOf(null)
                    },
                )
            }
        }
    }
}
