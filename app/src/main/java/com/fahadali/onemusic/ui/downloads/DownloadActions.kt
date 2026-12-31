package com.fahadali.onemusic.ui.downloads

import android.app.Activity
import android.view.View
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.fahadali.onemusic.engine.settings.DownloadLocations
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.download.DownloadPlanner
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadStore
import com.fahadali.onemusic.engine.download.EnqueueResult
import com.fahadali.onemusic.engine.download.RemoveResult
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.permissions.MusicFolder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/** What a download will take, worked out before it starts. */
object DownloadSpace {

    /** A song whose length is not known counts as this long. */
    const val UNKNOWN_SECONDS = 240L

    /** The bytes [songs] take at [quality] ([com.fahadali.onemusic.engine.settings.DownloadQualities]), from their lengths. */
    fun estimate(songs: List<Song>, quality: String): Long {
        val kbps = DownloadPlanner.maxKbps(quality)
        return songs.sumOf { song ->
            val seconds = (song.durationMillis() / 1000).takeIf { it > 0 } ?: UNKNOWN_SECONDS
            DownloadPlanner.estimatedBytes(kbps, seconds)
        }
    }

    /** Whether [need] bytes fit in [free], leaving the room the store keeps free and a transfer's headroom. */
    fun fits(need: Long, free: Long): Boolean = need + DownloadStore.MIN_FREE_BYTES + DownloadStore.TRANSFER_HEADROOM_BYTES <= free

    /** The songs among [ids] whose downloads go when the collection [id] does: in no other collection and not downloaded alone. */
    fun onlyIn(snapshot: DownloadSnapshot, id: String): Set<String> {
        val collection = snapshot.collections[id] ?: return emptySet()
        val elsewhere = snapshot.collections.values.filter { it.id != id }.flatMapTo(HashSet()) { it.songIds }
        return collection.songIds.filterTo(LinkedHashSet()) { song ->
            song !in elsewhere && snapshot.songs[song]?.single != true
        }
    }
}

/**
 * Download, Remove download and Cancel download wherever they are offered (a row's menu, a page's action, a card, a selection), with
 * what they say: the first tap's notification ask ([NotificationAsk]), "Not enough storage" before anything starts when the songs
 * will not fit, and a snackbar above the floating bar once they are queued ("Downloading 12 songs", View; on mobile data with Wi-Fi
 * only on, "Will download on Wi-Fi", Download now). Removing asks first, saying how much space it frees; playlists and the library
 * are never touched by it.
 *
 * Every call returns at once; the downloads' own work runs off the main thread.
 */
class DownloadActions(private val activity: FragmentActivity, private val anchor: () -> View? = { null }) {

    private val ask by lazy { NotificationAsk.of(activity, activity.graph.device, ::anchorView) }

    private fun anchorView(): View? = anchor() ?: activity.findViewById(android.R.id.content)

    /**
     * Downloads the YouTube Music songs of [songs] (songs on the phone are offline already), as [collection]'s when one is given;
     * [origin] says what asked ([DownloadOrigin]: a tap, or the queue's Download queue).
     */
    fun download(songs: List<Song>, collection: DownloadCollection? = null, origin: String = DownloadOrigin.USER) {
        val online = songs.filter { it.isOnline() }.distinctBy { it.videoId }
        if (online.isEmpty()) {
            snack(activity.getString(R.string.downloads_nothing_online))
            return
        }
        val graph = activity.graph
        if (graph.settings[Keys.DOWNLOAD_LOCATION] == DownloadLocations.MUSIC && !MusicFolder.writable(activity)) {
            // Refused, they are kept in the app's own folder.
            return MusicFolder.ask(activity) { start(online, collection, origin) }
        }
        start(online, collection, origin)
    }

    private fun start(online: List<Song>, collection: DownloadCollection?, origin: String) {
        ask.onDownloadTapped()
        val graph = activity.graph
        activity.lifecycleScope.launch {
            val downloads = graph.downloads
            val snapshot = graph.downloadsPort.snapshot.value
            val wanted = online.filter { !snapshot.isDownloaded(it.videoId) && snapshot.jobs[it.videoId] == null }
            if (wanted.isNotEmpty()) {
                val usage = runCatching { downloads.usage() }.getOrNull()
                val need = DownloadSpace.estimate(wanted, graph.settings[Keys.DOWNLOAD_QUALITY])
                if (usage != null && usage.totalBytes > 0 && !DownloadSpace.fits(need, usage.freeBytes)) {
                    noSpace(need, usage.freeBytes)
                    return@launch
                }
            }
            // Whole in the song cache: made from that copy, with no data and no network, so they wait for neither.
            val cached = graph.audioCache.fullyCached.value
            val fromCache = wanted.isNotEmpty() && wanted.all { it.videoId in cached }
            val result = downloads.download(online, collection, origin = origin)
            said(result, online, fromCache)
        }
    }

