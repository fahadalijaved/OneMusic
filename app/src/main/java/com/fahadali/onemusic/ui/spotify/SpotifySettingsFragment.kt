package com.fahadali.onemusic.ui.spotify

import android.os.Bundle
import android.view.View
import androidx.activity.addCallback
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.SwitchPreferenceCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabSettings
import com.fahadali.onemusic.ui.spotify.SpotifyScanService.Status
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class SpotifySettingsFragment : SpotifyPreferencePage(), SettingsActivity.Busy {
    private val model: SpotifyViewModel by activityViewModels()
    private val imports = SpotifyImportFlow(this)
    private val tabs by lazy { TabSettings(requireContext().graph.settings) }
    override val isBusy get() = model.state.value.let { it.loading || it.saving || it.preview != null } || imports.busy

    private var library: List<Pair<String, String>>? = null
    private var copies: List<Playlist>? = null
    private var review = false
    private val online = mutableListOf<Pair<Preference, String?>>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val back = requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, false) { model.reviewing(false) }
        arguments?.getString(SpotifyTabFragment.EXTRA_LINK)?.let { link ->
            arguments?.remove(SpotifyTabFragment.EXTRA_LINK)
            model.shared(link)
        }
        val graph = requireContext().graph
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    PlayerSources.receiverStatus.collect { updateConnect(it) }
                }
                combine(model.state, model.saved, tabs.flow, SpotifyScanService.status, graph.runtime.network) {
                    state, saved, arrangement, scan, network ->
                    render(state, saved.orEmpty(), arrangement.isOn(MainTab.SPOTIFY), scan, network == NetworkState.OFFLINE)
                    back.isEnabled = review && !state.saving
                }.collect {}
            }
        }
    }

    private fun updateConnect(status: String?) {
        findPreference<Preference>("connect")?.summary = status ?: getString(R.string.soloist_summary)
    }

    private fun render(state: SpotifyViewModel.State, saved: List<Playlist>, shown: Boolean, scan: Status, offline: Boolean) {
        val wasReviewing = review
        review = state.reviewing && (state.preview != null || state.loading || state.saving)
        if (review) {
            showReview(state)
            return
        }
        // Keep the same preferences (and scroll position) during progress, network and tab changes.
        val history = SpotifyHistory(requireContext().graph.device).status(requireContext())
        if (wasReviewing || library != state.library || copies != saved) {
            library = state.library
            copies = saved
            build(state, saved, history)
            updateConnect(PlayerSources.receiverStatus.value)
        }
        findPreference<Preference>("account_header")?.apply {
            title = history.account
            summary = history.checked
        }
        findPreference<Preference>("last_import")?.apply {
            title = history.imported
            summary = history.result
            isVisible = history.result != null && scan !is Status.Running && !state.loading
        }
        findPreference<SwitchPreferenceCompat>("spotify_tab")?.apply {
            isVisible = shown || saved.any { it.spotifyId != null && it.entries.isNotEmpty() } ||
                requireContext().graph.device[DeviceKeys.SPOTIFY_TAB_REVEALED]
            isChecked = shown
        }
        findPreference<Preference>("status")?.apply {
            isVisible = !state.loading && state.status != null
            title = state.status
        }
        val action = imports.banner(state, scan)
        findPreference<Preference>("pending")?.apply {
            isVisible = action != null
            if (action != null) {
                setTitle(action.action.labelRes)
                summary = action.message
                setOnPreferenceClickListener { imports.bannerAction(action.action); true }
            }
        }
        online.forEach { (row, detail) ->
            row.isEnabled = !offline && !state.loading && !state.saving && scan !is Status.Running
            row.summary = when {
                offline && row.key == "sync" -> getString(R.string.account_needs_network)
                row.key == "link" -> state.link ?: detail
                else -> detail
            }
        }
    }

    private fun build(state: SpotifyViewModel.State, saved: List<Playlist>, history: SpotifyHistory.Status) {
        online.clear()
        val screen = newScreen()
        screen.header(history.account, history.checked)
        screen.section(getString(R.string.spotify_import_group)) {
            row("status", "").isVisible = false
            row("pending", "") {}.isVisible = false
            networkRow("sync", getString(R.string.spotify_browse), getString(R.string.spotify_library_help)) {
                imports.browse(SpotifyBrowserActivity.LIBRARY)
            }
            networkRow("liked", getString(R.string.spotify_liked), getString(R.string.spotify_liked_info)) {
                imports.browse(SpotifyBrowserActivity.LIKED)
            }
            networkRow("link", getString(R.string.spotify_public), getString(R.string.spotify_public_info)) {
                imports.link(model.state.value.link.orEmpty())
            }
            row("last_import", history.imported, history.result)
        }
        if (imports.hasConnect) screen.section(getString(R.string.spotify_playback_group)) {
            row("connect", getString(R.string.soloist_title)) { imports.openConnect() }
        }
        val local = saved.filter { it.spotifyId != null }
        screen.section(getString(R.string.spotify_library)) {
            addPreference(SwitchPreferenceCompat(context).apply {
                key = "spotify_tab"
                setTitle(R.string.spotify_tab_visible)
                isPersistent = false
                isIconSpaceReserved = false
                setDefaultValue(tabs.current.isOn(MainTab.SPOTIFY))
                setOnPreferenceChangeListener { _, value ->
                    val changed = tabs.current.withTab(MainTab.SPOTIFY, value as Boolean)
                    tabs.save(changed)
                    changed.isOn(MainTab.SPOTIFY) == value
                }
            })
            if (local.isNotEmpty() || state.library.isNotEmpty()) {
                row("playlists", getString(R.string.spotify_manage)) {
                    imports.playlists(local, state.library)
                }
            }
            networkRow("account", getString(R.string.spotify_web_account)) { imports.account() }
            if (state.library.isNotEmpty()) {
                row("clear", getString(R.string.spotify_clear), danger = true) { imports.clearLibrary() }
            }
        }
        screen.addPreference(caption(getString(R.string.spotify_privacy) + " " + getString(R.string.spotify_web_help)))
        screen.addBottomInset()
        preferenceScreen = screen
    }

    private fun PreferenceGroup.networkRow(id: String, label: String, detail: String? = null, tap: () -> Unit) {
        online += row(id, label, detail, tap = tap) to detail
    }

    private fun showReview(state: SpotifyViewModel.State) {
        if (state.loading && findPreference<Preference>("progress") != null) {
            findPreference<Preference>("progress")?.title = state.status
            return
        }
        val screen = newScreen()
        var section: PreferenceGroup = screen
        imports.reviewRows(state).forEachIndexed { index, item ->
            if (item.title.isEmpty()) {
                screen.addPreference(caption(item.detail))
                section = screen
            } else {
                if (section === screen) section = group(null).also { screen.addPreference(it) }
                val id = if (state.loading && index == 0 && item.tap == null) "progress" else "match_$index"
                section.row(id, item.title, item.detail.ifEmpty { null }, tap = item.tap)
            }
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }

    override fun onDestroyView() {
        imports.dismiss()
        online.clear()
        library = null
        copies = null
        super.onDestroyView()
    }
}
