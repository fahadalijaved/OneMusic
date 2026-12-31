package com.fahadali.onemusic.engine.stats

import androidx.media3.common.C
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.toSong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Listening history's side in the playback service: the service's shared progress tick ([PlaybackEvent.Tick], every
 * five seconds while sound comes out) feeds the [recorder]; a pause, a stop or another track closes the step. The recorder and the
 * store run on [worker], off the main thread; only reading the player happens here.
 */
class ListeningFeature(
    private val recorder: ListeningRecorder,
    private val worker: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : ServiceFeature {

    private var job: Job? = null

    override fun onAttach(host: ServiceHost) {
        job = host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    PlaybackEvent.Tick -> {
                        val deck = host.player
                        val item = deck.currentMediaItem ?: return@collect
                        if (!deck.isPlaying) return@collect
                        val song = item.toSong()
                        // Files on the phone and YouTube Music tracks; an item that is neither has nothing to be kept under.
                        if (song.localUri == null && !song.isOnline()) return@collect
                        val duration = deck.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
                        launch(worker) { recorder.onSample(song, duration) }
                    }
                    is PlaybackEvent.PlayingChanged -> if (!event.playing) launch(worker) { recorder.onStopped() }
                    is PlaybackEvent.TrackChanged, PlaybackEvent.QueueEnded -> launch(worker) { recorder.onStopped() }
                    PlaybackEvent.QueueChanged -> Unit
                }
            }
        }
    }

    override fun onDetach() {
        job?.cancel()
        job = null
        recorder.onStopped()
    }
}
