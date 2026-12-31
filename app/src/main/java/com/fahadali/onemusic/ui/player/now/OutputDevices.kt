package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.widget.ImageView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastDevice
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.sound.SoundRuntime
import dev.oneuiproject.oneui.R as OuiR

internal data class OutputIndicator(val icon: Int, val description: String) {
    fun show(button: ImageView) {
        button.setImageResource(icon)
        button.contentDescription = description
    }
}

/** Somewhere the music can play: [device], or the phone itself. */
data class Output(
    val id: Int,
    val kind: Kind,
    val name: String,
    val device: AudioDeviceInfo?,
    val icon: Int = kind.iconFor(name),
) {

    val bluetooth: Boolean get() = device?.type in OutputDevices.BLUETOOTH

    enum class Kind(val icon: Int) {
        PHONE(R.drawable.ic_output_phone),
        BUDS(OuiR.drawable.ic_oui_buds_outline),
        HEADPHONES(OuiR.drawable.ic_oui_headphones_outline),
        SPEAKER(R.drawable.ic_output_speaker),
        TV(R.drawable.ic_output_tv);

        fun iconFor(name: String): Int = if (this == BUDS) GalaxyAudioIcons.forName(name) ?: icon else icon
    }
}

/** What a TV or speaker on the same Wi-Fi is among them. */
val CastDevice.kind: Output.Kind get() = if (tv) Output.Kind.TV else Output.Kind.SPEAKER

/**
 * Where OneMusic's sound can go now: the phone's speaker, what is plugged in, and what is connected over Bluetooth. The listener's
 * choice ([choose]) holds for OneMusic alone and until that output goes away; other apps play where the phone sends them.
 */
class OutputDevices(private val context: Context, private val runtime: RuntimeState) {

    private val audio = context.getSystemService(AudioManager::class.java)

    /** The outputs, the phone first, then by name. */
    fun all(): List<Output> {
        val found = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().mapNotNull(::read)
        val phone = found.filter { it.kind == Output.Kind.PHONE }.take(1)
        // One pair of earbuds shows up once per way it can be reached.
        val rest = found.filter { it.kind != Output.Kind.PHONE }.sortedBy { rank(it.device) }.distinctBy { it.name }.sortedBy { it.name.lowercase() }
        return phone + rest
    }

    /** The one playing now: the listener's choice while it is there, else where the phone sends music. */
    fun current(among: List<Output> = all()): Output? {
        val chosen = runtime[SoundRuntime.OUTPUT]
        among.firstOrNull { chosen != null && it.id == chosen.id }?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sent = runCatching { audio?.getAudioDevicesForAttributes(MUSIC) }.getOrNull()?.firstOrNull()
            if (sent != null) {
                among.firstOrNull { it.id == sent.id }?.let { return it }
                if (sent.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    among.firstOrNull { it.kind == Output.Kind.PHONE }?.let { return it }
                }
                among.firstOrNull { it.name == sent.productName.toString().trim() }?.let { return it }
            }
        }
        return among.lastOrNull { it.kind != Output.Kind.PHONE } ?: among.firstOrNull()
    }

    /** The player and its editor both give a connected cast session priority over the local route. */
    internal fun indicator(cast: CastState): OutputIndicator {
        val remote = (cast as? CastState.There)?.device
        val local = if (remote == null) current() else null
        val icon = remote?.kind?.icon ?: local?.icon ?: Output.Kind.PHONE.icon
        val name = remote?.name ?: local?.name ?: context.getString(R.string.output_phone)
        return OutputIndicator(icon, context.getString(R.string.output_button, name))
    }

    fun choose(output: Output) {
        runtime[SoundRuntime.OUTPUT] = output.device
    }

    private var watching: AudioDeviceCallback? = null

    /** Calls [changed] now and whenever an output comes or goes, until [stop]. */
    fun watch(changed: () -> Unit) {
        stop()
        watching = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = changed()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = changed()
        }.also { audio?.registerAudioDeviceCallback(it, null) }
        changed()
    }

    fun stop() {
        watching?.let { audio?.unregisterAudioDeviceCallback(it) }
        watching = null
    }

    private fun read(device: AudioDeviceInfo): Output? {
        val name = device.productName?.toString()?.trim().orEmpty()
        val modelIcon = if (device.type in BLUETOOTH && device.type != BLE_SPEAKER) GalaxyAudioIcons.forDevice(context, device) else null
        val kind = if (modelIcon != null) Output.Kind.BUDS else kindOf(device.type, name) ?: return null
        val shown = when {
            kind == Output.Kind.PHONE -> context.getString(R.string.output_phone)
            device.type in WIRED -> context.getString(R.string.output_wired)
            name.isEmpty() || name == Build.MODEL -> context.getString(if (kind == Output.Kind.TV) R.string.output_tv else R.string.output_other)
            else -> name
        }
        return Output(device.id, kind, shown, device, modelIcon ?: kind.iconFor(shown))
    }

    private fun rank(device: AudioDeviceInfo?): Int = if (device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) 0 else 1

    companion object {
        private val MUSIC = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

        private val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG)

        internal val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, BLE_HEADSET, BLE_SPEAKER, HEARING_AID)

        /** What an output is, by Android's word for it and its name; null for one music does not go to (the earpiece, a call's link). */
        fun kindOf(type: Int, name: String): Output.Kind? = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> Output.Kind.PHONE
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, BLE_HEADSET, BLE_SPEAKER, HEARING_AID -> when {
                type == BLE_SPEAKER -> Output.Kind.SPEAKER
                GalaxyAudioIcons.forName(name) != null -> Output.Kind.BUDS
                SPEAKER.containsMatchIn(name) -> Output.Kind.SPEAKER
                TV.containsMatchIn(name) -> Output.Kind.TV
                BUDS.containsMatchIn(name) -> Output.Kind.BUDS
                else -> Output.Kind.HEADPHONES
            }
            in WIRED, AudioDeviceInfo.TYPE_USB_HEADSET -> Output.Kind.HEADPHONES
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_DOCK, AudioDeviceInfo.TYPE_LINE_DIGITAL -> Output.Kind.SPEAKER
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, HDMI_EARC -> Output.Kind.TV
            else -> null
        }

        // Android's own numbers, named here because the names came later than the oldest version OneMusic runs on.
        private const val HEARING_AID = 23
        private const val BLE_HEADSET = 26
        private const val BLE_SPEAKER = 27
        private const val HDMI_EARC = 29

        private val BUDS = Regex("buds|pods|earbud|ear \\(", RegexOption.IGNORE_CASE)
        private val SPEAKER = Regex("speaker|soundbar|boom|flip|charge|home|echo", RegexOption.IGNORE_CASE)
        private val TV = Regex("\\btv\\b|monitor", RegexOption.IGNORE_CASE)
    }
}
