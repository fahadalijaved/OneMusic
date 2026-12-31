package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.os.Bundle
import android.text.format.DateUtils
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.settings.SmartLimits
import com.fahadali.onemusic.engine.settings.SmartSources
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.downloads.Sizes
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Settings > Downloads > Smart downloads (res/xml/prefs_smart_downloads.xml): the switch, what it keeps downloaded (Favourites, On
 * repeat, the playlists downloaded), the storage limit with what it holds now, when it last ran, and Update now (on Wi-Fi, without
 * waiting for a charger). The rows under the switch are greyed while it is off. Every row reads and writes the settings store.
 */
class SmartDownloadsSettingsFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var main: TwoStatePreference
    private lateinit var limit: ChoicePreference
    private lateinit var lastRun: Preference
    private lateinit var updateNow: Preference
    private val sources = ArrayList<Pair<TwoStatePreference, String>>()

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_smart_downloads)
        val graph = requireContext().graph
        main = requireNotNull(findPreference<TwoStatePreference>("smart_downloads")).apply {
            isChecked = settings[Keys.SMART_DOWNLOADS]
            setOnPreferenceChangeListener { _, v ->
                graph.setSmartDownloads(v as Boolean)
                true
            }
        }
        source("source_favorites", SmartSources.FAVORITES)
        source("source_on_repeat", SmartSources.ON_REPEAT)
        source("source_followed", SmartSources.FOLLOWED)
        // A lower limit than what is held deletes nothing: Smart downloads only stops adding.
        limit = requireNotNull(findPreference<ChoicePreference>("smart_limit")).apply {
            offer(SmartLimits.ALL, SmartLimits.ALL.map { Sizes.short(SmartLimits.bytes(it)) }, settings[Keys.SMART_DOWNLOADS_LIMIT]) { settings[Keys.SMART_DOWNLOADS_LIMIT] = it }
        }
        lastRun = requireNotNull(findPreference<Preference>("smart_last_run"))
        updateNow = requireNotNull(findPreference<Preference>("smart_update_now")).apply {
            setOnPreferenceClickListener {
                graph.downloadHost.runSmartNow(needsCharging = false)
                view?.snack(R.string.smart_downloads_update_queued)
                true
            }
        }
        enableRows(main.isChecked)
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val graph = requireContext().graph
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    settings.flow(Keys.SMART_DOWNLOADS).collect {
                        main.isChecked = it
                        enableRows(it)
                    }
                }
                launch {
                    settings.flow(Keys.SMART_DOWNLOADS_SOURCES).collect { on -> for ((row, word) in sources) row.isChecked = word in on }
                }
                launch {
                    val held = graph.downloadsPort.snapshot.map { snapshot ->
                        snapshot.songs.values.filter { it.origin == DownloadOrigin.SMART && !it.missing }.sumOf { it.sizeBytes }
                    }.distinctUntilChanged()
                    combine(settings.flow(Keys.SMART_DOWNLOADS_LIMIT), held) { cap, bytes -> cap to limitSummary(requireContext(), cap, bytes) }
                        .collect { (cap, line) -> limit.show(cap, line) }
                }
                launch { graph.device.flow(DeviceKeys.SMART_LAST_RUN).collect { lastRun.summary = lastRunText(requireContext(), it) } }
            }
        }
    }

    private fun source(row: String, word: String) {
        val pref = requireNotNull(findPreference<TwoStatePreference>(row)) { "no row $row" }
        pref.isChecked = word in settings[Keys.SMART_DOWNLOADS_SOURCES]
        pref.setOnPreferenceChangeListener { _, v ->
            val now = settings[Keys.SMART_DOWNLOADS_SOURCES].toMutableSet()
            if (v as Boolean) now += word else now -= word
            // Kept in the one order the key lists them in.
            settings[Keys.SMART_DOWNLOADS_SOURCES] = SmartSources.ALL.filter { it in now }
            true
        }
        sources += pref to word
    }

    private fun enableRows(on: Boolean) {
        for ((row, _) in sources) row.isEnabled = on
        limit.isEnabled = on
        lastRun.isEnabled = on
        updateNow.isEnabled = on
    }

    companion object {
        /** "Up to 2 GB · 340 MB used" */
        fun limitSummary(context: Context, limit: String, usedBytes: Long): String =
            context.getString(R.string.smart_downloads_limit_summary, Sizes.short(SmartLimits.bytes(limit)), Sizes.short(usedBytes))

        /** "Not yet", or the day and time of the last complete run. */
        fun lastRunText(context: Context, at: Long): String =
            if (at <= 0L) context.getString(R.string.smart_downloads_never)
            else DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
    }
}

/**
 * A row that says something and does nothing when tapped, in the normal text colours (SESL draws a row that cannot be tapped in
 * the accent colour); faded with the rest while disabled.
 */
class InfoPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {
    init {
        isSelectable = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.isClickable = false
        (holder.findViewById(android.R.id.title) as? TextView)?.setTextColor(ThemeColors.textPrimary(context))
        (holder.findViewById(android.R.id.summary) as? TextView)?.setTextColor(ThemeColors.textSecondary(context))
        holder.itemView.alpha = if (isEnabled) 1f else DISABLED_ALPHA
    }

    private companion object {
        const val DISABLED_ALPHA = 0.4f
    }
}
