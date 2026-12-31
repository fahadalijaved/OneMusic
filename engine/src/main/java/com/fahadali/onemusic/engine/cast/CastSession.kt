package com.fahadali.onemusic.engine.cast

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the music sounds. */
sealed interface CastState {
    /** The TV or speaker it is about; null for this phone. */
    val device: CastDevice?

    data object Phone : CastState {
        override val device: CastDevice? = null
    }

    /** The phone plays on until the TV is ready. */
    data class Connecting(override val device: CastDevice) : CastState

    /** On the TV. [waiting]: it is fetching the song, or this phone is looking for it again after the network dropped out. */
    data class There(override val device: CastDevice, val waiting: Boolean) : CastState
}

/** What the listener hears about it in passing. */
sealed interface CastNotice {
    /** It did not answer, or would not start. */
    data class NotReached(val device: CastDevice) : CastNotice

    /** It was there, and is not found any more; the music waits on the phone. */
    data class Lost(val device: CastDevice) : CastNotice

    /** Somebody closed the player there, or plays something else; the music waits on the phone. */
    data class Taken(val device: CastDevice) : CastNotice

    /** It has no way to play this song, which is passed over. */
    data class CannotPlay(val title: String, val device: CastDevice) : CastNotice

    /** Song after song it could not play; the music waits on the phone. */
    data class PlaysNone(val device: CastDevice) : CastNotice
}

/**
 * Playing on a TV or speaker on the same Wi-Fi: what the screens show and ask for. The playback service does it ([CastSync]). One for the
 * whole app.
 */
class CastSession(private val finder: CastFinder) {

    private val _state = MutableStateFlow<CastState>(CastState.Phone)
    val state: StateFlow<CastState> = _state.asStateFlow()

    /** Whether songs sound on a TV now, not on this phone. */
    val away: Boolean get() = _state.value is CastState.There

    /** The TV's volume, from 0 to 1; null on the phone, and for a TV whose volume cannot be set from here. */
    private val _volume = MutableStateFlow<Float?>(null)
    val volume: StateFlow<Float?> = _volume.asStateFlow()

    private val _notices = MutableSharedFlow<CastNotice>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val notices: SharedFlow<CastNotice> = _notices.asSharedFlow()

    /** The TV asked for; null for this phone. Each wish is its own, so the same TV can be asked for again. */
    internal class Wish(val device: CastDevice)

    internal val wish = MutableStateFlow<Wish?>(null)
    internal var onVolume: ((Float) -> Unit)? = null

    /** The TVs and speakers there are, for as long as this is collected: looking for them costs the battery. */
    fun devices(): Flow<List<CastDevice>> = finder.devices()

    /** Plays on [device] from here on. */
    fun playOn(device: CastDevice) {
        if (wish.value?.device?.id != device.id) wish.value = Wish(device)
    }

    /** Brings the music back to this phone, at the place it has come to. */
    fun playHere() {
        wish.value = null
    }

    fun setVolume(level: Float) {
        if (_volume.value == null) return
        val to = level.coerceIn(0f, 1f)
        _volume.value = to
        onVolume?.invoke(to)
    }

    /** One press of a volume key. */
    fun stepVolume(direction: Int) {
        setVolume((_volume.value ?: return) + direction * STEP)
    }

    // The service's side: how it stands.

    fun show(state: CastState) {
        _state.value = state
    }

    fun showVolume(level: Float?) {
        _volume.value = level
    }

    fun tell(notice: CastNotice) {
        _notices.tryEmit(notice)
    }

    private companion object {
        const val STEP = 0.05f
    }
}
