package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadStore
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.DownloadLocations
import com.fahadali.onemusic.engine.settings.DownloadQualities
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.settings.SmartLimits
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.ui.downloads.DownloadsViewModel
import com.fahadali.onemusic.ui.downloads.Sizes
import com.fahadali.onemusic.ui.permissions.MusicFolder
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Downloads (res/xml/prefs_downloads.xml): Offline mode (only music on this phone: nothing streamed or downloaded);
 * Download using Wi-Fi only; the quality (Normal, AAC at about 1 MB a minute; High, Opus at about 1.2 MB a minute); where downloads go
 * (the Music folder, where other apps play them and they outlive the app, or only in OneMusic: changing it offers to move the
 * downloads already made, "Move 86 downloads?", in the background); Smart downloads (its own page); and Manage downloads (the
 * Downloads page, with what the downloads take). Every row reads and writes the settings store and follows it.
 */
class DownloadsSettingsFragment : SettingsPageFragment() {

    private val settings: SettingsStore get() = requireContext().graph.settings

    private lateinit var offlineMode: TwoStatePreference
    private lateinit var wifiOnly: TwoStatePreference
    private lateinit var quality: Preference
    private lateinit var location: Preference
    private lateinit var smart: Preference
    private lateinit var manage: Preference

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_downloads)
        val device = requireContext().graph.device
        offlineMode = requireNotNull(findPreference<TwoStatePreference>("offline_mode")).apply {
            isChecked = device[DeviceKeys.OFFLINE_MODE]
            setOnPreferenceChangeListener { _, v ->
                device[DeviceKeys.OFFLINE_MODE] = v as Boolean
                true
            }
        }
        wifiOnly = requireNotNull(findPreference<TwoStatePreference>("download_wifi_only")).apply {
            isChecked = settings[Keys.DOWNLOAD_WIFI_ONLY]
            setOnPreferenceChangeListener { _, v ->
                settings[Keys.DOWNLOAD_WIFI_ONLY] = v as Boolean
                true
            }
        }
        quality = requireNotNull(findPreference<Preference>("download_quality")).apply {
            setSummaryUpdatable(true)
            summary = getString(qualityName(settings[Keys.DOWNLOAD_QUALITY]))
            setOnPreferenceClickListener { chooseQuality(); true }
        }
        location = requireNotNull(findPreference<Preference>("download_location")).apply {
            setSummaryUpdatable(true)
            summary = locationSummary(requireContext(), settings[Keys.DOWNLOAD_LOCATION])
            setOnPreferenceClickListener { chooseLocation(); true }
        }
        smart = requireNotNull(findPreference<Preference>("smart_downloads")).apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { SettingsActivity.open(requireActivity(), SettingsActivity.Page.SMART_DOWNLOADS); true }
        }
        manage = requireNotNull(findPreference<Preference>("manage_downloads")).apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { DownloadsPageFragment.open(requireActivity()); true }
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val downloads = requireContext().graph.downloadsPort
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { requireContext().graph.device.flow(DeviceKeys.OFFLINE_MODE).collect { offlineMode.isChecked = it } }
                launch { settings.flow(Keys.DOWNLOAD_WIFI_ONLY).collect { wifiOnly.isChecked = it } }
                launch { settings.flow(Keys.DOWNLOAD_QUALITY).collect { quality.summary = getString(qualityName(it)) } }
                launch { settings.flow(Keys.DOWNLOAD_LOCATION).collect { location.summary = locationSummary(requireContext(), it) } }
                launch {
                    combine(settings.flow(Keys.SMART_DOWNLOADS), settings.flow(Keys.SMART_DOWNLOADS_LIMIT)) { on, limit ->
                        smartSummary(requireContext(), on, limit)
                    }.collect { smart.summary = it }
                }
                launch { usage(downloads).collect { (count, bytes) -> manage.summary = usageSummary(requireContext(), count, bytes) } }
            }
        }
    }

    /** Normal (AAC) or High (Opus, AAC when a song has none). */
    private fun chooseQuality() {
        val ctx = requireContext()
        val qualities = listOf(DownloadQualities.NORMAL, DownloadQualities.HIGH)
        val items = arrayOf<CharSequence>(
            AudioQualityFragment.choiceText(ctx, getString(R.string.downloads_settings_quality_normal), getString(R.string.downloads_settings_quality_normal_description)),
            AudioQualityFragment.choiceText(ctx, getString(R.string.downloads_settings_quality_high), getString(R.string.downloads_settings_quality_high_description)),
        )
        OneDialog(ctx)
            .setTitle(R.string.downloads_settings_quality)
            .setSingleChoiceItems(items, qualities.indexOf(settings[Keys.DOWNLOAD_QUALITY]).coerceAtLeast(0)) { dialog, which ->
                settings[Keys.DOWNLOAD_QUALITY] = qualities[which]
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * The place for downloads. With downloads already made in the other place: "Move 86 downloads?" (Move, off the main thread
     * through the app's scope so leaving the page does not stop it; or New only, which leaves them where they are).
     */
    private fun chooseLocation() {
        val ctx = requireContext()
        val places = DownloadLocations.ALL
        val items = places.map { AudioQualityFragment.choiceText(ctx, getString(locationName(it)), getString(locationDescription(it))) }.toTypedArray()
        OneDialog(ctx)
            .setTitle(R.string.downloads_settings_location)
            .setSingleChoiceItems(items, places.indexOf(settings[Keys.DOWNLOAD_LOCATION]).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                val place = places[which]
                if (place == settings[Keys.DOWNLOAD_LOCATION]) return@setSingleChoiceItems
                settings[Keys.DOWNLOAD_LOCATION] = place
                if (place == DownloadLocations.MUSIC) MusicFolder.ask(requireActivity()) { if (view != null) offerMove(place) } else offerMove(place)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun offerMove(place: String) {
        val graph = requireContext().graph
        val to = DownloadStore.Location.of(place)
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { graph.downloadsPort.movableTo(to) }
            if (count == 0 || !isAdded) return@launch
            val app = requireContext().applicationContext
            OneDialog(requireContext())
                .setTitle(resources.getQuantityString(R.plurals.downloads_move_title, count, count))
                .setMessage(if (to == DownloadStore.Location.APP) R.string.downloads_move_to_app else R.string.downloads_move_to_music)
                .setNegativeButton(R.string.downloads_move_new_only, null)
                .setPositiveButton(R.string.downloads_move) { _, _ ->
                    graph.appScope.launch {
                        val moved = graph.downloadsPort.move(to)
                        if (moved > 0) {
                            withContext(Dispatchers.Main) {
                                val said = app.resources.getQuantityString(R.plurals.downloads_moved, moved, moved)
                                // The page may be closed by then.
                                view?.snack(said) ?: Toast.makeText(app, said, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .show()
        }
    }

    companion object {
        @StringRes
        fun qualityName(quality: String): Int =
            if (quality == DownloadQualities.HIGH) R.string.downloads_settings_quality_high else R.string.downloads_settings_quality_normal

        @StringRes
        fun locationName(place: String): Int =
            if (place == DownloadLocations.APP) R.string.downloads_settings_location_app else R.string.downloads_settings_location_music

        @StringRes
        fun locationDescription(place: String): Int =
            if (place == DownloadLocations.APP) R.string.downloads_settings_location_app_description
            else R.string.downloads_settings_location_music_description

        /** "Music folder (OneMusic). Other apps can play them. Kept if you uninstall." */
        fun locationSummary(context: Context, place: String): String = context.getString(
            R.string.downloads_settings_location_summary,
            context.getString(locationName(place)),
            context.getString(locationDescription(place)),
        )

        /** The Smart downloads row: "Off", or "On · up to 2 GB". */
        fun smartSummary(context: Context, on: Boolean, limit: String): String =
            if (!on) context.getString(R.string.smart_downloads_row_off)
            else context.getString(R.string.smart_downloads_row_on, Sizes.short(SmartLimits.bytes(limit)))

        /** How many songs are downloaded and the bytes they take, as the downloads change. */
        fun usage(downloads: DownloadsViewModel.DownloadsPort): Flow<Pair<Int, Long>> =
            downloads.snapshot.map { snapshot ->
                val present = snapshot.songs.values.filter { !it.missing }
                present.size to present.sumOf { it.sizeBytes }
            }.distinctUntilChanged()

        /** "86 songs · 1.4 GB" */
        fun usageSummary(context: Context, count: Int, bytes: Long): String = if (count == 0) context.getString(R.string.settings_downloads_none) else context.getString(
            R.string.downloads_settings_manage_summary,
            context.resources.getQuantityString(R.plurals.downloads_songs, count, count),
            Sizes.short(bytes),
        )

        /** Settings' Downloads row: "1.4 GB · Wi-Fi only". */
        fun rowSummary(context: Context, bytes: Long, wifiOnly: Boolean): String = context.getString(
            R.string.settings_downloads_summary,
            if (bytes <= 0L) context.getString(R.string.settings_downloads_none) else Sizes.short(bytes),
            context.getString(if (wifiOnly) R.string.settings_downloads_wifi_only_short else R.string.settings_downloads_any_network_short),
        )

        /** [rowSummary] as the downloads and Wi-Fi only change. */
        fun rowSummaries(context: Context, downloads: DownloadsViewModel.DownloadsPort, settings: SettingsStore): Flow<String> =
            combine(usage(downloads), settings.flow(Keys.DOWNLOAD_WIFI_ONLY)) { (_, bytes), wifi -> rowSummary(context, bytes, wifi) }
    }
}
