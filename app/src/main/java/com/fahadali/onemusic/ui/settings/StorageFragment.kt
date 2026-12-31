package com.fahadali.onemusic.ui.settings

import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.oneui95.WorkingDialog
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.engine.backup.ImportResult
import com.fahadali.onemusic.engine.backup.LocalBackup
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.CacheLimits
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeMode
import dev.oneuiproject.oneui.ktx.setSummaryUpdatable
import kotlinx.coroutines.launch

/**
 * Settings > Storage and data (res/xml/prefs_storage.xml):
 * - Song cache: its size limit (a single choice; the oldest songs leave first), what it holds now (worked out off the main thread,
 *   again whenever the page comes back), and Clear song cache (confirmed; greyed out with "Clearing…" while it runs, which never
 *   holds up playback: read-ahead stops first).
 * - Backup: Back up now (a file the user names and places, through Android's file picker) and Restore from a file (picked, then
 *   confirmed: it replaces the playlists, favourites, settings and history). The screens follow a restore at once, theme included;
 *   no restart. Errors and the restore's result are dialogs, a backup's success a snackbar.
 * - Playlist files: import playlists from other players' files (several at once, added beside the ones here), and export every
 *   playlist into a folder the user picks ([PlaylistTransfer]).
 * - History: pause listening history, clear it (confirmed), keep recent searches, clear them.
 * - Library: hide short audio, and the hidden folders (a list to untick).
 *
 * Files are read and written off the main thread ([StorageViewModel]); a job that takes more than a moment shows a
 * progress dialog until it ends.
 */
class StorageFragment : SettingsPageFragment(), SettingsActivity.Busy {

    private val settings: SettingsStore get() = requireContext().graph.settings
    // Made from this page's own Application: the framework's shared factory keeps the first Application it was given.
    private val viewModel: StorageViewModel by viewModels {
        viewModelFactory { initializer { StorageViewModel(requireActivity().application) } }
    }

    private lateinit var hiddenFolders: Preference
    private lateinit var cacheLimit: ChoicePreference
    private lateinit var cacheClear: Preference
    private lateinit var downloadsUsed: Preference
    private lateinit var clearSearch: Preference
    private val switches = ArrayList<Pair<TwoStatePreference, BooleanKey>>()
    private var working: WorkingDialog? = null
    private var confirm: AlertDialog? = null

