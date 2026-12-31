package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.StreamQuality
import com.fahadali.onemusic.engine.settings.ChoiceKey
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Settings > Playback > Audio quality (res/xml/prefs_audio_quality.xml): the streaming quality on mobile data and on Wi-Fi (each three
 * radio rows in the page, Low, Normal and High, with what each costs in data), and whether the next song is loaded early on mobile data.
 * Premium is said on the account page ("My account has Premium"); with it on, High reads "Up to 256 kbps, about 115 MB an hour". Every row
 * reads and writes the settings store and follows it. The choices apply from the next song streamed; songs on the phone are not
 * affected. Downloads (the row under them) opens Settings > Downloads.
 */
class AudioQualityFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var wifi: RadioChoice
    private lateinit var mobile: RadioChoice
    private lateinit var prefetch: TwoStatePreference
    private lateinit var downloads: Preference
    private lateinit var premiumNote: Preference

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_audio_quality)
        wifi = quality("quality_wifi", Keys.STREAM_QUALITY_WIFI)
        mobile = quality("quality_mobile", Keys.STREAM_QUALITY_MOBILE)
        prefetch = requireNotNull(findPreference<TwoStatePreference>("prefetch_mobile")).apply {
            isChecked = settings[Keys.PREFETCH_ON_MOBILE]
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.PREFETCH_ON_MOBILE] = v as Boolean
                true
            }
        }
        downloads = requireNotNull(findPreference<Preference>("downloads")).apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.DOWNLOADS); true }
        }
        premiumNote = requireNotNull(findPreference<Preference>("premium_footer")).apply { isVisible = !settings[Keys.PREMIUM_AUDIO] }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { follow(wifi, Keys.STREAM_QUALITY_WIFI) }
                launch { follow(mobile, Keys.STREAM_QUALITY_MOBILE) }
                launch { settings.flow(Keys.PREMIUM_AUDIO).collect { premiumNote.isVisible = !it } }
                launch { settings.flow(Keys.PREFETCH_ON_MOBILE).collect { prefetch.isChecked = it } }
                launch { settings.flow(Keys.DOWNLOAD_QUALITY).collect { downloads.summary = getString(DownloadsSettingsFragment.qualityName(it)) } }
            }
        }
    }

    private suspend fun follow(choice: RadioChoice, key: ChoiceKey) {
        combine(settings.flow(key), settings.flow(Keys.PREMIUM_AUDIO), ::Pair).collect { (level, premium) -> choice.show(level, premium) }
    }

    private fun quality(group: String, key: ChoiceKey): RadioChoice {
        val rows = requireNotNull(findPreference<PreferenceGroup>(group)) { "no group $group" }
        return RadioChoice(rows, StreamQuality.ALL) { settings[key] = it }.also { it.show(settings[key], settings[Keys.PREMIUM_AUDIO]) }
    }

    private fun RadioChoice.show(level: String, premium: Boolean) {
        say(::nameOf) { descriptionOf(it, premium) }
        mark(level)
    }

    companion object {
        /** A level's name. Anything off the ladder reads as High, as the resolver takes it. */
        @StringRes
        fun nameOf(level: String): Int = when (level) {
            StreamQuality.LOW -> R.string.audio_quality_low
            StreamQuality.NORMAL -> R.string.audio_quality_normal
            else -> R.string.audio_quality_high
        }

        /** The line under a level: about how many kbps, and how much data an hour takes. */
        @StringRes
        fun descriptionOf(level: String, premium: Boolean): Int = when (level) {
            StreamQuality.LOW -> R.string.audio_quality_low_description
            StreamQuality.NORMAL -> R.string.audio_quality_normal_description
            else -> if (premium) R.string.audio_quality_high_premium_description else R.string.audio_quality_high_description
        }

        /**
         * A choice of a single-choice dialog with its description under it: the list's own text, then the description in the
         * library's secondary size and grey for dialog list items. A message would take the list's place.
         */
        fun choiceText(ctx: Context, name: String, description: String): CharSequence {
            val text = SpannableStringBuilder(name).append('\n')
            val start = text.length
            text.append(description)
            val size = ctx.resources.getDimensionPixelSize(androidx.appcompat.R.dimen.sesl_select_dialog_list_item_text_size_secondary)
            text.setSpan(AbsoluteSizeSpan(size), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(ForegroundColorSpan(ctx.getColor(R.color.text_sub)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return text
        }
    }
}
