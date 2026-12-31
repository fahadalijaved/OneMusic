package com.fahadali.onemusic.engine.direct

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import com.fahadali.onemusic.engine.direct.usb.UsbDirectDevices
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** How the exact output is doing, for the page that sets it and the player. */
data class DirectStatus(
    /** Songs go to the DAC past Android's mixer now. */
    val active: Boolean = false,
    val device: String? = null,
    val rateHz: Int = 0,
    val bits: Int = 0,
    /** Every sample arrives as it is in the file. */
    val exact: Boolean = false,
    /** Android was asked for its exact mixer, and cannot be asked whether it gave it. */
    val unverified: Boolean = false,
    /** Why the last song went the usual way, in the transport's own word; null when nothing was tried. */
    val refused: String? = null,
)

/**
 * The exact output, as the rest of the app sees it: lossless songs to a USB DAC (or a music player's own headphone socket) sample for
 * sample, past Android's mixer. Off until the listener turns it on ([Keys.DIRECT_OUTPUT]).
 *
 * What touches samples has no say while it is active: the equalizer, the same volume for every song, crossfade, speed. The volume is the
 * DAC's own ([level], [setLevel]).
 */
object DirectOutput {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val status: StateFlow<DirectStatus> = BitPerfectOutput.status.map(::read).stateIn(scope, SharingStarted.Eagerly, DirectStatus())

    private fun read(now: BitPerfectOutput.Status) = DirectStatus(
        active = now.active, device = now.deviceName, rateHz = now.sampleRateHz, bits = now.outputBits,
        exact = now.active && now.exact && !now.dacLimited, unverified = now.active && !now.verified, refused = now.fallbackReason,
    )

    /** What the chosen way needs is plugged in, so that lossless songs will take it. */
    val ready: StateFlow<Boolean> get() = BitPerfectOutput.ready

    /** The DAC's own volume from 0 to 1 while songs go to it directly; null when it is Android's. */
    val level: StateFlow<Float?> get() = DacVolume.level

    fun setLevel(fraction: Float) = DacVolume.set(fraction)

    internal fun step(direction: Int) = DacVolume.step(direction)

    /** [normal] with the exact output beside it; with that turned off everything goes to [normal] as before. */
    @OptIn(UnstableApi::class)
    internal fun beside(context: Context, normal: AudioSink): AudioSink =
        BitPerfectRoutingSink(normal, BitPerfectAudioSink(BitPerfectOutput.forContext(context), AndroidIdleReleaseScheduler()))
}

/** Follows the listener's choice and what is plugged in: a change of either starts the sound of the song playing anew, on the way it takes then. */
class DirectOutputFeature(private val onLevel: (cameOrWent: Boolean) -> Unit) : ServiceFeature {

    private var host: ServiceHost? = null

    override fun onAttach(host: ServiceHost) {
        this.host = host
        val context = host.context
        UsbDirectDevices.init(context)
        DirectSettings.follow(host.settings, host.scope) { choose(context) }
        BitPerfectOutput.watch(context)
        UsbDirectDevices.onChanged = {
            BitPerfectOutput.refreshReady(context)
            host.scope.launch { if (DirectSettings.bitPerfectMode.value == BitPerfectMode.USB_DIRECT) choose(context) }
        }
        host.scope.launch {
            var there = false
            DacVolume.level.collect { level ->
                onLevel((level != null) != there)
                there = level != null
            }
        }
    }

    /** What the sound goes by, as it last started. */
    private var chosen: List<Any>? = null

    private fun choose(context: Context) {
        val mode = DirectSettings.bitPerfectMode.value
        BitPerfectOutput.refreshReady(context)
        if (mode == BitPerfectMode.USB_DIRECT) UsbDirectDevices.requestPermission(context)
        // The first call is what the service starts with: nothing plays yet.
        val now = listOf(mode, DirectSettings.convertForLimitedDac.value, DirectSettings.usbAllowFixedVolume.value, BitPerfectOutput.ready.value)
        val before = chosen
        chosen = now
        if (before == null || before == now || before.first() == BitPerfectMode.OFF && mode == BitPerfectMode.OFF) return
        val deck = host?.player ?: return
        if (deck.playbackState == Player.STATE_IDLE || deck.mediaItemCount == 0) return
        // The sound is asked for its way out only as it starts: stopped and started, at the same place in the song.
        deck.stop()
        deck.prepare()
    }

    override fun onDetach() {
        UsbDirectDevices.onChanged = null
        host = null
    }
}