    override val isBusy: Boolean get() = viewModel.pendingRestore != null || viewModel.busy.value

    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_TYPE)) { uri ->
        if (uri != null) viewModel.backUp(uri)
    }

    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.pendingRestore = uri
            confirmRestore()
        }
    }

    private val openPlaylists = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) viewModel.importPlaylists(files)
    }

    private val exportFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) viewModel.exportPlaylists(folder)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        inflateScreen(R.xml.prefs_storage)
        // A smaller size takes effect at once.
        cacheLimit = (row("cache_limit") as ChoicePreference).apply {
            offer(CacheLimits.ALL, CacheLimits.ALL.map { getString(cacheLimitLabel(it)) }, settings[Keys.AUDIO_CACHE_LIMIT]) { settings[Keys.AUDIO_CACHE_LIMIT] = it }
        }
        cacheClear = row("cache_clear").apply { setOnPreferenceClickListener { confirmClearCache(); true } }
        downloadsUsed = row("manage_downloads").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { DownloadsPageFragment.open(requireActivity()); true }
        }
        row("backup").setOnPreferenceClickListener {
            createBackup.launch(LocalBackup.suggestedName())
            true
        }
        row("restore").setOnPreferenceClickListener {
            // Backups are JSON, but some file managers label them otherwise: any file can be picked, and a wrong one is refused.
            openBackup.launch(arrayOf(BACKUP_TYPE, "application/octet-stream", "text/plain", "*/*"))
            true
        }
        row("import_playlists").setOnPreferenceClickListener {
            // File managers rarely know these types: any file can be picked, and what is no playlist is said to be none.
            openPlaylists.launch(arrayOf("*/*"))
            true
        }
        row("export_playlists").setOnPreferenceClickListener { exportFolder.launch(null); true }
        bind("history_paused", Keys.HISTORY_PAUSED)
        row("clear_listening").setOnPreferenceClickListener { confirmClearListening(); true }
        bind("search_history", Keys.SEARCH_HISTORY_ENABLED)
        clearSearch = row("clear_search").apply { setOnPreferenceClickListener { viewModel.clearSearches(); true } }
        bind("hide_short", Keys.FILTER_SHORT_AUDIO)
        hiddenFolders = row("hidden_folders").apply {
            setSummaryUpdatable(true)
            setOnPreferenceClickListener { showHiddenFolders(); true }
        }
        preferenceScreen.addBottomInset()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val history = requireContext().graph.searchHistory
        working = WorkingDialog(requireContext(), viewLifecycleOwner.lifecycleScope, R.string.storage_working)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                for ((row, key) in switches) launch { settings.flow(key).collect { row.isChecked = it } }
                launch {
                    settings.flow(Keys.HIDDEN_FOLDERS).collect { folders ->
                        hiddenFolders.summary =
                            if (folders.isEmpty()) getString(R.string.storage_hidden_none)
                            else resources.getQuantityString(R.plurals.storage_hidden_count, folders.size, folders.size)
                    }
                }
                launch {
                    DownloadsSettingsFragment.usage(requireContext().graph.downloadsPort).collect { (count, bytes) ->
                        downloadsUsed.summary = DownloadsSettingsFragment.usageSummary(requireContext(), count, bytes)
                    }
                }
                launch {
                    history.load()
                    history.entries.collect { clearSearch.isEnabled = it.isNotEmpty() }
                }
                launch {
                    var shown: String? = null
                    settings.flow(Keys.AUDIO_CACHE_LIMIT).collect { limit ->
                        showSongCache(viewModel.songCache.value)
                        // A smaller limit lets the oldest songs go: the size is worked out again (onResume covers the first one).
                        if (shown != null && shown != limit) viewModel.refreshSongCache()
                        shown = limit
                    }
                }
                launch { viewModel.songCache.collect(::showSongCache) }
                launch { viewModel.busy.collect { working?.show(it) } }
                launch { viewModel.outcomeFlow.collect(::show) }
            }
        }
        // Turned or folded while the restore waited for its confirmation.
        if (viewModel.pendingRestore != null && confirm == null) confirmRestore()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSongCache()
    }

    override fun onDestroyView() {
        working?.show(false)
        working = null
        confirm?.dismiss()
        confirm = null
        super.onDestroyView()
    }

    private fun row(key: String): Preference = requireNotNull(findPreference(key)) { "no row $key" }

    private fun bind(row: String, key: BooleanKey) {
        val pref = row(row) as TwoStatePreference
        pref.isChecked = settings[key]
        pref.setOnPreferenceChangeListener { _, v ->
            settings[key] = v as Boolean
            true
        }
        switches += pref to key
    }

    private fun confirmRestore() {
        val uri = viewModel.pendingRestore ?: return
        confirm = OneDialog(requireContext())
            .setTitle(R.string.storage_restore_confirm_title)
            .setMessage(R.string.storage_restore_confirm)
            .setPositiveButton(R.string.storage_restore_action) { _, _ -> viewModel.restore(uri) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> viewModel.pendingRestore = null }
            .setOnCancelListener { viewModel.pendingRestore = null }
            .setOnDismissListener { confirm = null }
            .show()
    }

    private fun showSongCache(state: SongCacheWork.State) {
        val limit = settings[Keys.AUDIO_CACHE_LIMIT]
        val most = getString(cacheLimitLabel(limit))
        cacheLimit.show(limit, when {
            state !is SongCacheWork.State.Used -> most
            CacheLimits.bytes(limit) == Long.MAX_VALUE -> getString(R.string.storage_cache_used_summary, Formatter.formatShortFileSize(requireContext(), state.bytes))
            else -> getString(R.string.storage_cache_used_of, Formatter.formatShortFileSize(requireContext(), state.bytes), most)
        })
        val clearing = state == SongCacheWork.State.Clearing
        cacheClear.summary = if (clearing) getString(R.string.storage_cache_clearing) else null
        cacheClear.isEnabled = !clearing && !(state is SongCacheWork.State.Used && state.bytes == 0L)
    }

    private fun confirmClearCache() {
        OneDialog(requireContext())
            .removes(getString(R.string.storage_cache_clear_confirm_title), getString(R.string.storage_cache_clear_confirm))
            .setPositiveButton(R.string.storage_clear) { _, _ -> viewModel.clearSongCache() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmClearListening() {
        OneDialog(requireContext())
            .removes(getString(R.string.storage_clear_listening_confirm_title), getString(R.string.storage_clear_listening_confirm))
            .setPositiveButton(R.string.storage_clear) { _, _ -> viewModel.clearListening() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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

    private fun show(outcome: StorageViewModel.Outcome) {
        val view = listView ?: return
        when (outcome) {
            StorageViewModel.Outcome.BackedUp -> view.snack(R.string.storage_backed_up)
            StorageViewModel.Outcome.BackupFailed -> dialog(R.string.storage_backup_failed_title, getString(R.string.storage_backup_failed))
            StorageViewModel.Outcome.ListeningCleared -> view.snack(R.string.storage_listening_cleared)
            StorageViewModel.Outcome.SearchCleared -> view.snack(R.string.storage_search_cleared)
            StorageViewModel.Outcome.SongCacheCleared -> view.snack(R.string.storage_cache_cleared)
            StorageViewModel.Outcome.SongCacheClearFailed -> view.snack(R.string.storage_cache_clear_failed)
            is StorageViewModel.Outcome.Restored -> {
                // The restored theme shows at once; every other screen follows its stores.
                ThemeMode.apply(settings[Keys.THEME_MODE])
                val r = outcome.result
                dialog(
                    R.string.storage_restored_title,
                    getString(
                        R.string.storage_restored,
                        resources.getQuantityString(R.plurals.storage_playlists, r.playlists, r.playlists),
                        resources.getQuantityString(R.plurals.storage_favourites, r.favourites, r.favourites),
                    ),
                )
            }
            is StorageViewModel.Outcome.PlaylistsImported -> dialog(importTitle(outcome.result), importMessage(outcome.result))
            StorageViewModel.Outcome.ImportNeedsAccess -> dialog(R.string.music_access_title, getString(R.string.playlists_import_access))
            is StorageViewModel.Outcome.PlaylistsExported -> when (val count = outcome.count) {
                null -> dialog(R.string.playlists_export_failed_title, getString(R.string.playlists_export_failed))
                0 -> view.snack(R.string.playlists_export_none)
                else -> view.snack(resources.getQuantityString(R.plurals.playlists_exported, count, count))
            }
            is StorageViewModel.Outcome.RestoreFailed -> dialog(R.string.storage_restore_failed_title, getString(failure(outcome.result)))
        }
    }

    private fun importTitle(result: PlaylistTransfer.Imported): Int =
        if (result.playlists == 0 && result.favourites == 0) R.string.playlists_import_nothing_title else R.string.playlists_imported_title

    /** What came in, what is not on this phone, and which files were no playlist: a line each, only those that apply. */
    private fun importMessage(result: PlaylistTransfer.Imported): String = buildList {
        if (result.playlists > 0) add(
            getString(
                R.string.playlists_imported,
                resources.getQuantityString(R.plurals.storage_playlists, result.playlists, result.playlists),
                resources.getQuantityString(R.plurals.playlists_songs, result.songs, result.songs),
            ),
        )
        if (result.favourites > 0) add(resources.getQuantityString(R.plurals.playlists_import_favourites, result.favourites, result.favourites))
        if (result.missing > 0) add(resources.getQuantityString(R.plurals.playlists_import_missing, result.missing, result.missing))
        if (result.unread > 0) add(resources.getQuantityString(R.plurals.playlists_import_unread, result.unread, result.unread))
        if (isEmpty()) add(getString(R.string.playlists_import_nothing))
    }.joinToString("\n\n")

    private fun dialog(title: Int, message: String) {
        OneDialog(requireContext()).setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }

    companion object {
        const val BACKUP_TYPE = "application/json"

        private const val PHONE_STORAGE = "/storage/emulated/0"

        /** What a [CacheLimits] value is called. */
        @StringRes
        fun cacheLimitLabel(value: String): Int = when (value) {
            "256m" -> R.string.storage_cache_limit_256m
            "512m" -> R.string.storage_cache_limit_512m
            "2g" -> R.string.storage_cache_limit_2g
            "5g" -> R.string.storage_cache_limit_5g
            "10g" -> R.string.storage_cache_limit_10g
            "unlimited" -> R.string.storage_cache_limit_unlimited
            else -> R.string.storage_cache_limit_1g
        }

        /** What a failed restore says. */
        fun failure(result: ImportResult): Int = when (result) {
            ImportResult.NotOurs -> R.string.storage_restore_not_ours
            ImportResult.Newer -> R.string.storage_restore_newer
            ImportResult.WriteFailed -> R.string.storage_restore_write_failed
            else -> R.string.storage_restore_corrupt
        }
    }
}
