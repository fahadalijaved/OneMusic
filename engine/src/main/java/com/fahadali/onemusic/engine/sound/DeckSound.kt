package com.fahadali.onemusic.engine.sound

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.fahadali.onemusic.engine.runtime.RuntimeKey
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the Sound page and the output sheet change for as long as the app runs, and nothing stores. */
object SoundRuntime {

    /** How much quieter the voice is, 0 to [SoundSettings.STEPS]: singing along lasts an evening, not for good. */
    val QUIET_VOICE = RuntimeKey("quiet_voice", 0)

    /** Where the listener sent the music, or null for wherever the phone plays it. */
    val OUTPUT = RuntimeKey<AudioDeviceInfo?>("audio_output", null)
}

/**
 * The listener's sound on every player of the service (two, during a crossfade): each gets a [SoundProcessor] from [processor] when it
 * is built and is then followed ([follow]), so the settings, the songs' loudness and the chosen output are the same on both.
 */
@OptIn(UnstableApi::class)
class DeckSound(
    private val settings: SettingsStore,
    private val runtime: RuntimeState,
    private val loudness: SongLoudness?,
    /** What the stream itself says of a song's loudness (dB over the common one), or null. */
    private val stated: (String) -> Double? = { null },
) {
    private class Deck(val player: ExoPlayer, val processor: SoundProcessor)

    private val decks = mutableListOf<Deck>()
    private var now = SoundSettings.read(settings, runtime[SoundRuntime.QUIET_VOICE])

    fun processor() = SoundProcessor().also { it.settings = now }

    /** The playing deck's outro and whatever the paused deck has buffered of its intro. */
    internal fun measureMix(enabled: Boolean) {
        for (deck in decks) {
            val processor = deck.processor
            if (!enabled) processor.mixLevel = null
            else if (processor.mixLevel == null) processor.mixLevel = MixLevel()
        }
    }

    internal fun mixDb(player: ExoPlayer): Double? =
        decks.firstOrNull { it.player === player }?.processor?.mixLevel?.db?.takeIf { it.isFinite() }

    /** [player] plays through [processor]. */
    fun follow(player: ExoPlayer, processor: SoundProcessor) {
        decks += Deck(player, processor)
        runtime[SoundRuntime.OUTPUT]?.let(player::setPreferredAudioDevice)
        player.addListener(object : Player.Listener {
            private var playing: String? = player.currentMediaItem?.mediaId

            /** How long [playing] is, once known. */
            private var length = 0L

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val ended = playing
                playing = mediaItem?.mediaId
                val ranOn = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                // Left before its end (a skip, or a crossfade emptying this player): it counts once most of it was heard.
                val heard = if (ranOn) processor.takeMeasured() else processor.leaveSong()?.takeIf { length > 0 && it.seconds * 1_000L >= length * MOST_OF_IT }
                length = player.duration.coerceAtLeast(0)
                if (heard != null && ended != null && loudness?.knows(ended) == false) loudness.heard(ended, heard.lufs)
                level(player, processor)
            }

            override fun onTracksChanged(tracks: Tracks) {
                val id = player.currentMediaItem?.mediaId ?: return
                SongLoudness.tagged(tracks)?.let { loudness?.keep(id, it) }
                level(player, processor)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) length = player.duration.coerceAtLeast(0)
                level(player, processor)
            }

            override fun onRepeatModeChanged(repeatMode: Int) = level(player, processor)

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (player.currentMediaItem?.mediaId == playing) length = player.duration.coerceAtLeast(0)
                level(player, processor)
            }
        })
        level(player, processor)
    }

    /**
     * A chosen output that is taken away (earbuds back in their case) is no longer chosen, and neither is any once another is connected:
     * the phone decides again, which sends the music to what was just put on.
     */
    private val outputs = object : AudioDeviceCallback() {
        private var told = false

        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            // The first report is everything there already is.
            val connected = told && addedDevices.any { it.isSink }
            told = true
            if (connected) runtime[SoundRuntime.OUTPUT] = null
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val chosen = runtime[SoundRuntime.OUTPUT] ?: return
            if (removedDevices.any { it.id == chosen.id }) runtime[SoundRuntime.OUTPUT] = null
        }
    }
    private var audio: AudioManager? = null

    fun start(scope: CoroutineScope, audioManager: AudioManager?) {
        audio = audioManager?.also { it.registerAudioDeviceCallback(outputs, null) }
        scope.launch {
            SoundSettings.flow(settings, runtime.flow(SoundRuntime.QUIET_VOICE)).collect { sound ->
                now = sound
                decks.forEach { it.processor.settings = sound }
            }
        }
        scope.launch {
            runtime.flow(SoundRuntime.OUTPUT).collect { device -> decks.forEach { it.player.setPreferredAudioDevice(device) } }
        }
    }

    fun release() {
        audio?.unregisterAudioDeviceCallback(outputs)
        audio = null
        decks.clear()
    }

    private fun level(player: ExoPlayer, processor: SoundProcessor) {
        processor.songGainDb = gainOf(player.currentMediaItem)
        val next = if (player.repeatMode == Player.REPEAT_MODE_ONE) C.INDEX_UNSET else player.nextMediaItemIndex
        processor.upcomingGainDb =
            if (next != C.INDEX_UNSET && next < player.mediaItemCount) gainOf(player.getMediaItemAt(next)) else processor.songGainDb
    }

    private fun gainOf(item: MediaItem?): Float {
        val id = item?.mediaId ?: return 0f
        val store = loudness ?: return 0f
        stated(id)?.let { store.keep(id, it.toFloat()) }
        return store.gainDb(id)
    }

    private companion object {
        /** The share of a song that says how loud it is. */
        const val MOST_OF_IT = 0.6
    }
}

/** The player's audio sink, telling [processor] where one song's sound ends and the next one's begins. */
@OptIn(UnstableApi::class)
internal class SongAwareSink(sink: AudioSink, private val processor: SoundProcessor) : ForwardingAudioSink(sink) {

    /** Sound has gone through since the last jump. */
    private var running = false

    override fun flush() {
        running = false
        processor.jump()
        super.flush()
    }

    override fun reset() {
        running = false
        super.reset()
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        running = true
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    /** Where the song that sounds now lies in the player's own time; every song has another place. */
    private var place = Long.MIN_VALUE

    // Not handleDiscontinuity: the player says that also after a seek, for every piece it skips, and for a packet a decoder could not read.
    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
        if (running && outputStreamOffsetUs != place) processor.nextSong()
        place = outputStreamOffsetUs
    }
}
