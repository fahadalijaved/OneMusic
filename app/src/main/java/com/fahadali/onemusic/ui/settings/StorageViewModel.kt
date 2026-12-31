package com.fahadali.onemusic.ui.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import com.fahadali.onemusic.engine.backup.ImportResult
import com.fahadali.onemusic.engine.backup.LocalBackup
import com.fahadali.onemusic.engine.search.SearchHistoryStore
import com.fahadali.onemusic.engine.stats.ListeningStore
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.widget.ListeningWidgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Settings > Storage and data's work, off the main thread and kept through turning or folding the phone: backing up to a file the
 * user picked, restoring from one (all or nothing, [LocalBackup]), and clearing the listening history or the recent searches.
 * [busy] is on while a file is written or read (the page shows its progress dialog if that takes a moment).
 *
 * The jobs themselves run in the app's scope ([StorageWork]): leaving the page mid-restore never stops a restore between two stores.
 * Their outcome goes to whichever Storage and data page shows next.
 *
 * The song cache rows follow [songCache] ([SongCacheWork]): its size, worked out off the main thread when the page comes back
 * ([refreshSongCache]) and after [clearSongCache]. A clear never shows the progress dialog: its row says it is clearing.
 */
class StorageViewModel(app: Application) : AndroidViewModel(app) {

    /** What the page tells the user once a job is done. */
    sealed interface Outcome {
        data object BackedUp : Outcome
        data object BackupFailed : Outcome
        data class Restored(val result: ImportResult.Ok) : Outcome
        data class RestoreFailed(val result: ImportResult) : Outcome
        data object ListeningCleared : Outcome
        data object SearchCleared : Outcome
        data object SongCacheCleared : Outcome
        data object SongCacheClearFailed : Outcome
        data class PlaylistsImported(val result: PlaylistTransfer.Imported) : Outcome
        data object ImportNeedsAccess : Outcome

        /** [count]: the files written; null when the folder refused them. */
        data class PlaylistsExported(val count: Int?) : Outcome
    }

    private val work: StorageWork get() = getApplication<Application>().graph.storageWork

    private val cacheWork: SongCacheWork get() = getApplication<Application>().graph.songCacheWork

    val busy: StateFlow<Boolean> get() = work.busy

    val outcomeFlow: Flow<Outcome>
        get() = merge(
            work.outcomes,
            cacheWork.outcomes.map { if (it == SongCacheWork.Outcome.CLEARED) Outcome.SongCacheCleared else Outcome.SongCacheClearFailed },
        )

    /** The song cache's size, or that it is being worked out or cleared. */
    val songCache: StateFlow<SongCacheWork.State> get() = cacheWork.state

    fun refreshSongCache() = cacheWork.refresh()

    fun clearSongCache() = cacheWork.clear()

    /** A file picked to restore from, waiting for the user to confirm (kept while the confirmation shows). */
    var pendingRestore: Uri? = null

    fun backUp(target: Uri) = work.backUp(target)

    fun restore(source: Uri) {
        pendingRestore = null
        work.restore(source)
    }

    fun importPlaylists(files: List<Uri>) = work.importPlaylists(files)

    fun exportPlaylists(folder: Uri) = work.exportPlaylists(folder)

    fun clearListening() = work.clearListening()

    fun clearSearches() = work.clearSearches()
}

/** The Storage and data jobs, one at a time, in [scope] (the app's: never cancelled by a page going away). */
class StorageWork(
    private val app: Application,
    private val scope: CoroutineScope,
    private val backup: () -> LocalBackup,
    private val listening: () -> ListeningStore,
    private val searches: () -> SearchHistoryStore,
    private val transfer: () -> PlaylistTransfer,
) {
    private val working = MutableStateFlow(false)
    val busy: StateFlow<Boolean> get() = working

    private val channel = Channel<StorageViewModel.Outcome>(Channel.BUFFERED)

    /** Outcomes not yet shown; read by one page at a time. */
    val outcomes: Flow<StorageViewModel.Outcome> = channel.receiveAsFlow()

    fun backUp(target: Uri) = job {
        val ok = try {
            backup().export(app, target, versionName())
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        channel.send(if (ok) StorageViewModel.Outcome.BackedUp else StorageViewModel.Outcome.BackupFailed)
    }

    fun restore(source: Uri) = job {
        val result = try {
            backup().import(app, source)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ImportResult.Corrupt
        }
        if (result is ImportResult.Ok) ListeningWidgets.refresh(app)
        channel.send(if (result is ImportResult.Ok) StorageViewModel.Outcome.Restored(result) else StorageViewModel.Outcome.RestoreFailed(result))
    }

    fun importPlaylists(files: List<Uri>) = job {
        val result = transfer().import(files)
        channel.send(result?.let(StorageViewModel.Outcome::PlaylistsImported) ?: StorageViewModel.Outcome.ImportNeedsAccess)
    }

    fun exportPlaylists(folder: Uri) = job {
        channel.send(StorageViewModel.Outcome.PlaylistsExported(transfer().export(folder)))
    }

    fun clearListening() = job {
        listening().clear()
        ListeningWidgets.refresh(app)
        channel.send(StorageViewModel.Outcome.ListeningCleared)
    }

    fun clearSearches() = job {
        searches().clear()
        channel.send(StorageViewModel.Outcome.SearchCleared)
    }

    private fun job(block: suspend () -> Unit) {
        if (!working.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                block()
            } finally {
                working.value = false
            }
        }
    }

    private fun versionName(): String =
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
}
