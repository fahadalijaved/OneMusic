package com.fahadali.onemusic.ui.spotify

import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PositionReading
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A Connect item is display data only. Never put a Spotify URI in the local playback queue. */
internal data class ConnectPlayer(
    val paired: Boolean = false,
    val active: Boolean = false,
    val playing: Boolean = false,
    val title: String = "",
    val uri: String = "",
    val artist: String = "",
    val cover: String? = null,
    val position: PositionReading = PositionReading(),
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val upcoming: List<ConnectEntry> = emptyList(),
    val match: Song? = null,
) {
    // A metadata-only identity gives providers such as LRCLIB a fallback without a YouTube ID.
    fun lyricsSong() = match ?: Song(uri.ifBlank { "spotify:$title:$artist" }, title, artist, cover)
}

internal data class ConnectEntry(val title: String, val artist: String, val cover: String?)

/** Main-thread handoff between the optional receiver and the two player surfaces. */
internal object PlayerSources {
    enum class Command { PLAY, PAUSE, NEXT, PREVIOUS, SEEK, SHUFFLE, REPEAT }
    private var send: ((Command, Long) -> Unit)? = null
    private var receiver: ConnectPlayer? = null
    // Independent of the selected source. A discoverable receiver may still be idle.
    private val status = MutableStateFlow<String?>(null)
    val receiverStatus = status.asStateFlow()
    fun reportReceiver(label: String) { status.value = label }
    private val visible = MutableStateFlow<ConnectPlayer?>(null)
    val spotify = visible.asStateFlow()

    /** Take over on a new playback edge. A pause keeps the track and controls on screen. */
    fun receive(player: ConnectPlayer, control: (Command, Long) -> Unit) {
        val previous = receiver
        val current = player.takeIf { it.active && (it.title.isNotBlank() || it.uri.isNotBlank()) }
        receiver = current
        send = control
        if (current == null || visible.value != null || current.playing && previous?.playing != true) {
            visible.value = current
        }
    }

    fun disconnect() {
        status.value = null
        visible.value = null
        receiver = null
        send = null
    }

    fun youtube() {
        if (visible.value?.playing == true) send?.invoke(Command.PAUSE, 0)
        visible.value = null
    }

    fun selectSpotify(): Boolean {
        visible.value = receiver ?: return false
        return true
    }

    /** Return false only when the local player owns the controls. */
    fun command(command: Command, ms: Long = 0): Boolean {
        if (visible.value == null) return false
        send?.invoke(command, ms)
        return true
    }

    fun playPause() = command(if (visible.value?.playing == true) Command.PAUSE else Command.PLAY)
}
