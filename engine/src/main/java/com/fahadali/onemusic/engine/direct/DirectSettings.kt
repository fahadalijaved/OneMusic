package com.fahadali.onemusic.engine.direct

import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Which way lossless songs go to a DAC past Android's mixer ([Keys.DIRECT_OUTPUT]). */
enum class BitPerfectMode(val word: String) {
    OFF("off"),

    /** Android 14's own bit-perfect mixer, to a USB DAC that offers it. */
    USB_ANDROID("usb_android"),

    /** OneMusic's own USB driver: any Android version, any DAC of the USB audio class. */
    USB_DIRECT("usb_direct"),

    /** An exclusive stream to the phone's own headphone socket (music players with a DAC built in). */
    DAP_EXCLUSIVE("exclusive");

    companion object {
        fun of(word: String): BitPerfectMode = entries.firstOrNull { it.word == word } ?: OFF
    }
}

/** The listener's choices as the playback thread reads them: it may ask at every buffer, so they are kept here and not looked up. */
internal object DirectSettings {
    private val mode = MutableStateFlow(BitPerfectMode.OFF)
    private val convert = MutableStateFlow(false)
    private val fixed = MutableStateFlow(false)

    val bitPerfectMode: StateFlow<BitPerfectMode> get() = mode

    /** A song the DAC cannot take as it is goes to it in the nearest format it can. */
    val convertForLimitedDac: StateFlow<Boolean> get() = convert

    /** A DAC whose volume cannot be set by the phone may play all the same (at full level). */
    val usbAllowFixedVolume: StateFlow<Boolean> get() = fixed

    fun follow(settings: SettingsStore, scope: CoroutineScope, onChange: () -> Unit) {
        mode.value = BitPerfectMode.of(settings[Keys.DIRECT_OUTPUT])
        convert.value = settings[Keys.DIRECT_CONVERT]
        fixed.value = settings[Keys.DIRECT_FIXED_VOLUME]
        scope.launch { settings.flow(Keys.DIRECT_OUTPUT).collect { mode.value = BitPerfectMode.of(it); onChange() } }
        scope.launch { settings.flow(Keys.DIRECT_CONVERT).collect { convert.value = it; onChange() } }
        scope.launch { settings.flow(Keys.DIRECT_FIXED_VOLUME).collect { fixed.value = it; onChange() } }
    }
}
