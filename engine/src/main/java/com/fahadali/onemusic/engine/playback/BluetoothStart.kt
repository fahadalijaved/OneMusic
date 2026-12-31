package com.fahadali.onemusic.engine.playback

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import com.fahadali.onemusic.engine.settings.Keys

/**
 * Cars, and some speakers and headsets, press play by themselves as they connect. With [Keys.BLUETOOTH_STARTS_MUSIC] off such a press
 * is passed over: a play button within [CONNECTING_MS] of a Bluetooth output turning up while the service runs. Any later one is a
 * person's, and so is one by an output that was there already. The press that started the service is never passed over: Android wants
 * music, or at least its notification, from a service a button started ([hasBluetooth] is asked before that).
 */
class BluetoothStart(private val clock: () -> Long = SystemClock::elapsedRealtime) : ServiceFeature {

    private var host: ServiceHost? = null
    private var connectedAt: Long? = null
    private var attachedAt = 0L
    private var knownThere = false

    private val outputs = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            // The first call lists what is there already.
            if (!knownThere) knownThere = true else if (added.any { it.type in BLUETOOTH }) onBluetooth()
        }
    }

    internal fun onBluetooth() {
        connectedAt = clock()
    }

    internal fun onStarted() {
        attachedAt = clock()
        connectedAt = null
        knownThere = false
    }

    override fun onAttach(host: ServiceHost) {
        this.host = host
        onStarted()
        audio(host.context)?.registerAudioDeviceCallback(outputs, null)
    }

    override fun onDetach() {
        host?.let { audio(it.context)?.unregisterAudioDeviceCallback(outputs) }
        host = null
    }

    /** Whether the media button in [intent] is to be passed over. */
    fun refuses(intent: Intent): Boolean {
        val host = host ?: return false
        return !host.settings[Keys.BLUETOOTH_STARTS_MUSIC] && isPlay(intent) && connecting()
    }

    internal fun connecting(): Boolean = connectedAt?.let { clock() - it < CONNECTING_MS && it - attachedAt >= STARTING_MS } == true

    companion object {
        const val CONNECTING_MS = 15_000L

        /** An output that turns up this soon after the service started may be the one whose press started it. */
        const val STARTING_MS = 10_000L

        private val BLUETOOTH = setOfNotNull(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
            AudioDeviceInfo.TYPE_BLE_SPEAKER.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
        )

        private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

        /** The play key going down: what a device sends to start the music (one that toggles is a person's press). */
        fun isPlay(intent: Intent): Boolean {
            val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            }
            return key?.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
        }

        /** Whether a car's radio may be listening: they use Bluetooth's older kind, as many headphones do, and nothing says which it is. */
        fun mayBeCar(context: Context): Boolean = runCatching {
            audio(context)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        }.getOrNull() == true

        /** Whether the music goes to a Bluetooth output now (asked before the service runs, when nothing knows how long it has been there). */
        fun hasBluetooth(context: Context): Boolean =
            runCatching { audio(context)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any { it.type in BLUETOOTH } }.getOrNull() == true
    }
}
