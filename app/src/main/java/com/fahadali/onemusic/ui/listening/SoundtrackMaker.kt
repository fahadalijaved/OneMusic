package com.fahadali.onemusic.ui.listening

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.AppGraph
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.soundtrack.Mix
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.graph
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Makes the mix of a tapped card and plays it. It outlives the page's view: the phone may be folded or turned while a mix is in the making.
 * Leaving the page calls it off.
 */
internal class SoundtrackMaker(private val graph: AppGraph) : ViewModel() {
    /** What came of a tap: the [mix] called [name], and whether it [plays]. */
    class Made(val card: SoundtrackCard, val name: String, val mix: Mix, val plays: Boolean)

    private val _making = MutableStateFlow<SoundtrackCard?>(null)

    /** The card whose mix is being made. */
    val making: StateFlow<SoundtrackCard?> = _making.asStateFlow()

    private val ended = Channel<Made>(Channel.BUFFERED)

    /** Each told once, to whoever is there to show it. */
    val made: Flow<Made> = ended.receiveAsFlow()

    private var work: Job? = null

    /** Tapped while another one is made, that one is let go. */
    fun make(card: SoundtrackCard, mood: Mood, name: String) {
        val kind = card.soundtrack ?: return
        if (_making.value == card) return
        work?.cancel()
        _making.value = card
        work = viewModelScope.launch {
            val mix = graph.soundtracks.of(kind, mood)
            val plays = mix.songs.isNotEmpty() &&
                graph.playbackActions.playContext(mix.songs, 0, QueueSource(name, PlaybackSourceType.EXPLORE), shuffle = false)
            _making.value = null
            ended.send(Made(card, name, mix, plays))
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { SoundtrackMaker(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!.graph) }
        }
    }
}
