package com.fahadali.onemusic.ui.player.now

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.view.View
import androidx.core.content.ContextCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.graph
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Now Playing's volume bar ([VolumeBarView]) on the media stream: a step chosen on the bar is set at once, with no system volume
 * panel; while the page is shown ([start] to [stop]) the bar follows the volume keys, other apps and a change of output (Bluetooth
 * headphones coming and going) live, from Android's volume broadcasts. Where the volume cannot be changed (a fixed-volume device or
 * output) the bar is hidden: [hidden] keeps its place or not. While the music plays on a TV it is the TV's volume.
 */
class NowPlayingVolume(private val context: Context, private val bar: VolumeBarView, private val hidden: Int = View.INVISIBLE) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val cast = context.graph.cast
    private var following: CoroutineScope? = null
    private var listening = false

    private val changed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val stream = intent.getIntExtra(EXTRA_STREAM, AudioManager.STREAM_MUSIC)
            if (stream == AudioManager.STREAM_MUSIC) refresh(animate = true)
        }
    }

    init {
        bar.listener = VolumeBarView.Listener { step -> set(step) }
    }

    /** The page is shown: the bar shows the volume now and follows it. */
    fun start() {
        if (!listening) {
            listening = true
            val filter = IntentFilter().apply {
                addAction(VOLUME_CHANGED)
                addAction(STREAM_DEVICES_CHANGED)
                addAction(STREAM_MUTE_CHANGED)
            }
            ContextCompat.registerReceiver(context, changed, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            following = MainScope().also { scope -> scope.launch { combine(cast.state, cast.volume) { _, _ -> }.drop(1).collect { refresh(animate = true) } } }
        }
        refresh(animate = false)
    }

    /** The page is hidden: nothing is followed meanwhile. */
    fun stop() {
        if (!listening) return
        listening = false
        following?.cancel()
        following = null
        context.unregisterReceiver(changed)
    }

    /** The bar shows the media stream's volume (hidden where it cannot change). */
    fun refresh(animate: Boolean) {
        val tv = (cast.state.value as? CastState.There)?.device
        bar.contentDescription = if (tv == null) context.getString(R.string.now_playing_volume) else context.getString(R.string.cast_volume, tv.name)
        if (tv != null) {
            val level = cast.volume.value ?: return hide()
            return show(0, TV_STEPS, (level * TV_STEPS).roundToInt(), animate)
        }
        val audio = audio ?: return hide()
        if (audio.isVolumeFixed) return hide()
        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= min) return hide()
        val muted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
        show(min, max, if (muted) min else audio.getStreamVolume(AudioManager.STREAM_MUSIC), animate)
    }

    private fun show(min: Int, max: Int, step: Int, animate: Boolean) {
        bar.visibility = View.VISIBLE
        bar.isEnabled = true
        bar.setRange(min, max)
        bar.setStep(step, animate)
    }

    private fun hide() {
        bar.isEnabled = false
        bar.visibility = hidden
    }

    /** The user chose [step]: set as is, with no system volume panel (flags 0). */
    private fun set(step: Int) {
        if (cast.away) return cast.setVolume(step.toFloat() / TV_STEPS)
        try {
            audio?.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        } catch (_: SecurityException) {
            // Do Not Disturb may refuse a change to or from silence: the bar goes back to what the volume is.
            refresh(animate = true)
        }
    }

    companion object {
        /** A TV's volume on the bar, in the steps of the volume keys. */
        private const val TV_STEPS = 20

        /** Android's volume broadcasts (sent by the system, not in the public API): a stream's volume, its device, its mute. */
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val STREAM_DEVICES_CHANGED = "android.media.STREAM_DEVICES_CHANGED_ACTION"
        const val STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"

        /** Which stream changed (an int extra of the three). */
        const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}
