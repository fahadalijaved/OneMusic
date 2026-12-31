package com.fahadali.onemusic.ui.sound

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.direct.BitPerfectMode
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.IntKey
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.sound.Bands
import com.fahadali.onemusic.engine.sound.SoundPreset
import com.fahadali.onemusic.engine.sound.SoundRuntime
import com.fahadali.onemusic.engine.sound.SoundSettings
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.settings.SettingsPageFragment
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import dev.oneuiproject.oneui.preference.SeekBarPreferencePro
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Settings > Playback > Sound, also in the player's menu (res/xml/prefs_sound.xml): the equalizer with its ready-made curves, bass,
 * treble and width; the same volume for every song; and, for singing along, a quieter voice and another key. Everything is heard as
 * it is moved. Touching the equalizer while it is off turns it on.
 */
class SoundFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings
    private val runtime: RuntimeState get() = requireContext().graph.runtime

    private lateinit var on: TwoStatePreference
    private lateinit var equalizer: EqualizerPreference
    private lateinit var sliders: List<Pair<IntKey, SeekBarPreferencePro>>
    private lateinit var even: TwoStatePreference
    private lateinit var voice: SeekBarPreferencePro
    private lateinit var pitch: SeekBarPreferencePro
    private lateinit var dac: Preference
    private lateinit var away: Preference

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_sound)
        on = row<TwoStatePreference>("sound_on").apply {
            setOnPreferenceChangeListener { _, v -> settings[Keys.SOUND_ON] = v as Boolean; true }
        }
        equalizer = row<EqualizerPreference>("equalizer").apply {
            onPreset = { preset ->
                // "My own" starts from the curve on screen the first time.
                if (preset == SoundPreset.CUSTOM && settings[Keys.SOUND_BANDS].isEmpty()) settings[Keys.SOUND_BANDS] = Bands.encode(SoundSettings.read(settings).bands)
                settings[Keys.SOUND_PRESET] = preset.word
                settings[Keys.SOUND_ON] = true
            }
            onBands = { bands ->
                settings[Keys.SOUND_BANDS] = Bands.encode(bands)
                settings[Keys.SOUND_PRESET] = SoundPreset.CUSTOM.word
                settings[Keys.SOUND_ON] = true
            }
        }
        sliders = listOf(Keys.SOUND_BASS to "sound_bass", Keys.SOUND_TREBLE to "sound_treble", Keys.SOUND_WIDTH to "sound_width").map { (key, name) ->
            key to slider(name, settings[key], ::amount) { settings[key] = it; if (it > 0) settings[Keys.SOUND_ON] = true }
        }
        even = row<TwoStatePreference>("even_volume").apply {
            setOnPreferenceChangeListener { _, v -> settings[Keys.EVEN_VOLUME] = v as Boolean; true }
        }
        voice = slider("quiet_voice", runtime[SoundRuntime.QUIET_VOICE], ::amount) { runtime[SoundRuntime.QUIET_VOICE] = it }
        pitch = slider("pitch", settings[Keys.PITCH] + PITCH_MIDDLE, { semitones(requireContext(), it - PITCH_MIDDLE) }) { settings[Keys.PITCH] = it - PITCH_MIDDLE }
        away = row("sound_away")
        row<Preference>("sound_reset").setOnPreferenceClickListener { reset(); true }
        dac = row<Preference>("sound_dac").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { startActivity(SettingsActivity.intent(requireContext(), SettingsActivity.Page.DAC)); true }
        }
        row<Preference>("sound_phone").setOnPreferenceClickListener {
            try {
                startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                // A phone without the page: nothing to open.
            }
            true
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    // The preset by itself too: the listener's own curve can begin as the one that was chosen.
                    SoundSettings.flow(settings, runtime.flow(SoundRuntime.QUIET_VOICE)).combine(settings.flow(Keys.SOUND_PRESET), ::Pair).collect { (sound, preset) ->
                        on.isChecked = sound.on
                        equalizer.show(sound, SoundPreset.of(preset))
                        for ((key, row) in sliders) if (row.value != settings[key]) row.value = settings[key]
                        even.isChecked = sound.evenVolume
                        if (voice.value != sound.quietVoice) voice.value = sound.quietVoice
                    }
                }
                launch { settings.flow(Keys.DIRECT_OUTPUT).collect { dac.summary = getString(DacFragment.nameOf(BitPerfectMode.of(it))) } }
                launch {
                    requireContext().graph.cast.state.map { (it as? CastState.There)?.device?.name }.distinctUntilChanged().collect { tv ->
                        if (tv != null) away.title = getString(R.string.sound_away, tv)
                        away.isVisible = tv != null
                    }
                }
                launch { settings.flow(Keys.PITCH).map { it + PITCH_MIDDLE }.collect { if (pitch.value != it) pitch.value = it } }
            }
        }
    }

    /** Everything on the page back as it came; the listener's own curve is kept for next time. */
    private fun reset() {
        settings[Keys.SOUND_ON] = false
        settings[Keys.SOUND_PRESET] = SoundPreset.FLAT.word
        for ((key, _) in sliders) settings[key] = 0
        settings[Keys.EVEN_VOLUME] = false
        settings[Keys.PITCH] = 0
        runtime[SoundRuntime.QUIET_VOICE] = 0
    }

    private fun <T : Preference> row(key: String): T = requireNotNull(findPreference<T>(key)) { "no row $key" }

    private fun slider(key: String, now: Int, words: (Int) -> String, set: (Int) -> Unit): SeekBarPreferencePro = row<SeekBarPreferencePro>(key).apply {
        setValueFormatter(object : SeekBarPreferencePro.ValueFormatter {
            override fun getFormattedValue(value: Int) = words(value)
        })
        value = now
        setOnPreferenceChangeListener { _, v -> set(v as Int); true }
    }

    private fun amount(step: Int): String = if (step == 0) getString(R.string.sound_off) else step.toString()

    companion object {
        /** The key slider counts from -6 semitones. */
        private const val PITCH_MIDDLE = 6

        private fun semitones(ctx: Context, by: Int): String = when {
            by == 0 -> ctx.getString(R.string.sound_key_original)
            else -> (if (by > 0) "+" else "−") + kotlin.math.abs(by)
        }

        /** What the sound is set to, in a word, for the rows that lead here: "Rock", "Even volume", "Normal". */
        fun summary(ctx: Context, settings: SettingsStore, quietVoice: Int): String {
            val sound = SoundSettings.read(settings, quietVoice)
            return listOfNotNull(
                ctx.getString(EqualizerPreference.nameOf(SoundPreset.of(settings[Keys.SOUND_PRESET]))).takeIf { sound.on },
                ctx.getString(R.string.sound_sing_along).takeIf { quietVoice > 0 || settings[Keys.PITCH] != 0 },
                ctx.getString(R.string.sound_even_short).takeIf { sound.evenVolume },
            ).joinToString(", ").ifEmpty { ctx.getString(R.string.sound_preset_flat) }
        }
    }
}
