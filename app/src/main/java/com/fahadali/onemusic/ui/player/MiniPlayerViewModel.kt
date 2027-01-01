package com.fahadali.onemusic.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.graph
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The mini player's state and buttons, for the screen that hosts it (one per Activity). The state comes from the shared playback
 * connection ([PlaybackClient]); the host holds that connection while it is started.
 */
class MiniPlayerViewModel(private val client: PlaybackClient, private val actions: PlaybackActions) : ViewModel() {

    val state: StateFlow<MiniPlayerState> = client.snapshot
        .map(MiniPlayerState::from)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, MiniPlayerState.from(client.snapshot.value))

    /** The playhead, for the progress line. It ticks only while something collects it. */
    val position: StateFlow<PositionReading> get() = client.position

    fun playPause() {
        viewModelScope.launch { actions.playPause() }
    }

    fun next() {
        viewModelScope.launch { actions.skipNext() }
    }

    fun previous() {
        viewModelScope.launch { actions.skipPrevious() }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val graph = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!.graph
                MiniPlayerViewModel(graph.playbackClient, graph.playbackActions)
            }
        }
    }
}
