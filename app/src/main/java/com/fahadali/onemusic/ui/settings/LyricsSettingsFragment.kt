package com.fahadali.onemusic.ui.settings

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.lyrics.LiveLyrics
import com.fahadali.onemusic.lyrics.LiveLyricsNotification
import com.fahadali.onemusic.ui.common.lit
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import androidx.reflect.DeviceInfo
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.tag.LyricsRetag
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.translate.TRANSLATION_LANGUAGES
import com.fahadali.onemusic.engine.lyrics.translate.translationLanguageName
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.player.lyrics.LyricsFont
import com.fahadali.onemusic.ui.player.lyrics.LyricsOffsetSheet
import com.fahadali.onemusic.ui.player.lyrics.LyricsSourceSheet
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import dev.oneuiproject.oneui.preference.SeekBarPreferencePro
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Settings > Lyrics (res/xml/prefs_lyrics.xml): the sources and their order (their own page), blurring the lines around the one being
 * sung (Android 12 and later), the default timing (-5 s to +5 s; a song's own timing adds to it), saving lyrics with downloads, and
 * adding lyrics to songs downloaded before (a background job; the row shows how it is going and how it went), and translation (off by
 * default; its caption says lines go to Google Translate), the language translated into and the pronunciation. Every row reads and
 * writes the settings store, in memory, and follows it.
 */
class LyricsSettingsFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var sources: Preference
    private lateinit var flex: TwoStatePreference
    private lateinit var currentWordOnly: TwoStatePreference
    private var blur: TwoStatePreference? = null

    private val chooseFont = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            if (LyricsFont.importFile(app, uri)) {
                flex.setSummary(R.string.lyrics_flex_summary)
                settings[Keys.LYRICS_FLEX] = true
            } else {
                Snackbar.make(requireView(), R.string.lyrics_flex_error, Snackbar.LENGTH_LONG).lit().show()
            }
        }
    }

    private lateinit var offset: SeekBarPreferencePro
    private lateinit var inDownloads: TwoStatePreference
    private lateinit var retag: Preference
    private lateinit var translate: TwoStatePreference
    private lateinit var language: Preference
    private lateinit var live: ChoicePreference
    private lateinit var hindi: ChoicePreference
    private lateinit var romanize: TwoStatePreference
    private var asked = false

    /** Android's answer after the lyrics' own card was chosen: it is a notification. */
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Permissions.afterAnswer(requireActivity(), requireContext().graph.device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS, granted)
        if (!granted) saysNotificationsAreOff()
    }

    private fun askForNotifications() {
        val device = requireContext().graph.device
        when (Permissions.notifications(requireActivity(), device)) {
            // Live ones have a switch of their own in Android.
            Access.ALLOWED -> if (!NotificationManagerCompat.from(requireContext()).canPostPromotedNotifications()) saysNotificationsAreOff()
            Access.ASK -> {
                Permissions.beforeAsking(requireActivity(), device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS)
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Access.OPEN_SETTINGS -> saysNotificationsAreOff()
        }
    }

    private fun saysNotificationsAreOff() {
        val at = view ?: return
        Snackbar.make(at, R.string.lyrics_live_blocked, Snackbar.LENGTH_LONG)
            .setAction(R.string.releases_allow) { Permissions.openNotificationSettings(at.context) }
            .lit().show()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_lyrics)
        val ctx = requireContext()
        sources = requireNotNull(findPreference<Preference>("lyrics_sources")).apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.LYRICS_SOURCES); true }
        }
        live = requireNotNull(findPreference<ChoicePreference>("lyrics_live")).apply {
            val offered = listOfNotNull(
                LiveLyrics.Place.OFF to R.string.lyrics_settings_live_off,
                LiveLyrics.Place.CONTROLS.word to if (DeviceInfo.isOneUI()) R.string.lyrics_settings_live_controls else R.string.lyrics_settings_live_player,
                (LiveLyrics.Place.CARD.word to R.string.lyrics_settings_live_card).takeIf { LiveLyricsNotification.possible() },
            )
            offer(offered.map { it.first }, offered.map { getString(it.second) }, placeOf(settings[Keys.LYRICS_LIVE])) {
                settings[Keys.LYRICS_LIVE] = it
                if (it == LiveLyrics.Place.CARD.word) askForNotifications()
            }
        }
        flex = requireNotNull(findPreference<TwoStatePreference>("lyrics_flex")).apply {
            isChecked = settings[Keys.LYRICS_FLEX]
            setOnPreferenceChangeListener { _, value ->
                if (value == false) {
                    settings[Keys.LYRICS_FLEX] = false
                    true
                } else {
                    viewLifecycleOwner.lifecycleScope.launch {
                        if (LyricsFont.load(ctx) != null) settings[Keys.LYRICS_FLEX] = true
                        else chooseFont.launch(arrayOf("*/*"))
                    }
                    false
                }
            }
        }
        currentWordOnly = requireNotNull(findPreference<TwoStatePreference>("lyrics_current_word_only")).apply {
            isChecked = settings[Keys.LYRICS_CURRENT_WORD_ONLY]
            setOnPreferenceChangeListener { _, value ->
                settings[Keys.LYRICS_CURRENT_WORD_ONLY] = value as Boolean
                true
            }
        }
        blur = requireNotNull(findPreference<TwoStatePreference>("lyrics_blur")).apply {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                isVisible = false
                return@apply
            }
            isChecked = settings[Keys.LYRICS_BLUR]
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.LYRICS_BLUR] = v as Boolean
                true
            }
        }.takeIf { it.isVisible }
        offset = requireNotNull(findPreference<SeekBarPreferencePro>("lyrics_offset")).apply {
            setValueFormatter(object : SeekBarPreferencePro.ValueFormatter {
                override fun getFormattedValue(value: Int) = LyricsOffsetSheet.format(ctx, msOf(value))
            })
            value = stepOf(settings[Keys.LYRICS_OFFSET_MS])
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.LYRICS_OFFSET_MS] = msOf(v as Int)
                true
            }
        }
        inDownloads = requireNotNull(findPreference<TwoStatePreference>("lyrics_in_downloads")).apply {
            isChecked = settings[Keys.LYRICS_IN_DOWNLOADS]
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.LYRICS_IN_DOWNLOADS] = v as Boolean
                true
            }
        }
        translate = requireNotNull(findPreference<TwoStatePreference>("lyrics_translate")).apply {
            isChecked = settings[Keys.LYRICS_TRANSLATE]
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.LYRICS_TRANSLATE] = v as Boolean
                true
            }
        }
        language = requireNotNull(findPreference<Preference>("lyrics_translation_language")).apply {
            setSummaryUpdatable(true)
            summary = languageSummary(ctx, settings[Keys.LYRICS_TRANSLATION_LANGUAGE])
            setOnPreferenceClickListener { chooseLanguage(); true }
        }
        hindi = requireNotNull(findPreference<ChoicePreference>("lyrics_hindi")).apply {
            val letters = HindiLetters.Letters.entries
            offer(letters.map { it.word }, letters.map { getString(nameOf(it)) }, HindiLetters.Letters.of(settings[Keys.LYRICS_HINDI]).word) {
                settings[Keys.LYRICS_HINDI] = it
            }
        }
        romanize = requireNotNull(findPreference<TwoStatePreference>("lyrics_romanize")).apply {
            isChecked = settings[Keys.LYRICS_ROMANIZE]
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.LYRICS_ROMANIZE] = v as Boolean
                true
            }
        }
        retag = requireNotNull(findPreference<Preference>("lyrics_retag")).apply {
            setSummaryUpdatable(true)
            summary = getString(R.string.lyrics_settings_retag_summary)
            setOnPreferenceClickListener {
                if (ctx.graph.lyricsRetag.state.value !is LyricsRetag.State.Running) {
                    asked = true
                    summary = getString(R.string.lyrics_settings_retag_queued)
                    ctx.graph.downloadHost.scheduleLyricsRetag()
                }
                true
            }
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val retagger = requireContext().graph.lyricsRetag
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { settings.flow(Keys.LYRICS_SOURCES).collect { sources.summary = sourcesSummary(requireContext(), it) } }
                launch {
                    val available = LyricsFont.available(requireContext())
                    flex.setSummary(if (available) R.string.lyrics_flex_summary else R.string.lyrics_flex_choose)
                    if (!available && settings[Keys.LYRICS_FLEX]) settings[Keys.LYRICS_FLEX] = false
                    settings.flow(Keys.LYRICS_FLEX).collect { flex.isChecked = it }
                }
                launch { settings.flow(Keys.LYRICS_CURRENT_WORD_ONLY).collect { currentWordOnly.isChecked = it } }
                launch { settings.flow(Keys.LYRICS_BLUR).collect { blur?.isChecked = it } }
                launch { settings.flow(Keys.LYRICS_OFFSET_MS).collect { ms -> stepOf(ms).let { if (offset.value != it) offset.value = it } } }
                launch { settings.flow(Keys.LYRICS_IN_DOWNLOADS).collect { inDownloads.isChecked = it } }
                launch { settings.flow(Keys.LYRICS_TRANSLATE).collect { translate.isChecked = it } }
                launch { settings.flow(Keys.LYRICS_TRANSLATION_LANGUAGE).collect { language.summary = languageSummary(requireContext(), it) } }
                launch { settings.flow(Keys.LYRICS_LIVE).collect { live.show(placeOf(it)) } }
                launch { settings.flow(Keys.LYRICS_HINDI).collect { hindi.show(HindiLetters.Letters.of(it).word, hindiSummary(it)) } }
                launch { settings.flow(Keys.LYRICS_ROMANIZE).collect { romanize.isChecked = it } }
                launch { retagger.restore() }
                launch {
                    retagger.state.collect { state ->
                        if (state is LyricsRetag.State.Running) asked = false
                        if (!asked) retag.summary = retagSummary(requireContext(), state)
                    }
                }
            }
        }
    }

    /** Where the live lyrics are, [chosen] or not yet. */
    private fun placeOf(chosen: String): String =
        LiveLyrics.Place.of(chosen, requireContext().graph.liveLyricsUnchosen())?.word ?: LiveLyrics.Place.OFF

    /** Translate into: the phone's language first, then every language Google Translate offers, by name. */
    private fun chooseLanguage() {
        val ctx = requireContext()
        val codes = listOf("") + TRANSLATION_LANGUAGES.map { it.code }
        val names = codes.map { languageSummary(ctx, it) }.toTypedArray()
        OneDialog(ctx)
            .setTitle(R.string.lyrics_settings_translate_into)
            .setSingleChoiceItems(names, codes.indexOf(settings[Keys.LYRICS_TRANSLATION_LANGUAGE]).coerceAtLeast(0)) { dialog, which ->
                settings[Keys.LYRICS_TRANSLATION_LANGUAGE] = codes[which]
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun nameOf(letters: HindiLetters.Letters) = when (letters) {
        HindiLetters.Letters.AS_THEY_ARE -> R.string.lyrics_settings_hindi_as_is
        HindiLetters.Letters.URDU -> R.string.lyrics_settings_hindi_urdu
        HindiLetters.Letters.ROMAN -> R.string.lyrics_settings_hindi_roman
    }

    /** The letters Hindi and Punjabi lyrics are shown in. With Urdu's it says that lines go to Google for their spelling. */
    private fun hindiSummary(word: String): String {
        val letters = HindiLetters.Letters.of(word)
        return if (letters == HindiLetters.Letters.URDU) getString(R.string.lyrics_settings_hindi_urdu_summary) else getString(nameOf(letters))
    }

    companion object {
        /** A translation language's name in the reader's language; "" is the phone's ("Same as the phone (English)"). */
        fun languageSummary(ctx: Context, code: String): String {
            val locale = Locale.getDefault()
            if (code.isBlank()) {
                return ctx.getString(R.string.lyrics_settings_translate_app_language, translationLanguageName(locale.language.ifBlank { "en" }, locale))
            }
            return translationLanguageName(code, locale)
        }

        /** The slider's step for a timing: tenths of a second, 50 is none. */
        fun stepOf(ms: Int): Int = (ms.coerceIn(-5_000, 5_000) + 5_000 + 50) / 100

        /** The timing at a slider step. */
        fun msOf(step: Int): Int = step * 100 - 5_000

        /** The Sources row's line: the sources asked, in order ("YouTube Music, LRCLIB"), or "None on". */
        fun sourcesSummary(ctx: Context, words: List<String>): String {
            val on = LyricsSource.enabled(words)
            return if (on.isEmpty()) ctx.getString(R.string.lyrics_settings_sources_none)
            else on.joinToString(", ") { ctx.getString(LyricsSourceSheet.nameOf(it)) }
        }

        /** "Adding lyrics… 14 of 120"; "Added to 97 songs. 12 could not be changed."; else what the row does. */
        fun retagSummary(ctx: Context, state: LyricsRetag.State): String = when (state) {
            is LyricsRetag.State.Running -> ctx.getString(R.string.lyrics_settings_retag_running, state.done, state.total)
            is LyricsRetag.State.Finished -> {
                val c = state.counts
                if (c.seen == 0) {
                    ctx.getString(R.string.lyrics_settings_retag_none)
                } else {
                    val added = ctx.resources.getQuantityString(R.plurals.lyrics_settings_retag_done, c.added, c.added)
                    val failed = c.notOwned + c.failed
                    if (failed == 0) added
                    else added + " " + ctx.resources.getQuantityString(R.plurals.lyrics_settings_retag_not_changed, failed, failed)
                }
            }
            LyricsRetag.State.Idle -> ctx.getString(R.string.lyrics_settings_retag_summary)
        }
    }
}
