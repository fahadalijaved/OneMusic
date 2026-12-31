package com.fahadali.onemusic.ui.sound

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.direct.BitPerfectMode
import com.fahadali.onemusic.engine.direct.DirectOutput
import com.fahadali.onemusic.engine.direct.DirectStatus
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.player.now.StreamStatusText
import com.fahadali.onemusic.ui.settings.AudioQualityFragment
import com.fahadali.onemusic.ui.settings.SettingsPageFragment
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import dev.oneuiproject.oneui.preference.SeekBarPreferencePro
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Settings > Playback > Sound > USB DAC (res/xml/prefs_dac.xml): the exact output ([DirectOutput]). The volume row is there only while the
 * DAC's own volume is what the volume keys turn.
 */
class DacFragment : SettingsPageFragment() {

    private val settings get() = requireContext().graph.settings
    private lateinit var mode: Preference
    private lateinit var status: Preference
    private lateinit var volume: SeekBarPreferencePro

    /** What says something only once an exact way is chosen. */
    private val ofExact get() = listOf(status, row<Preference>("group_dac_more"))

    /** The ways this phone has: Android's own exact mixer came with Android 14, and the headphone socket is offered with something in it. */
    private fun offered(chosen: BitPerfectMode) = BitPerfectMode.entries.filter { way ->
        way == chosen || when (way) {
            BitPerfectMode.USB_ANDROID -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            BitPerfectMode.DAP_EXCLUSIVE -> requireContext().getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
                .any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
            else -> true
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_dac)
        mode = row<Preference>("dac_mode").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { choose(); true }
        }
        status = row("dac_status")
        volume = row<SeekBarPreferencePro>("dac_volume").apply {
            setValueFormatter(object : SeekBarPreferencePro.ValueFormatter {
                override fun getFormattedValue(value: Int) = "${value * 100 / STEPS}%"
            })
            setOnPreferenceChangeListener { _, v -> DirectOutput.setLevel((v as Int).toFloat() / STEPS); true }
        }
        switch("dac_convert", Keys.DIRECT_CONVERT)
        switch("dac_fixed", Keys.DIRECT_FIXED_VOLUME).apply {
            setOnPreferenceChangeListener { _, on ->
                if (on as Boolean) warnOfFullLevel(this) else settings[Keys.DIRECT_FIXED_VOLUME] = false
                !on
            }
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(settings.flow(Keys.DIRECT_OUTPUT), DirectOutput.status, DirectOutput.ready, ::Triple).collect { (word, now, ready) ->
                        val chosen = BitPerfectMode.of(word)
                        mode.summary = getString(nameOf(chosen))
                        status.summary = line(now, ready)
                        for (row in ofExact) row.isVisible = chosen != BitPerfectMode.OFF
                    }
                }
                launch {
                    DirectOutput.level.collect { level ->
                        volume.isVisible = level != null
                        val step = ((level ?: 0f) * STEPS).roundToInt()
                        if (volume.value != step) volume.value = step
                    }
                }
            }
        }
    }

    private fun line(now: DirectStatus, ready: Boolean): String {
        val words = StreamStatusText(requireContext())
        val name = now.device ?: getString(R.string.dac_title)
        return when {
            now.active && now.unverified -> getString(R.string.dac_status_asked, name, words.khz(now.rateHz), now.bits)
            now.active -> getString(if (now.exact) R.string.dac_status_exact else R.string.dac_status_converted, name, words.khz(now.rateHz), now.bits)
            !ready -> getString(R.string.dac_status_none)
            now.refused != null -> getString(R.string.dac_status_refused, getString(reason(now.refused.orEmpty())))
            else -> getString(R.string.dac_status_waiting)
        }
    }

    private fun reason(word: String) = when (word) {
        "format", "unsupported" -> R.string.dac_refused_format
        "volume_unavailable", "volume_restore" -> R.string.dac_refused_volume
        "permission_denied" -> R.string.dac_refused_permission
        "busy", "cannot_open_usb" -> R.string.dac_refused_busy
        else -> R.string.dac_refused_other
    }

    private fun choose() {
        val chosen = BitPerfectMode.of(settings[Keys.DIRECT_OUTPUT])
        val offered = offered(chosen)
        OneDialog(requireContext())
            .setTitle(R.string.dac_mode)
            .setSingleChoiceItems(offered.map { AudioQualityFragment.choiceText(requireContext(), getString(nameOf(it)), getString(aboutOf(it))) }.toTypedArray(), offered.indexOf(chosen)) { dialog, which ->
                settings[Keys.DIRECT_OUTPUT] = offered[which].word
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Full level can hurt: said once more before it is allowed. */
    private fun warnOfFullLevel(row: TwoStatePreference) {
        OneDialog(requireContext())
            .setTitle(R.string.dac_fixed_warning)
            .setMessage(R.string.dac_fixed_warning_text)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.dac_fixed_allow) { _, _ ->
                settings[Keys.DIRECT_FIXED_VOLUME] = true
                row.isChecked = true
            }
            .show()
    }

    private fun switch(key: String, setting: BooleanKey) = row<TwoStatePreference>(key).apply {
        isChecked = settings[setting]
        setOnPreferenceChangeListener { _, on -> settings[setting] = on as Boolean; true }
    }

    private fun <T : Preference> row(key: String): T = requireNotNull(findPreference<T>(key)) { "no row $key" }

    companion object {
        private const val STEPS = 16

        fun aboutOf(mode: BitPerfectMode) = when (mode) {
            BitPerfectMode.OFF -> R.string.dac_mode_off_about
            BitPerfectMode.USB_ANDROID -> R.string.dac_mode_android_about
            BitPerfectMode.USB_DIRECT -> R.string.dac_mode_direct_about
            BitPerfectMode.DAP_EXCLUSIVE -> R.string.dac_mode_exclusive_about
        }

        fun nameOf(mode: BitPerfectMode) = when (mode) {
            BitPerfectMode.OFF -> R.string.dac_mode_off
            BitPerfectMode.USB_ANDROID -> R.string.dac_mode_android
            BitPerfectMode.USB_DIRECT -> R.string.dac_mode_direct
            BitPerfectMode.DAP_EXCLUSIVE -> R.string.dac_mode_exclusive
        }
    }
}
