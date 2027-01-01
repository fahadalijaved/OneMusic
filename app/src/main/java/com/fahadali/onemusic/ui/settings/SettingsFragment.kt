package com.fahadali.onemusic.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import com.fahadali.onemusic.engine.scrobble.ScrobbleSiteId
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.R
import com.fahadali.onemusic.brief.DailyBrief
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.settings.ThemeModes
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.AppLanguage
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.ThemeMode
import com.fahadali.onemusic.ui.common.lit
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.shell.ManageTabsActivity
import com.fahadali.onemusic.ui.shell.TabSettings
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.ui.player.now.PlaySpeedSheet
import com.fahadali.onemusic.ui.player.now.PlayerTime
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.engine.sound.SoundRuntime
import com.fahadali.onemusic.engine.sound.SoundSettings
import com.fahadali.onemusic.lyrics.LiveLyricsNotification
import com.fahadali.onemusic.ui.sound.SoundFragment
import com.fahadali.onemusic.update.UpdateCenter
import kotlin.math.roundToInt

/**
 * Settings (res/xml/prefs_settings.xml). Every row reads and writes the app's settings store, and follows it (a change made
 * elsewhere, a restored backup, shows at once).
 *
 * - Accounts: YouTube Music (its value: the identity in use), Scrobbling.
 * - Playback: Sleep timer (its value counts down; [SleepTimerFragment]), Listen together, Play speed (a slider in its row, applied as it
 *   moves: half to twice the speed in tenths), Autoplay, songs instead of music videos, whether Bluetooth may start the music.
 * - Audio: Sound, Audio quality (its value: the Wi-Fi and mobile data choices; [AudioQualityFragment]), Crossfade (off to 12 seconds),
 *   Skip silence.
 * - Player: Lyrics, how the player looks (its moving background, the mini player in the song's colour), Lock-screen controls (the playback
 *   notification on a locked phone).
 * - Queue and playlists: Queue settings (its value: what tapping a song does; [QueueSettingsFragment]), Manage playlists (the Playlists
 *   tab in selection mode; shown while that tab is).
 * - Downloads and storage: Downloads, Storage and data ([StorageFragment]).
 * - Display: Dark mode, Manage tabs, Search at the bottom, Language (once the app has a second one).
 * - General: New release alerts, App update (its value: the version, or that there is a newer one; [UpdateSettingsFragment]). Then Report a
 *   problem ([ReportFragment]) and About.
 */
class SettingsFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var manageTabs: Preference
    private lateinit var language: Preference
    private lateinit var darkMode: ChoicePreference
    private lateinit var sleepTimer: Preference
    private lateinit var together: Preference
    private lateinit var sound: Preference
    private lateinit var playSpeed: SliderRowPreference
    private lateinit var crossfade: SliderRowPreference
    private lateinit var skipSilence: TwoStatePreference
    private lateinit var bluetoothStart: TwoStatePreference
    private lateinit var autoplay: TwoStatePreference
    private lateinit var preferSongs: TwoStatePreference
    private lateinit var lockScreen: TwoStatePreference
    private lateinit var lyrics: Preference
    private lateinit var audioQuality: Preference
    private lateinit var downloads: Preference
    private lateinit var queue: Preference
    private lateinit var managePlaylists: Preference
    private lateinit var youtubeAccount: Preference
    private lateinit var scrobbling: Preference
    private lateinit var barMatchesSong: TwoStatePreference
    private lateinit var movingBackground: TwoStatePreference
    private lateinit var searchAtBottom: TwoStatePreference
    private lateinit var releaseAlerts: TwoStatePreference
    private lateinit var dailyBrief: TwoStatePreference
    private lateinit var appUpdate: Preference

    /** Android's answer after the alerts were switched on. */
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Permissions.afterAnswer(requireActivity(), requireContext().graph.device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS, granted)
        if (!granted) saysNotificationsAreOff() else if (settings[Keys.DAILY_BRIEF]) showBrief()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_settings)
        val ctx = requireContext()

        // Playback.
        sleepTimer = pref<Preference>("sleep_timer").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.SLEEP_TIMER); true }
        }
        together = pref<Preference>("listen_together").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.LISTEN_TOGETHER); true }
        }
        sound = pref<Preference>("sound").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.SOUND); true }
        }
        playSpeed = pref<SliderRowPreference>("play_speed").apply {
            slide(SPEED_STEPS, { PlaySpeedSheet.label(ctx, speedAt(it)) }) { ctx.graph.playbackActions.setSpeed(speedAt(it)) }
        }
        crossfade = pref<SliderRowPreference>("crossfade").apply {
            slide(MAX_CROSSFADE, { crossfadeLabel(ctx, it) }) { settings[Keys.CROSSFADE_SECONDS] = it }
        }
        skipSilence = switch("skip_silence", Keys.SKIP_SILENCE)
        bluetoothStart = switch("bluetooth_start", Keys.BLUETOOTH_STARTS_MUSIC)
        autoplay = switch("autoplay", Keys.AUTOPLAY)
        preferSongs = switch("prefer_songs", Keys.PREFER_AUDIO_VERSIONS)
        audioQuality = pref<Preference>("audio_quality").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.AUDIO_QUALITY); true }
        }
        downloads = pref<Preference>("downloads").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.DOWNLOADS); true }
        }
        lockScreen = switch("lock_screen", Keys.LOCK_SCREEN_CONTROLS)

        // Lyrics.
        lyrics = pref<Preference>("lyrics").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.LYRICS); true }
        }

        // Playlists.
        queue = pref<Preference>("queue").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.QUEUE); true }
        }
        managePlaylists = pref<Preference>("manage_playlists").apply {
            setOnPreferenceClickListener {
                startActivity(MainActivity.managePlaylists(ctx))
                true
            }
        }
        pref<Preference>("storage").setOnPreferenceClickListener {
            SettingsActivity.open(requireActivity(), SettingsActivity.Page.STORAGE)
            true
        }

        // General.
        darkMode = pref<ChoicePreference>("dark_mode").apply {
            offer(
                listOf(ThemeModes.SYSTEM, ThemeModes.DARK, ThemeModes.LIGHT),
                listOf(R.string.settings_dark_mode_system, R.string.settings_dark_mode_on, R.string.settings_dark_mode_off).map(::getString),
                settings[Keys.THEME_MODE],
            ) { mode ->
                settings[Keys.THEME_MODE] = mode
                ThemeMode.apply(settings[Keys.THEME_MODE])
            }
        }
        barMatchesSong = switch("bar_matches_song", Keys.BAR_MATCHES_SONG)
        movingBackground = switch("moving_background", Keys.MOVING_BACKGROUND)
        searchAtBottom = switch("search_at_bottom", Keys.SEARCH_AT_BOTTOM)
        manageTabs = pref<Preference>("manage_tabs").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SubPages.open(requireActivity(), Intent(ctx, ManageTabsActivity::class.java)); true }
        }
        language = pref<Preference>("language").apply {
            isVisible = AppLanguage.SUPPORTED.size > 1
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { openLanguage(); true }
        }
        scrobbling = pref<Preference>("scrobbling").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener {
                startActivity(SettingsActivity.intent(requireContext(), SettingsActivity.Page.SCROBBLING))
                true
            }
        }
        youtubeAccount = pref<Preference>("account_youtube").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.YOUTUBE_ACCOUNT); true }
        }
        releaseAlerts = switch("release_alerts", Keys.RELEASE_ALERTS).apply {
            setOnPreferenceChangeListener { _, on ->
                settings[Keys.RELEASE_ALERTS] = on as Boolean
                if (on) askForNotifications()
                true
            }
        }
        dailyBrief = switch("daily_brief", Keys.DAILY_BRIEF).apply {
            // Before Android 16 nothing but the player itself can be on the lock screen like this.
            isVisible = LiveLyricsNotification.possible()
            setOnPreferenceChangeListener { _, on ->
                settings[Keys.DAILY_BRIEF] = on as Boolean
                if (on) {
                    askForNotifications(live = true)
                    showBrief()
                }
                true
            }
        }
        appUpdate = pref<Preference>("app_update").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.UPDATE); true }
        }
        pref<Preference>("report").setOnPreferenceClickListener {
            SettingsActivity.open(requireActivity(), SettingsActivity.Page.REPORT)
            true
        }
        pref<Preference>("about").setOnPreferenceClickListener {
            SettingsActivity.open(requireActivity(), SettingsActivity.Page.ABOUT)
            true
        }
        preferenceScreen.addBottomInset()
        refreshLanguage()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val tabs = TabSettings(settings)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    tabs.flow.collect { arrangement ->
                        manageTabs.summary = arrangement.visible.joinToString(", ") { getString(it.labelRes) }
                        // Manage playlists opens the Playlists tab: offered while the tab is shown.
                        managePlaylists.isVisible = MainTab.PLAYLISTS in arrangement.visible
                    }
                }
                launch { settings.flow(Keys.THEME_MODE).collect { darkMode.show(it) } }
                launch {
                    val quietVoice = requireContext().graph.runtime.flow(SoundRuntime.QUIET_VOICE)
                    combine(SoundSettings.flow(settings, quietVoice), settings.flow(Keys.SOUND_PRESET), settings.flow(Keys.PITCH)) { now, _, _ -> now.quietVoice }
                        .collect { sound.summary = SoundFragment.summary(requireContext(), settings, it) }
                }
                launch { settings.flow(Keys.PLAY_SPEED).collect { playSpeed.show(speedStep(it), PlaySpeedSheet.label(requireContext(), it)) } }
                launch { settings.flow(Keys.CROSSFADE_SECONDS).collect { crossfade.show(it) } }
                launch { settings.flow(Keys.SKIP_SILENCE).collect { skipSilence.isChecked = it } }
                launch { settings.flow(Keys.BLUETOOTH_STARTS_MUSIC).collect { bluetoothStart.isChecked = it } }
                launch { settings.flow(Keys.AUTOPLAY).collect { autoplay.isChecked = it } }
                launch { settings.flow(Keys.PREFER_AUDIO_VERSIONS).collect { preferSongs.isChecked = it } }
                launch {
                    requireContext().graph.accounts.state.collect { state ->
                        preferSongs.isEnabled = state is AccountState.SignedIn
                        preferSongs.summary = getString(
                            if (state is AccountState.SignedIn) R.string.settings_prefer_songs_summary else R.string.settings_prefer_songs_signed_out,
                        )
                    }
                }
                launch { settings.flow(Keys.LOCK_SCREEN_CONTROLS).collect { lockScreen.isChecked = it } }
                launch { settings.flow(Keys.BAR_MATCHES_SONG).collect { barMatchesSong.isChecked = it } }
                launch { settings.flow(Keys.MOVING_BACKGROUND).collect { movingBackground.isChecked = it } }
                launch { settings.flow(Keys.RELEASE_ALERTS).collect { releaseAlerts.isChecked = it } }
                launch { settings.flow(Keys.DAILY_BRIEF).collect { dailyBrief.isChecked = it } }
                launch {
                    requireContext().graph.updates.state.collect { state ->
                        appUpdate.summary = (state as? UpdateCenter.State.Newer)?.let { getString(R.string.update_available, it.update.version) }
                            ?: getString(R.string.about_version, BuildConfig.VERSION_NAME)
                    }
                }
                launch { settings.flow(Keys.SEARCH_AT_BOTTOM).collect { searchAtBottom.isChecked = it } }
                launch {
                    DownloadsSettingsFragment.rowSummaries(requireContext(), requireContext().graph.downloadsPort, settings).collect { downloads.summary = it }
                }
                launch { settings.flow(Keys.LYRICS_SOURCES).collect { lyrics.summary = LyricsSettingsFragment.sourcesSummary(requireContext(), it) } }
                launch {
                    combine(settings.flow(Keys.STREAM_QUALITY_WIFI), settings.flow(Keys.STREAM_QUALITY_MOBILE)) { wifi, mobile -> wifi to mobile }
                        .collect { (wifi, mobile) ->
                            audioQuality.summary = getString(
                                R.string.settings_audio_quality_summary,
                                getString(AudioQualityFragment.nameOf(wifi)),
                                getString(AudioQualityFragment.nameOf(mobile)).replaceFirstChar { it.lowercase() },
                            )
                        }
                }
                launch { settings.flow(Keys.QUEUE_ON_TAP).collect { queue.summary = getString(QueueSettingsFragment.onTapLabel(it)) } }
                launch { followSleepTimer() }
                launch { requireContext().graph.accounts.state.collect { youtubeAccount.summary = accountSummary(it) } }
                launch {
                    requireContext().graph.party.state.map { if (it.inParty) it.members.size else 0 }.distinctUntilChanged().collect { count ->
                        together.summary = if (count == 0) getString(R.string.listen_together_off) else resources.getQuantityString(R.plurals.listen_together_people, count, count)
                    }
                }
                launch {
                    val scrobbler = requireContext().graph.scrobbler
                    scrobbler.load()
                    scrobbler.logins.collect { logins ->
                        val names = ScrobbleSiteId.entries.filter { logins.of(it) != null }
                            .map { getString(if (it == ScrobbleSiteId.LASTFM) R.string.scrobble_lastfm else R.string.scrobble_listenbrainz) }
                        scrobbling.summary = names.joinToString(", ").ifEmpty { getString(R.string.scrobble_signed_out) }
                    }
                }
            }
        }
    }

    /** The YouTube Music row's value: the identity in use, Sign in again, or Not signed in. */
    private fun accountSummary(state: AccountState): CharSequence? = when (state) {
        AccountState.Restoring -> null
        AccountState.SignedOut -> getString(R.string.account_not_signed_in)
        is AccountState.Expired -> getString(R.string.account_sign_in_again)
        is AccountState.SignedIn -> state.profile.name.ifBlank { state.account.name }
    }

    override fun onResume() {
        super.onResume()
        // The language can change outside the app (Android's per-app language page).
        refreshLanguage()
    }

    private fun refreshLanguage() {
        language.summary = AppLanguage.label(AppLanguage.current(), getString(R.string.settings_language_same_as_phone))
    }

    /**
     * Android 13 and later have a per-app language page of their own (Settings > Apps > OneMusic > Language), which One UI apps open
     * from their Language row; below 13, or where a phone lacks that page, a choice dialog here.
     */
    private fun openLanguage() {
        val activity = requireActivity()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val system = Intent(Settings.ACTION_APP_LOCALE_SETTINGS).setData(Uri.fromParts("package", activity.packageName, null))
            try {
                startActivity(system)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall through to the dialog.
            }
        }
        val tags = listOf<String?>(null) + AppLanguage.SUPPORTED
        val sameAsPhone = getString(R.string.settings_language_same_as_phone)
        val names = tags.map { AppLanguage.label(it, sameAsPhone) }.toTypedArray()
        OneDialog(activity)
            .setTitle(R.string.settings_language)
            .setSingleChoiceItems(names, tags.indexOf(AppLanguage.current()).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                AppLanguage.set(tags[which])
                refreshLanguage()
            }
            .show()
    }

    /** The sleep timer's value: Off, the time left (every second while it runs), or after which song. */
    private suspend fun followSleepTimer() {
        val timer = requireContext().graph.sleepTimer
        combine(timer.deadline, timer.tracksLeft, timer.afterQueue, ::Triple).collectLatest { (deadline, songs, queue) ->
            when {
                songs == 1 -> sleepTimer.summary = getString(R.string.settings_sleep_timer_after_song)
                songs != null -> sleepTimer.summary = resources.getQuantityString(R.plurals.now_playing_sleep_songs, songs, songs)
                queue -> sleepTimer.summary = getString(R.string.settings_sleep_timer_after_queue)
                deadline == null -> sleepTimer.summary = getString(R.string.settings_sleep_timer_off)
                else -> while (true) {
                    val left = timer.remainingMs() ?: break
                    sleepTimer.summary = getString(R.string.settings_sleep_timer_in, PlayerTime.format(left + 999))
                    delay(1000 - left % 1000)
                }
            }
        }
    }

    /** The first one at once: the listener sees what they asked for. */
    private fun showBrief() {
        val app = requireContext().applicationContext
        app.graph.appScope.launch { DailyBrief.showFirst(app) }
    }

    /** Alerts are notifications: Android's prompt while it still shows one, its settings page after that. [live]: those have a switch of their own there. */
    private fun askForNotifications(live: Boolean = false) {
        val device = requireContext().graph.device
        when (Permissions.notifications(requireActivity(), device)) {
            Access.ALLOWED -> if (live && !NotificationManagerCompat.from(requireContext()).canPostPromotedNotifications()) saysNotificationsAreOff()
            Access.ASK -> {
                Permissions.beforeAsking(requireActivity(), device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS)
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Access.OPEN_SETTINGS -> saysNotificationsAreOff()
        }
    }

    private fun saysNotificationsAreOff() {
        val at = view ?: return
        Snackbar.make(at, R.string.releases_blocked, Snackbar.LENGTH_LONG)
            .setAction(R.string.releases_allow) { Permissions.openNotificationSettings(at.context) }
            .lit().show()
    }

    /** A switch bound to [key] (its state follows the store while the page shows). */
    private fun switch(row: String, key: BooleanKey): TwoStatePreference = pref<TwoStatePreference>(row).apply {
        isChecked = settings[key]
        setOnPreferenceChangeListener { _, v ->
            settings[key] = v as Boolean
            true
        }
    }

    private fun <T : Preference> pref(key: String): T = requireNotNull(findPreference(key)) { "no row $key" }

    companion object {
        /** Play speed's steps: tenths, from 0.5x to 2x. The player's own sheet has finer ones; a speed between two steps is said as it is. */
        const val SPEED_STEPS = 15
        const val MAX_CROSSFADE = 12

        fun speedAt(step: Int): Float = (step + 5) / 10f

        fun speedStep(speed: Float): Int = (speed * 10).roundToInt() - 5

        /** "Off", or "6 seconds". */
        fun crossfadeLabel(context: Context, seconds: Int): String =
            if (seconds == 0) context.getString(R.string.settings_crossfade_off)
            else context.resources.getQuantityString(R.plurals.settings_crossfade_seconds, seconds, seconds)
    }
}
