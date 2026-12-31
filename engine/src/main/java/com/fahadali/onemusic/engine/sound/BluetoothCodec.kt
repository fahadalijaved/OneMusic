package com.fahadali.onemusic.engine.sound

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Parcelable
import androidx.core.content.ContextCompat
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the phone and a Bluetooth device agreed to carry the sound: only what Android says, nothing worked out. */
data class BluetoothCodec(
    /** "LDAC", "AAC"; as Android names it. */
    val name: String,
    val sampleRateHz: Int?,
    val bits: Int?,
    /** LDAC's agreed rate in kbps; 0: it follows the signal; null: not LDAC, or not said. */
    val ldacKbps: Int? = null,
) {
    companion object {
        private val NAMES = listOf("SBC", "AAC", "aptX", "aptX HD", "LDAC", "LC3", "Opus")

        /** Android's own numbers for a codec: [type] its kind (named by [name] where the phone has one for it), the rest one bit each. */
        fun of(type: Int, name: String?, rateBit: Int, depthBit: Int, specific: Long): BluetoothCodec? {
            val shown = name?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("INVALID", ignoreCase = true) && !it.startsWith("UNKNOWN", ignoreCase = true) }
                ?: NAMES.getOrNull(type) ?: return null
            return BluetoothCodec(
                name = shown,
                sampleRateHz = RATES.getOrNull(Integer.numberOfTrailingZeros(rateBit).takeIf { rateBit > 0 } ?: -1),
                bits = DEPTHS.getOrNull(Integer.numberOfTrailingZeros(depthBit).takeIf { depthBit > 0 } ?: -1),
                ldacKbps = if (type == LDAC) LDAC_KBPS[specific] else null,
            )
        }

        private const val LDAC = 4
        private val RATES = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000)
        private val DEPTHS = listOf(16, 24, 32)
        private val LDAC_KBPS = mapOf(1000L to 990, 1001L to 660, 1002L to 330, 1003L to 0)
    }
}

/**
 * The codec of the Bluetooth device the music goes to, for as long as someone is interested ([start], [stop]; the playback service and
 * the output chooser each on their own). Android announces it as the two
 * agree on one and may answer when asked; both need the Nearby devices permission ([allowed]), which is asked for only when the listener
 * wants to see it. A phone that keeps the answer to itself leaves [codec] null.
 */
class BluetoothCodecs(context: Context) {
    private val app = context.applicationContext
    private val mutable = MutableStateFlow<BluetoothCodec?>(null)
    val codec: StateFlow<BluetoothCodec?> = mutable.asStateFlow()

    private var profile: BluetoothProfile? = null
    private var interested = 0
    private var listening = false

    val allowed: Boolean get() = PERMISSION == null || ContextCompat.checkSelfPermission(app, PERMISSION) == PackageManager.PERMISSION_GRANTED

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                CODEC_CHANGED -> statusIn(intent)?.let { mutable.value = read(it) }
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
                    if (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED) ask() else mutable.value = null
            }
        }
    }

    private val service = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(kind: Int, proxy: BluetoothProfile) {
            profile = proxy
            ask()
        }

        override fun onServiceDisconnected(kind: Int) {
            profile = null
        }
    }

    fun start() {
        interested++
        listen()
    }

    /** The permission has just been given: whoever is interested hears from now on. */
    @SuppressLint("MissingPermission")
    fun listen() {
        if (listening || interested == 0 || !allowed) return
        listening = true
        val filter = IntentFilter(CODEC_CHANGED).apply { addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) }
        ContextCompat.registerReceiver(app, changes, filter, ContextCompat.RECEIVER_EXPORTED)
        runCatching { app.getSystemService(BluetoothManager::class.java)?.adapter?.getProfileProxy(app, service, BluetoothProfile.A2DP) }
    }

    fun stop() {
        interested = (interested - 1).coerceAtLeast(0)
        if (!listening || interested > 0) return
        listening = false
        mutable.value = null
        runCatching { app.unregisterReceiver(changes) }
        profile?.let { proxy -> runCatching { app.getSystemService(BluetoothManager::class.java)?.adapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy) } }
        profile = null
    }

    /** Asks the phone for the connected device's codec; it may refuse, and what was last announced then stays. */
    @SuppressLint("MissingPermission")
    private fun ask() {
        val proxy = profile ?: return
        runCatching {
            val device = proxy.connectedDevices.firstOrNull() ?: return
            val status = proxy.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java).invoke(proxy, device) ?: return
            read(status)?.let { mutable.value = it }
        }
    }

    private fun statusIn(intent: Intent): Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(CODEC_STATUS, Parcelable::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra<Parcelable>(CODEC_STATUS)
    }

    /** A codec status of Android's (public from Android 13 on, the same class before). */
    private fun read(status: Any): BluetoothCodec? = runCatching {
        val config = status.javaClass.getMethod("getCodecConfig").invoke(status) ?: return null
        fun number(getter: String) = (runCatching { config.javaClass.getMethod(getter).invoke(config) }.getOrNull() as? Number)?.toLong() ?: 0L
        val name = runCatching {
            val extended = config.javaClass.getMethod("getExtendedCodecType").invoke(config) ?: return@runCatching null
            extended.javaClass.getMethod("getCodecName").invoke(extended) as? String
        }.getOrNull() ?: runCatching { config.javaClass.getMethod("getCodecName").invoke(config) as? String }.getOrNull()
        BluetoothCodec.of(number("getCodecType").toInt(), name, number("getSampleRate").toInt(), number("getBitsPerSample").toInt(), number("getCodecSpecific1"))
    }.getOrNull()

    companion object {
        /** What seeing the codec needs; null before Android 12, where nothing has to be asked. */
        val PERMISSION: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null

        private const val CODEC_CHANGED = "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED"
        private const val CODEC_STATUS = "android.bluetooth.extra.CODEC_STATUS"
    }
}

/** While music may play the codec is followed: Android says it once, as the headset connects, and may not say it again when asked. */
class BluetoothCodecFeature(private val codecs: BluetoothCodecs) : ServiceFeature {
    override fun onAttach(host: ServiceHost) = codecs.start()
    override fun onDetach() = codecs.stop()
}
