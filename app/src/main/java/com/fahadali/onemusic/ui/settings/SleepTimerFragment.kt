package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.SleepTimer
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.now.PlayerTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Settings > Sleep timer (res/xml/prefs_sleep_timer.xml), also opened from the player's menu: stop the music after this song, after a
 * number of songs, when the queue ends, after a quarter of an hour up to an hour, or after a time of your own (Custom: hour and minute
 * wheels, [SleepLengthDialog]). A tap sets the timer and closes the page, as in One UI. The row that is on says when the music stops;
 * while the time runs, five minutes more are a tap away. The playback service runs the timer ([SleepTimer]); this only sets it.
 */
class SleepTimerFragment : SettingsPageFragment(), SleepLengthDialog.Listener {

    private val timer: SleepTimer get() = requireContext().graph.sleepTimer

    private lateinit var off: RadioRowPreference
    private lateinit var afterSong: RadioRowPreference
    private lateinit var afterSongs: SongCountPreference
    private lateinit var afterQueue: RadioRowPreference
    private lateinit var presets: List<Pair<Int, RadioRowPreference>>
    private lateinit var custom: RadioRowPreference
    private lateinit var more: Preference
    private lateinit var fade: TwoStatePreference

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_sleep_timer)
        val settings = requireContext().graph.settings
        off = choice("sleep_off") { timer.cancel() }
        afterSong = choice("sleep_after_song") { timer.startAfterTrack() }
        afterSongs = choice("sleep_after_songs") { timer.startAfterTrack(afterSongs.count) }
        afterSongs.count = savedInstanceState?.getInt(KEY_SONGS) ?: timer.tracksLeft.value?.takeIf { it > 1 } ?: DEFAULT_SONGS
        // The timer already counts songs: it counts this many from now on.
        afterSongs.counted = { if ((timer.tracksLeft.value ?: 0) > 1) timer.startAfterTrack(it) }
        afterQueue = choice("sleep_after_queue") { timer.startAfterQueue() }
        presets = SleepTimer.PRESETS.map { minutes ->
            minutes to choice<RadioRowPreference>("sleep_$minutes") { timer.start(minutes) }.apply {
                if (minutes != 60) title = resources.getQuantityString(R.plurals.sleep_timer_minutes, minutes, minutes)
            }
        }
        custom = row<RadioRowPreference>("sleep_custom").apply {
            setOnPreferenceChangeListener { _, _ -> false.also { askLength() } }
            // Chosen already, a tap asks for another length.
            setOnPreferenceClickListener { if (isChecked) askLength(); true }
        }
        more = row<Preference>("sleep_more").apply {
            title = getString(R.string.sleep_timer_extend_label, SleepTimer.EXTEND_MINUTES)
            setOnPreferenceClickListener {
                timer.extend(SleepTimer.EXTEND_MINUTES)
                true
            }
        }
        fade = row<TwoStatePreference>("sleep_fade_out").apply {
            isChecked = settings[Keys.SLEEP_TIMER_FADE_OUT]
            setOnPreferenceChangeListener { _, on -> settings[Keys.SLEEP_TIMER_FADE_OUT] = on as Boolean; true }
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val settings = requireContext().graph.settings
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { settings.flow(Keys.SLEEP_TIMER_FADE_OUT).collect { fade.isChecked = it } }
                launch {
                    combine(timer.deadline, timer.minutes, timer.tracksLeft, timer.afterQueue) { _, minutes, songs, queue -> Triple(minutes, songs, queue) }
                        .collectLatest { (minutes, songs, queue) -> show(minutes, songs, queue) }
                }
            }
        }
    }

    /** Marks what the timer waits for and, while the time runs, says how much of it is left. */
    private suspend fun show(minutes: Int?, songs: Int?, queue: Boolean) {
        val own = minutes?.takeIf { it !in SleepTimer.PRESETS }
        songs?.takeIf { it > 1 }?.let { afterSongs.count = it }
        off.isChecked = minutes == null && songs == null && !queue
        afterSong.isChecked = songs == 1
        afterSongs.isChecked = songs != null && songs > 1
        afterQueue.isChecked = queue
        for ((length, row) in presets) row.isChecked = length == minutes
        custom.isChecked = own != null
        more.isVisible = minutes != null
        val timed = presets.map { it.second } + custom
        val on = timed.firstOrNull { it.isChecked }
        for (row in timed) if (row !== on) row.summary = null
        while (on != null) {
            val left = timer.remainingMs() ?: break
            val time = getString(R.string.sleep_timer_stops_in, PlayerTime.format(left + 999))
            on.summary = if (own == null) time else getString(R.string.sleep_timer_own_stops, length(requireContext(), own), time)
            delay(TICK_MS - left % TICK_MS)
        }
    }

    private fun askLength() {
        if (childFragmentManager.findFragmentByTag(SleepLengthDialog.TAG) != null) return
        SleepLengthDialog.of(timer.minutes.value?.takeIf { it !in SleepTimer.PRESETS } ?: DEFAULT_CUSTOM_MINUTES)
            .show(childFragmentManager, SleepLengthDialog.TAG)
    }

    /** No time at all is the timer turned off. */
    override fun onSleepLength(minutes: Int) {
        if (minutes > 0) timer.start(minutes) else timer.cancel()
        activity?.finish()
    }

    /** A row whose tap sets the timer and closes the page. */
    private fun <T : RadioRowPreference> choice(key: String, set: () -> Unit): T = row<T>(key).apply {
        setOnPreferenceChangeListener { _, _ ->
            set()
            activity?.finish()
            true
        }
    }

    private fun <T : Preference> row(key: String): T = requireNotNull(findPreference<T>(key)) { "no row $key" }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::afterSongs.isInitialized) outState.putInt(KEY_SONGS, afterSongs.count)
    }

    companion object {
        private const val KEY_SONGS = "sleep:songs"
        private const val DEFAULT_SONGS = 3
        private const val DEFAULT_CUSTOM_MINUTES = 90
        private const val TICK_MS = 1_000L

        /** A length in words: "1 hr 30 min", "2 hr", "45 min". */
        fun length(context: Context, minutes: Int): String {
            val h = minutes / 60
            val m = minutes % 60
            return when {
                h == 0 -> context.getString(R.string.sleep_timer_only_minutes, m)
                m == 0 -> context.getString(R.string.sleep_timer_hours, h)
                else -> context.getString(R.string.sleep_timer_hours_minutes, h, m)
            }
        }
    }
}

/** "After 3 songs": a radio row with fewer and more at its end. */
class SongCountPreference @JvmOverloads constructor(context: Context, attrs: android.util.AttributeSet? = null) : RadioRowPreference(context, attrs) {

    /** Hears a new number of songs. */
    var counted: (Int) -> Unit = {}

    var count: Int = 2
        set(value) {
            field = value.coerceIn(2, SleepTimer.MAX_TRACKS)
            title = context.resources.getQuantityString(R.plurals.sleep_timer_after_songs, field, field)
        }

    init {
        layoutResource = R.layout.pref_radio_row_count
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        for ((id, by) in listOf(R.id.count_less to -1, R.id.count_more to 1)) holder.findViewById(id)?.apply {
            background = ThemeColors.roundedRipple(context, BUTTON_RADIUS_DP)
            setOnClickListener {
                val before = count
                count += by
                if (count == before) return@setOnClickListener
                Haptics.tick(it)
                counted(count)
            }
        }
    }

    private companion object {
        const val BUTTON_RADIUS_DP = 24f
    }
}
