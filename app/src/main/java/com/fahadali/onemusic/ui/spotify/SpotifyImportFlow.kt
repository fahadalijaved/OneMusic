package com.fahadali.onemusic.ui.spotify

import android.app.Activity
import android.content.Intent
import android.text.InputType
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.spotify.SpotifyImport
import com.fahadali.onemusic.engine.spotify.SpotifyLinks
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfChip
import com.fahadali.onemusic.ui.spotify.SpotifyScanService.Status
import dev.oneuiproject.oneui.R as OuiR

/** Import actions shared by the library tab and the native Spotify settings page. */
internal class SpotifyImportFlow(private val host: Fragment) {
    private val model: SpotifyViewModel by host.activityViewModels()
    private val resources get() = host.resources
    private fun getString(id: Int, vararg args: Any) = if (args.isEmpty()) host.getString(id) else host.getString(id, *args)
    private fun requireContext() = host.requireContext()
    val busy get() = dialog?.isShowing == true

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private var dialog: AlertDialog? = null
    private val browser = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        when (result.resultCode) {
            Activity.RESULT_OK -> result.data?.let(model::receive)
            SpotifyBrowserActivity.PASTE_LINK -> link(result.data?.dataString.orEmpty())
        }
    }

    private fun songs(count: Int) = resources.getQuantityString(R.plurals.tracks_count, count, count)
    private fun connectIntent() = Intent().setClassName(requireContext(), "com.fahadali.onemusic.ui.spotify.SoloistActivity")
    val hasConnect get() = connectIntent().resolveActivityInfo(requireContext().packageManager, 0) != null
    fun openConnect() = SubPages.open(host.requireActivity(), connectIntent())

    fun account() {
        browser.launch(Intent(requireContext(), SpotifyBrowserActivity::class.java)
            .putExtra(SpotifyBrowserActivity.KEY, SpotifyBrowserActivity.ACCOUNT))
    }

    fun chooseImport() {
        val actions = arrayOf(R.string.spotify_browse, R.string.spotify_import_liked, R.string.spotify_public)
        dialog = OneDialog(requireContext()).setTitle(R.string.spotify_import_title)
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, which ->
                when (actions[which]) {
                    R.string.spotify_browse -> browse(SpotifyBrowserActivity.LIBRARY)
                    R.string.spotify_import_liked -> browse(SpotifyBrowserActivity.LIKED)
                    else -> link("")
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Keep large libraries out of Settings. A playlist with a saved copy only appears once. */
    fun playlists(local: List<Playlist>, library: List<Pair<String, String>>) {
        val saved = local.associateBy { it.spotifyId }
        val other = library.filterNot { it.first in saved }
        val labels = local.map { it.title + " · " + songs(it.entries.size) } +
            other.map { getString(R.string.spotify_import_playlist, it.second) }
        dialog = OneDialog(requireContext()).setTitle(R.string.spotify_manage)
            .setItems(labels.toTypedArray()) { _, index ->
                if (index < local.size) savedActions(local[index]) else browse(other[index - local.size].first)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    fun clearLibrary() {
        dialog = OneDialog(requireContext()).setTitle(R.string.spotify_clear)
            .setMessage(R.string.spotify_clear_confirm).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.spotify_clear_action) { _, _ -> requireContext().graph.spotifyLibrary.replace(emptyList()) }
            .show()
    }

    fun banner(state: SpotifyViewModel.State, scan: Status): PageItem.Banner? {
        val preview = state.preview
        return when {
            state.loading -> PageItem.Banner(state.status ?: getString(R.string.spotify_loading), SpotifyChip.CANCEL)
            preview != null -> PageItem.Banner(getString(R.string.spotify_pending, preview.source.title,
                songs(preview.matches.size)), SpotifyChip.REVIEW)
            scan is Status.Running -> PageItem.Banner(scan.label(requireContext()), SpotifyChip.CANCEL)
            scan is Status.Ready -> PageItem.Banner(getString(R.string.spotify_scan_review, songs(scan.result.rows.size)), SpotifyChip.REVIEW)
            scan is Status.Failed -> PageItem.Banner(getString(R.string.spotify_scan_failed), SpotifyChip.DISMISS)
            scan is Status.Imported && scan.review.isNotEmpty() -> PageItem.Banner(
                getString(R.string.spotify_scan_review, songs(scan.review.sumOf { it.tracks.size })), SpotifyChip.REVIEW)
            scan is Status.Imported && host.activity !is SettingsActivity ->
                PageItem.Banner(scan.summary(requireContext()), SpotifyChip.DISMISS)
            else -> null
        }
    }

    fun bannerAction(action: ShelfChip) {
        when (action) {
            SpotifyChip.CANCEL -> {
                val local = model.state.value.loading
                dialog = OneDialog(requireContext()).setTitle(R.string.spotify_cancel_title)
                    .setMessage(R.string.spotify_cancel_info).setNegativeButton(R.string.spotify_keep_importing, null)
                    .setPositiveButton(R.string.spotify_cancel_action) { _, _ ->
                        if (local) model.stop() else SpotifyScanService.cancelScan()
                    }.show()
            }
            SpotifyChip.DISMISS -> SpotifyScanService.clear()
            SpotifyChip.REVIEW -> {
                val scan = SpotifyScanService.status.value
                when {
                    model.state.value.preview != null -> model.reviewing(true)
                    scan is Status.Ready -> {
                        SpotifyScanService.clear()
                        model.receive(scan.result.intent())
                        model.reviewing(true)
                    }
                    scan is Status.Imported && scan.review.isNotEmpty() -> {
                        val lists = scan.review
                        val labels = lists.map { it.title + " · " + songs(it.tracks.size) }.toTypedArray()
                        dialog = OneDialog(requireContext()).setTitle(R.string.spotify_review_action)
                            .setItems(labels) { _, index -> model.reviewMissing(lists[index]) }
                            .setNegativeButton(android.R.string.cancel, null)
                            .setNeutralButton(R.string.spotify_dismiss) { _, _ -> SpotifyScanService.clear() }.show()
                    }
                }
            }
        }
    }

    fun reviewRows(state: SpotifyViewModel.State): List<SpotifyRow> = buildList {
        state.status?.let { add(SpotifyRow(it)) }
        when {
            state.loading -> add(SpotifyRow(getString(if (state.preview == null) android.R.string.cancel else R.string.spotify_stop)) { model.stop() })
            state.saving -> add(SpotifyRow(getString(R.string.spotify_saving)))
            state.preview != null -> review(state.preview)
        }
    }

    private fun MutableList<SpotifyRow>.review(plan: SpotifyImport) {
        val remaining = plan.source.tracks.size - plan.matches.size
        val count = plan.matches.count { it.choice != null }
        add(SpotifyRow(plan.source.title, getString(R.string.spotify_match_count, count, plan.skipped, remaining)))
        if (plan.source.possiblyPartial) add(SpotifyRow("", getString(R.string.spotify_partial)))
        if (remaining > 0) add(SpotifyRow(getString(R.string.spotify_more, remaining)) { model.more() })
        if (plan.additions.isNotEmpty()) {
            val quantity = songs(plan.additions.size)
            add(SpotifyRow(getString(R.string.spotify_save, quantity), icon = R.drawable.ic_playlist_outline) {
                val name = plan.previous?.title ?: plan.source.title
                val warning = if (plan.source.id == SpotifyBrowserActivity.LIKED && plan.previous != null)
                    "\n\n" + getString(R.string.spotify_liked_warning) else ""
                dialog = OneDialog(requireContext()).setTitle(name)
                    .setMessage(getString(R.string.spotify_confirm, quantity, name) + warning)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.spotify_save_action) { _, _ -> model.save() }.show()
            })
        }
        if (count > 0) {
            if (plan.additions.isEmpty()) add(SpotifyRow("", getString(R.string.spotify_no_new)))
            add(SpotifyRow(getString(R.string.spotify_play), icon = OuiR.drawable.ic_oui_audio_filled) { model.play() })
        }
        if (plan.matches.any { it.options.isNotEmpty() }) add(SpotifyRow("", getString(R.string.spotify_review)))
        plan.matches.forEachIndexed { index, match ->
            val found = match.choice?.let {
                val name = if (it.title == match.target.title && it.artist == match.target.artist)
                    getString(R.string.spotify_matched) else it.title + " · " + it.artist
                listOfNotNull(name, it.durationText).joinToString(" · ")
            }
            val hint = found ?: getString(if (match.options.isEmpty()) R.string.spotify_skipped else R.string.spotify_none)
            val label = match.target.title + " · " + match.target.artist
            if (match.options.isEmpty()) add(SpotifyRow(label, hint))
            else add(SpotifyRow(label, hint) {
                val actions = match.options.map {
                    val text = listOfNotNull(it.title, it.artist, it.durationText).joinToString(" · ")
                    if (it == match.choice) getString(R.string.spotify_current_choice, text) else text
                }.toMutableList()
                actions.add(getString(R.string.spotify_skip))
                if (found != null) actions.add(0, getString(R.string.spotify_play_from))
                dialog = OneDialog(requireContext()).setTitle(label).setItems(actions.toTypedArray()) { _, which ->
                    if (found != null && which == 0) model.play(index)
                    else model.change(index, if (found == null) which else which - 1)
                }.show()
            })
        }
        add(SpotifyRow(getString(R.string.spotify_return)) {
            dialog = OneDialog(requireContext()).setTitle(R.string.spotify_discard_title)
                .setMessage(R.string.spotify_discard_info).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.spotify_discard_action) { _, _ ->
                    SpotifyScanService.reviewed(plan.source)
                    model.home()
                }.show()
        })
    }

    fun savedActions(copy: Playlist) {
        val key = copy.spotifyId ?: return
        val actions = listOf(R.string.spotify_saved_play, R.string.spotify_refresh)
        dialog = OneDialog(requireContext()).setTitle(copy.title)
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, which ->
                if (which == 0) model.playSaved(copy) else browse(key)
            }.show()
    }

    fun browse(id: String) {
        if (SpotifyScanService.status.value is Status.Running) return host.requireView().snack(getString(R.string.spotify_sync_running))
        if (model.state.value.loading || model.state.value.saving) return
        if (Http.offlineMode()) return host.requireView().snack(R.string.spotify_offline)
        startImport {
            browser.launch(Intent(requireContext(), SpotifyBrowserActivity::class.java).putExtra(SpotifyBrowserActivity.KEY, id))
        }
    }

    private fun startImport(start: () -> Unit) {
        val state = model.state.value
        val scan = SpotifyScanService.status.value
        if (scan is Status.Running || state.loading || state.saving) {
            host.requireView().snack(R.string.spotify_sync_running)
            return
        }
        if (state.preview != null || scan is Status.Ready || scan is Status.Imported && scan.review.isNotEmpty()) {
            dialog = OneDialog(requireContext()).setTitle(R.string.spotify_replace_title)
                .setMessage(R.string.spotify_replace_info).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.spotify_discard_action) { _, _ ->
                    SpotifyScanService.clear()
                    model.home()
                    start()
                }.show()
        } else {
            SpotifyScanService.clear()
            start()
        }
    }

    fun link(value: String) {
        val content = host.layoutInflater.inflate(R.layout.dialog_name, null)
        val field = content.findViewById<EditText>(R.id.name_field).apply {
            setHint(R.string.spotify_link_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(value)
        }
        val prompt = OneDialog(requireContext()).setTitle(R.string.spotify_public)
            .setMessage(R.string.spotify_privacy).setView(content).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.spotify_preview, null).show()
        dialog = prompt
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = SpotifyLinks.extract(field.text.toString())
            if (url == null) field.error = getString(R.string.spotify_link_invalid)
            else {
                prompt.dismiss()
                startImport { model.publicLink(url) }
            }
        }
    }
}