    private fun said(result: EnqueueResult, songs: List<Song>, fromCache: Boolean = false) {
        val queued = result as? EnqueueResult.Queued ?: return
        val graph = activity.graph
        if (queued.added == 0) {
            val all = songs.all { graph.downloadsPort.snapshot.value.isDownloaded(it.videoId) }
            snack(activity.getString(if (all) R.string.downloads_already_done else R.string.downloads_already_running))
            return
        }
        val count = queued.added
        val network = graph.runtime.network.value
        when {
            fromCache -> snack(activity.resources.getQuantityString(R.plurals.downloads_started, count, count), activity.getString(R.string.downloads_view)) {
                DownloadsPageFragment.open(activity)
            }
            network == NetworkState.METERED && graph.settings[Keys.DOWNLOAD_WIFI_ONLY] -> {
                val ids = songs.mapTo(HashSet()) { it.videoId }
                snack(activity.getString(R.string.downloads_will_wait_wifi), activity.getString(R.string.downloads_download_now)) {
                    graph.downloads.allowMetered(ids)
                }
            }
            network == NetworkState.OFFLINE ->
                snack(activity.resources.getQuantityString(R.plurals.downloads_will_wait_network, count, count), activity.getString(R.string.downloads_view)) {
                    DownloadsPageFragment.open(activity)
                }
            else -> snack(activity.resources.getQuantityString(R.plurals.downloads_started, count, count), activity.getString(R.string.downloads_view)) {
                DownloadsPageFragment.open(activity)
            }
        }
    }

