package com.fahadali.onemusic.ui.player.now

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.engine.playback.SleepTimer
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.PlayerScrub
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import com.fahadali.onemusic.ui.spotify.PlayerSources
import com.fahadali.onemusic.ui.spotify.PlayerSources.Command
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Now Playing's state and actions. The state comes from the shared playback connection ([PlaybackClient]), which the screen holds
 * while it is started; the sleep timer and play speed are the app's ([SleepTimer], [Keys.PLAY_SPEED]).
 */
class NowPlayingViewModel(
    private val client: PlaybackClient,
    private val actions: PlaybackActions,
    val sleepTimer: SleepTimer,
    private val settings: SettingsStore,
) : ViewModel() {

    val state: StateFlow<NowPlayingState> = combine(client.snapshot, PlayerSources.spotify, NowPlayingState::from)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, NowPlayingState.from(client.snapshot.value, PlayerSources.spotify.value))

    /** Only the matched library song can receive favourite and playlist actions. */
    val actionSong = combine(client.snapshot, PlayerSources.spotify) { local, track ->
        if (track == null) local.current else track.match
    }.distinctUntilChanged()

    /**
     * The current song's stream status (the service's, about four a second at most while it changes); [StreamStatus.NONE] while
     * the last one the service sent is about another song.
     */
    val stream: Flow<StreamStatus> = combine(client.streamStatus, client.snapshot, PlayerSources.spotify) { status, snapshot, track ->
        val current = snapshot.current
        if (track == null && current != null && status.mediaId == current.videoId) status else StreamStatus.NONE
    }.distinctUntilChanged()

    /** The playhead (ticks only while something collects it). */
    val position: StateFlow<PositionReading> = combine(client.position, PlayerSources.spotify) { local, track ->
        track?.position ?: local
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), PlayerSources.spotify.value?.position ?: client.position.value)

    /** The seek bar's drag and the wait for a released seek; kept here so a fold or rotation mid-drag keeps it. */
    val scrub = PlayerScrub()

    /** Fade the music out over the last half minute of a timer. */
    val fadeOut: StateFlow<Boolean> get() = settings.flow(Keys.SLEEP_TIMER_FADE_OUT)

    /** The stored play speed (the slider's value). */
    val speed: StateFlow<Float> get() = settings.flow(Keys.PLAY_SPEED)

    fun playPause() = launch { if (!PlayerSources.playPause()) actions.playPause() }
    fun next() = launch { if (!PlayerSources.command(Command.NEXT)) actions.skipNext() }
    fun previous() = launch { if (!PlayerSources.command(Command.PREVIOUS)) actions.skipPrevious() }

    /** Goes to row [index] of the queue, as a tap on it there does. */
    fun playRow(index: Int) = launch { actions.playQueueRow(index, start = false) }
    fun seekTo(positionMs: Long) = launch { if (!PlayerSources.command(Command.SEEK, positionMs)) actions.seekTo(positionMs) }
    fun toggleShuffle() = launch { if (!PlayerSources.command(Command.SHUFFLE)) actions.toggleShuffle() }
    fun cycleRepeat() = launch { if (!PlayerSources.command(Command.REPEAT)) actions.cycleRepeat() }

    fun setSpeed(speed: Float) = actions.setSpeed(speed)

    fun setFadeOut(on: Boolean) {
        settings[Keys.SLEEP_TIMER_FADE_OUT] = on
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val graph = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!.graph
                NowPlayingViewModel(graph.playbackClient, graph.playbackActions, graph.sleepTimer, graph.settings)
            }
        }
    }
}
