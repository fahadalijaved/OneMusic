package com.fahadali.onemusic.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.R
import com.fahadali.onemusic.brief.DailyBrief
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.playback.stream.StreamQuality
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.playback.PauseFade
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.settings.ThemeModes
import com.fahadali.onemusic.engine.sound.SoundRuntime
import com.fahadali.onemusic.engine.sound.SoundSettings
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.lyrics.LiveLyricsNotification
import com.fahadali.onemusic.ui.common.AppLanguage
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.ThemeMode
import com.fahadali.onemusic.ui.common.lit
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.player.now.PlayerAction
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.player.now.PlaySpeedSheet
import com.fahadali.onemusic.ui.player.now.PlayerTime
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import com.fahadali.onemusic.ui.shell.ManageTabsActivity
import com.fahadali.onemusic.ui.shell.TabSettings
import com.fahadali.onemusic.ui.sound.SoundFragment
import com.fahadali.onemusic.update.UpdateCenter
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A settings category. Only the open page binds its controls and observes the app's settings store. */
class SettingsFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    /** Android's answer after the alerts were switched on. */
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Permissions.afterAnswer(requireActivity(), requireContext().graph.device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS, granted)
        if (!granted) saysNotificationsAreOff() else if (settings[Keys.DAILY_BRIEF]) showBrief()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        when (val page = (requireActivity() as SettingsActivity).page) {
            Page.PLAYBACK -> playback()
            Page.AUDIO -> audio()
            Page.PLAYER -> player()
            Page.DISPLAY -> display()
            Page.NOTIFICATIONS_UPDATES -> notificationsAndUpdates()
            else -> error("No settings category for $page")
        }
        preferenceScreen.addBottomInset()
    }

    private fun playback() {
        inflateScreen(R.xml.prefs_playback)
        val ctx = requireContext()
        val sleepTimer = destination("sleep_timer", Page.SLEEP_TIMER)
        val together = destination("listen_together", Page.LISTEN_TOGETHER)
        val playSpeed = pref<SliderRowPreference>("play_speed").apply {
            slide(SPEED_STEPS, { PlaySpeedSheet.label(ctx, speedAt(it)) }) { ctx.graph.playbackActions.setSpeed(speedAt(it)) }
        }
        switch("bluetooth_start", Keys.BLUETOOTH_STARTS_MUSIC)
        switch("autoplay", Keys.AUTOPLAY)
        switch("home_show_videos", Keys.HOME_SHOW_VIDEOS)
        val preferSongs = switch("prefer_songs", Keys.PREFER_AUDIO_VERSIONS)
        watch {
            launch { followSleepTimer(sleepTimer) }
            launch { settings.flow(Keys.PLAY_SPEED).collect { playSpeed.show(speedStep(it), PlaySpeedSheet.label(ctx, it)) } }
            launch {
                ctx.graph.accounts.state.collect { state ->
                    preferSongs.isEnabled = state is AccountState.SignedIn
                    preferSongs.summary = getString(
                        if (state is AccountState.SignedIn) R.string.settings_prefer_songs_summary else R.string.settings_prefer_songs_signed_out,
                    )
                }
            }
            launch {
                ctx.graph.party.state.map { if (it.inParty) it.members.size else 0 }.distinctUntilChanged().collect { count ->
                    together.summary = if (count == 0) getString(R.string.listen_together_off) else resources.getQuantityString(R.plurals.listen_together_people, count, count)
                }
            }
        }
    }

    private fun audio() {
        inflateScreen(R.xml.prefs_audio)
        val ctx = requireContext()
        val sound = destination("sound", Page.SOUND)
        for ((name, key) in listOf("quality_wifi" to Keys.STREAM_QUALITY_WIFI, "quality_mobile" to Keys.STREAM_QUALITY_MOBILE)) {
            val row = pref<ChoicePreference>(name)
            row.offer(StreamQuality.ALL, StreamQuality.ALL.map { getString(AudioQualityFragment.nameOf(it)) }, settings[key]) { settings[key] = it }
            watch {
                combine(settings.flow(key), settings.flow(Keys.PREMIUM_AUDIO), ::Pair).collect { (level, premium) ->
                    val label = getString(AudioQualityFragment.nameOf(level))
                    val data = getString(AudioQualityFragment.descriptionOf(level, premium))
                    row.show(level, "$label · $data")
                }
            }
        }
        switch("prefetch_mobile", Keys.PREFETCH_ON_MOBILE)
        watch { settings.flow(Keys.PREMIUM_AUDIO).collect { pref<Preference>("premium_footer").isVisible = !it } }
        switch("auto_mix", Keys.AUTO_MIX)
        val crossfade = pref<SliderRowPreference>("crossfade").apply {
            slide(MAX_CROSSFADE, { crossfadeLabel(ctx, it) }) { settings[Keys.CROSSFADE_SECONDS] = it }
        }
        switch("skip_silence", Keys.SKIP_SILENCE)
        val fade = pref<ChoicePreference>("pause_fade").apply {
            val names = listOf(R.string.settings_pause_fade_off, R.string.settings_pause_fade_short, R.string.settings_pause_fade_medium, R.string.settings_pause_fade_long)
            offer(listOf(NO_FADE) + PauseFade.LENGTHS.map(Long::toString), names.map(::getString), fadeChoice()) { length ->
                if (length != NO_FADE) settings[Keys.PAUSE_FADE_MS] = length.toInt()
                settings[Keys.PAUSE_FADE] = length != NO_FADE
            }
        }
        watch { combine(settings.flow(Keys.PAUSE_FADE), settings.flow(Keys.PAUSE_FADE_MS)) { _, _ -> fadeChoice() }.collect { fade.show(it) } }
        watch {
            launch { settings.flow(Keys.CROSSFADE_SECONDS).collect { crossfade.show(it) } }
            launch {
                val quietVoice = ctx.graph.runtime.flow(SoundRuntime.QUIET_VOICE)
                combine(SoundSettings.flow(settings, quietVoice), settings.flow(Keys.SOUND_PRESET), settings.flow(Keys.PITCH)) { now, _, _ -> now.quietVoice }
                    .collect { sound.summary = SoundFragment.summary(ctx, settings, it) }
            }
        }
    }

    /** The fade that is on, or the offered one nearest to it. */
    private fun fadeChoice(): String =
        if (!settings[Keys.PAUSE_FADE]) NO_FADE else PauseFade.LENGTHS.minBy { abs(it - settings[Keys.PAUSE_FADE_MS]) }.toString()

    private fun player() {
        inflateScreen(R.xml.prefs_player)
        pref<Preference>("player_menu").setOnPreferenceClickListener {
            val pinned = if (settings[Keys.PLAYER_ACTIONS]) PlayerAction.buttons(settings) else emptyList()
            val choices = PlayerAction.entries.filterNot { it in pinned }
            val hidden = settings[Keys.PLAYER_MENU_HIDDEN].toMutableSet()
            val shown = BooleanArray(choices.size) { choices[it].key !in hidden }
            OneDialog(requireContext())
                .setTitle(R.string.player_menu_items)
                .setMultiChoiceItems(choices.map { getString(it.title) }.toTypedArray(), shown) { _, i, checked ->
                    if (checked) hidden.remove(choices[i].key) else hidden.add(choices[i].key)
                }
                .setPositiveButton(android.R.string.ok) { _, _ -> settings[Keys.PLAYER_MENU_HIDDEN] = hidden.toList() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
        switch("player_rounded", Keys.PLAYER_ROUNDED)
        // One or the other: turning one on turns the other off.
        switch("player_large_cover", Keys.PLAYER_LARGE_COVER) { if (it) settings[Keys.PLAYER_FULL_COVER] = false }
        switch("player_full_cover", Keys.PLAYER_FULL_COVER) { if (it) settings[Keys.PLAYER_LARGE_COVER] = false }
        switch("song_light", Keys.SONG_LIGHT)
        for (key in Keys.playerSwitches) switch(key.name, key)
        switch("mini_now_bar", Keys.MINI_NOW_BAR)
        switch("mini_light", Keys.MINI_LIGHT)
        switch("bar_matches_song", Keys.BAR_MATCHES_SONG)
        switch("lock_screen", Keys.LOCK_SCREEN_CONTROLS)
    }

    private fun display() {
        inflateScreen(R.xml.prefs_display)
        val darkMode = pref<ChoicePreference>("dark_mode").apply {
            offer(
                listOf(ThemeModes.SYSTEM, ThemeModes.DARK, ThemeModes.LIGHT),
                listOf(R.string.settings_dark_mode_system, R.string.settings_dark_mode_on, R.string.settings_dark_mode_off).map(::getString),
                settings[Keys.THEME_MODE],
            ) { mode ->
                settings[Keys.THEME_MODE] = mode
                ThemeMode.apply(settings[Keys.THEME_MODE])
            }
        }
        switch("search_at_bottom", Keys.SEARCH_AT_BOTTOM)
        val manageTabs = pref<Preference>("manage_tabs").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener {
                SubPages.open(requireActivity(), Intent(requireContext(), ManageTabsActivity::class.java))
                true
            }
        }
        switch("hide_short", Keys.FILTER_SHORT_AUDIO)
        val hiddenFolders = pref<Preference>("hidden_folders").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { showHiddenFolders(); true }
        }
        pref<Preference>("language").apply {
            isVisible = AppLanguage.SUPPORTED.size > 1
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { openLanguage(); true }
        }
        watch {
            launch { settings.flow(Keys.THEME_MODE).collect { darkMode.show(it) } }
            launch {
                settings.flow(Keys.HIDDEN_FOLDERS).collect { folders ->
                    hiddenFolders.summary =
                        if (folders.isEmpty()) getString(R.string.storage_hidden_none)
                        else resources.getQuantityString(R.plurals.storage_hidden_count, folders.size, folders.size)
                }
            }
            launch {
                TabSettings(settings).flow.collect { arrangement ->
                    manageTabs.summary = arrangement.visible.joinToString(", ") { getString(it.labelRes) }
                }
            }
        }
    }

    private fun notificationsAndUpdates() {
        inflateScreen(R.xml.prefs_notifications_updates)
        switch("release_alerts", Keys.RELEASE_ALERTS).apply {
            setOnPreferenceChangeListener { _, on ->
                settings[Keys.RELEASE_ALERTS] = on as Boolean
                if (on) askForNotifications()
                true
            }
        }
        switch("daily_brief", Keys.DAILY_BRIEF).apply {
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
        val appUpdate = destination("app_update", Page.UPDATE)
        watch {
            requireContext().graph.updates.state.collect { state ->
                appUpdate.summary = (state as? UpdateCenter.State.Newer)?.let { getString(R.string.update_available, it.update.version) }
                    ?: getString(R.string.about_version, BuildConfig.VERSION_NAME)
            }
        }
    }

    /** The hidden folders, each ticked: untick one to show its songs again. */
    private fun showHiddenFolders() {
        val folders = settings[Keys.HIDDEN_FOLDERS]
        val builder = OneDialog(requireContext()).setTitle(R.string.storage_hidden_folders)
        if (folders.isEmpty()) {
            builder.setMessage(R.string.storage_hidden_empty).setPositiveButton(R.string.storage_done, null).show()
            return
        }
        val kept = BooleanArray(folders.size) { true }
        builder
            .setMultiChoiceItems(folders.map(::readable).toTypedArray(), kept) { _, which, checked -> kept[which] = checked }
            .setPositiveButton(R.string.storage_done) { _, _ ->
                settings[Keys.HIDDEN_FOLDERS] = folders.filterIndexed { i, _ -> kept[i] }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** A folder's path as a person reads it: the phone's storage left out ("/Music/Rock"). */
    private fun readable(path: String): String = path.removePrefix(PHONE_STORAGE).ifEmpty { "/" }

    private fun destination(row: String, page: Page, liveSummary: Boolean = true): Preference = pref<Preference>(row).apply {
        if (liveSummary) setSummaryUpdatable(true)
        setOnPreferenceClickListener {
            SettingsActivity.open(requireActivity(), page)
            true
        }
    }

    // Preferences are created once per fragment. Pause their observers when another page covers them.
    private fun watch(block: suspend CoroutineScope.() -> Unit) {
        lifecycleScope.launch { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED, block) }
    }

    override fun onResume() {
        super.onResume()
        // The language can change outside the app (Android's per-app language page).
        refreshLanguage()
    }

    private fun refreshLanguage() {
        findPreference<Preference>("language")?.summary = AppLanguage.label(AppLanguage.current(), getString(R.string.settings_language_same_as_phone))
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
    private suspend fun followSleepTimer(sleepTimer: Preference) {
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
    private fun switch(row: String, key: BooleanKey, also: (Boolean) -> Unit = {}): TwoStatePreference = pref<TwoStatePreference>(row).apply {
        isChecked = settings[key]
        watch { settings.flow(key).collect { isChecked = it } }
        setOnPreferenceChangeListener { _, v ->
            settings[key] = v as Boolean
            also(v)
            true
        }
    }

    private fun <T : Preference> pref(key: String): T = requireNotNull(findPreference(key)) { "no row $key" }

    companion object {
        /** Play speed's steps: tenths, from 0.5x to 2x. The player's own sheet has finer ones; a speed between two steps is said as it is. */
        const val SPEED_STEPS = 15
        const val MAX_CROSSFADE = 12
        private const val NO_FADE = "off"
        private const val PHONE_STORAGE = "/storage/emulated/0"

        fun speedAt(step: Int): Float = (step + 5) / 10f

        fun speedStep(speed: Float): Int = (speed * 10).roundToInt() - 5

        /** "Off", or "6 seconds". */
        fun crossfadeLabel(context: Context, seconds: Int): String =
            if (seconds == 0) context.getString(R.string.settings_crossfade_off)
            else context.resources.getQuantityString(R.plurals.settings_crossfade_seconds, seconds, seconds)
    }
}