    /** "Not enough storage": the songs need about [need] and [free] is left. */
    private fun noSpace(need: Long, free: Long) {
        OneDialog(activity)
            .setTitle(R.string.downloads_no_space_title)
            .setMessage(activity.getString(R.string.downloads_no_space_message, Sizes.short(need), Sizes.short(free)))
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.downloads_free_up_space) { _, _ -> DownloadsPageFragment.openStorageSettings(activity) }
            .show()
    }

    /** Asks, then removes the downloads of [ids] (their files go; the songs stay in the library and playlists). */
    fun confirmRemove(ids: Set<String>, collections: Set<String> = emptySet(), done: () -> Unit = {}) {
        val snapshot = activity.graph.downloadsPort.snapshot.value
        // A whole album or playlist selected: the songs only it holds go with it.
        val all = LinkedHashSet(ids).apply { collections.forEach { addAll(DownloadSpace.onlyIn(snapshot, it)) } }
        if (all.isEmpty() && collections.isEmpty()) return
        val bytes = all.sumOf { snapshot.songs[it]?.sizeBytes ?: 0L }
        confirm(all.size.coerceAtLeast(1), bytes) {
            activity.lifecycleScope.launch {
                val downloads = activity.graph.downloads
                val results = ArrayList<RemoveResult>()
                for (id in collections) results += downloads.removeCollection(id)
                if (ids.isNotEmpty()) results += downloads.remove(ids)
                settle(results)
                done()
            }
        }
    }

    /** Asks, then removes the album or playlist [id] downloaded as a whole (its songs downloaded on their own, or elsewhere, stay). */
    fun confirmRemoveCollection(id: String) {
        val snapshot = activity.graph.downloadsPort.snapshot.value
        val only = DownloadSpace.onlyIn(snapshot, id)
        val bytes = only.sumOf { snapshot.songs[it]?.sizeBytes ?: 0L }
        confirm(only.size.coerceAtLeast(1), bytes) {
            activity.lifecycleScope.launch { settle(listOf(activity.graph.downloads.removeCollection(id))) }
        }
    }

    /**
     * A page's Download (an album's or playlist's action, Favourites' button) was tapped at [anchor], [state] what it shows: Download
     * (or "Download 3 more") downloads [songs] as [collection]; while they come in, a menu offers Cancel download and View downloads;
     * once all are here, Remove download asks first.
     */
    fun page(state: CollectionDownload, collection: DownloadCollection, songs: List<Song>, anchor: View) {
        when (state) {
            CollectionDownload.Off, is CollectionDownload.Partial -> download(songs, collection)
            is CollectionDownload.Running -> {
                val popup = com.fahadali.onemusic.ui.oneui95.PopupMenu(activity, anchor)
                popup.menu.add(0, R.id.menu_download, 0, R.string.download_cancel)
                popup.menu.add(0, R.id.menu_view_downloads, 1, R.string.downloads_view_downloads)
                popup.setOnMenuItemClickListener { item ->
                    if (item.itemId == R.id.menu_download) cancelCollection(collection.id, songs) else DownloadsPageFragment.open(activity)
                    true
                }
                popup.show()
            }
            CollectionDownload.Done -> {
                val snapshot = activity.graph.downloadsPort.snapshot.value
                if (snapshot.collections.containsKey(collection.id)) {
                    confirmRemoveCollection(collection.id)
                } else {
                    confirmRemove(songs.map { it.videoId }.filterTo(LinkedHashSet()) { snapshot.isDownloaded(it) })
                }
            }
        }
    }

    /** Calls off the downloads still to come of the collection [id] (and of [songs], its page's). */
    fun cancelCollection(id: String, songs: List<Song> = emptyList()) {
        val snapshot = activity.graph.downloadsPort.snapshot.value
        val ids = snapshot.jobs.values.filter { it.collectionId == id }.mapTo(HashSet()) { it.videoId }
        songs.forEach { if (snapshot.jobs.containsKey(it.videoId)) ids += it.videoId }
        if (ids.isNotEmpty()) cancel(ids)
    }

    /** Calls off unfinished downloads (their partial files go). */
    fun cancel(ids: Set<String>) {
        activity.graph.downloads.cancel(ids)
    }

    private fun said(result: RemoveResult) {
        val removed = (result as? RemoveResult.Removed)?.count ?: return
        if (removed > 0) snack(activity.resources.getQuantityString(R.plurals.downloads_removed, removed, removed))
    }

    /**
     * What removing did: files another install made (found again after a reinstall) need Android's own confirm, one for each
     * [RemoveResult.NeedsConsent], shown one after the other; accepted, their records go too. Then "12 downloads removed".
     */
    private fun settle(results: List<RemoveResult>, before: Int = 0) {
        var count = before
        val consents = ArrayList<RemoveResult.NeedsConsent>()
        for (result in results) when (result) {
            is RemoveResult.Removed -> count += result.count
            is RemoveResult.NeedsConsent -> {
                count += result.removed.count
                consents += result
            }
        }
        val next = consents.firstOrNull()
        if (next == null) {
            said(RemoveResult.Removed(count, 0))
            return
        }
        val rest = consents.drop(1)
        val sender = next.consent.intentSender
        if (sender == null) {
            activity.lifecycleScope.launch { settle(rest, count + activity.graph.downloads.forgetRemoved(next.ids).count) }
            return
        }
        lateinit var launcher: ActivityResultLauncher<IntentSenderRequest>
        launcher = activity.activityResultRegistry.register(CONSENT_KEY + (consentSeq++), ActivityResultContracts.StartIntentSenderForResult()) { answer ->
            launcher.unregister()
            if (answer.resultCode == Activity.RESULT_OK) {
                activity.lifecycleScope.launch { settle(rest, count + activity.graph.downloads.forgetRemoved(next.ids).count) }
            } else {
                settle(rest, count)
            }
        }
        runCatching { launcher.launch(IntentSenderRequest.Builder(sender).build()) }.onFailure {
            launcher.unregister()
            settle(rest, count)
        }
    }

    /** "Remove 12 downloads?" / "340 MB will be freed. Songs stay in your library and playlists." Cancel, Remove (red). */
    private fun confirm(count: Int, bytes: Long, remove: () -> Unit) {
        OneDialog(activity)
            .removes(
                activity.resources.getQuantityString(R.plurals.downloads_remove_title, count, count),
                activity.getString(R.string.downloads_remove_message, Sizes.short(bytes)),
            )
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.downloads_remove) { _, _ -> remove() }
            .show()
    }

    private companion object {
        const val CONSENT_KEY = "downloads_remove_consent_"
        var consentSeq = 0
    }

    private fun snack(text: String, action: String? = null, run: (() -> Unit)? = null) {
        val view = anchorView() ?: return
        val bar = Snackbar.make(view, text, if (action != null) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
        if (action != null && run != null) bar.setAction(action) { run() }
        bar.aboveFloating(view).show()
    }
}
