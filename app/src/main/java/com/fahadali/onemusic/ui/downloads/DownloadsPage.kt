package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadFailure
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadStatus
import com.fahadali.onemusic.engine.download.DownloadStore
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.settings.DownloadSorts
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.ListModel

/**
 * The Downloads page as a list, built off the main thread from the downloads as they stand:
 *
 * - the storage card (the bar, "Downloads 1.4 GB · Song cache 640 MB · 22.3 GB free", Download settings; "Not enough storage" in
 *   red when the downloads cannot go on for want of it);
 * - a quiet row under it when something holds the downloads up and a tap can change it: Offline mode (Turn off), Wi-Fi only on mobile
 *   data (Use mobile data, this time), no network (nothing to tap), notifications off while something runs (Settings);
 * - "In progress (3)" with Pause all (Resume all once all are paused, Retry failed once only failed ones are left), then each unfinished
 *   download with its line ("45% · 3.2 of 7.1 MB", "Waiting for Wi-Fi", "Paused", "Couldn't download · Tap to retry") and its ring;
 * - "Downloaded" with the sort, Shuffle and Play; the albums and playlists downloaded whole first ("Album · 12 songs · 84 MB"), then the
 *   songs downloaded on their own ("Artist · 7.1 MB"; "File missing · Download again" for one whose file went);
 * - "Also ready offline" ([AlsoReady]): the songs whole in the song cache, closed at first, with Download all.
 *
 * Play and Shuffle take every downloaded song, the loose ones first, then the albums' and playlists' in their order.
 */
object DownloadsPage {

    /** What the page is built from. [usage]: the storage numbers once measured. [notificationsOff]: the app may not notify. */
    data class Input(
        val snapshot: DownloadSnapshot,
        val progress: Map<String, DownloadProgress> = emptyMap(),
        val network: NetworkState = NetworkState.UNMETERED,
        val offlineReason: OfflineReason = OfflineReason.NONE,
        val wifiOnly: Boolean = true,
        val stopped: WaitReason? = null,
        val sort: String = DownloadSorts.DATE,
        val notificationsOff: Boolean = false,
        val usage: StorageBar.Numbers? = null,
        /** Songs whole in the song cache and not downloaded ([AlsoReady]); [alsoReadyOpen]: their group is open. */
        val alsoReady: List<Song> = emptyList(),
        val alsoReadyOpen: Boolean = false,
        /** Nothing downloaded, no access to music, and a OneMusic folder in Music: downloads from before a reinstall may be there. */
        val relinkOffered: Boolean = false,
        /** Songs whole in the song cache: their downloads wait for no network. */
        val cached: Set<String> = emptySet(),
    )

    /** What a hint row's action does. */
    enum class Hint { NOTIFICATIONS, OFFLINE_MODE, WIFI, OFFLINE, RELINK }

    /** What In progress' action does. */
    enum class Bulk { PAUSE_ALL, RESUME_ALL, RETRY_FAILED }

    /**
     * The page: its [model], the toolbar's [summary] ("86 songs · 1.4 GB"; null with nothing downloaded), [loading] until the index is
     * read, [empty] when there is nothing at all. [hints] and [bulk] say what the hint rows and In progress' action do; [rows] are the
     * unfinished downloads; [collections] the downloaded albums and playlists, by row id.
     */
    data class Page(
        val model: ListModel,
        val summary: String?,
        val loading: Boolean,
        val empty: Boolean,
        val hints: Map<Long, Hint> = emptyMap(),
        val bulk: Bulk? = null,
        val rows: Map<Long, DownloadRows.Row> = emptyMap(),
        val collections: Map<Long, DownloadCollection> = emptyMap(),
        val failed: Int = 0,
        val paused: Int = 0,
        val active: Int = 0,
    ) {
        companion object {
            val LOADING = Page(ListModel.EMPTY, summary = null, loading = true, empty = false)
        }
    }

    val IN_PROGRESS_ID = LibraryItem.groupId("downloads:in_progress")
    val DOWNLOADED_ID = LibraryItem.groupId("downloads:downloaded")

    fun hintId(hint: Hint): Long = LibraryItem.groupId("downloads:hint:${hint.name}")

    fun transferId(videoId: String): Long = LibraryItem.groupId("downloads:transfer:$videoId")

    fun collectionId(id: String): Long = LibraryItem.groupId("downloads:collection:$id")

    fun build(input: Input, text: DownloadText, revision: Long, also: AlsoReadyText = object : AlsoReadyText {}): Page {
        val snapshot = input.snapshot
        if (!snapshot.loaded) return Page.LOADING
        val items = ArrayList<LibraryItem>()
        val rows = DownloadRows.rows(
            snapshot.jobs.values, input.progress, input.network, input.offlineReason, input.wifiOnly, input.stopped, text, input.cached,
        )
        val downloaded = snapshot.songs.values
        val relink = input.relinkOffered && downloaded.isEmpty()
        if (rows.isEmpty() && downloaded.isEmpty() && input.alsoReady.isEmpty() && !relink) {
            return Page(ListModel(revision, emptyList(), emptyList()), summary = null, loading = false, empty = true)
        }

        // The storage card: after the downloads, or first while the phone is too full for more. Then what holds the downloads up.
        val noSpace = rows.any { row ->
            (row.status as? DownloadStatus.Waiting)?.reason == WaitReason.STORAGE ||
                (row.status as? DownloadStatus.Failed)?.reason == DownloadFailure.NO_SPACE
        }
        val storage = input.usage?.let { numbers ->
            val full = noSpace || numbers.free < DownloadStore.MIN_FREE_BYTES
            LibraryItem.Storage(
                StorageItem(
                    numbers,
                    line = text.storageLine(numbers.downloads, numbers.other, numbers.free),
                    description = text.storageDescription(numbers.downloads, numbers.songCache, numbers.free, numbers.total),
                    full = full,
                    fullText = text.storageFull,
                    settings = text.storageSettings,
                ),
            )
        }
        val storageFirst = storage?.card?.full == true
        if (storageFirst) items += storage
        val hints = LinkedHashMap<Long, Hint>()
        val waiting = rows.filter { it.status is DownloadStatus.Waiting || it.status == DownloadStatus.Queued || it.status is DownloadStatus.Running }
        fun hint(kind: Hint, line: String, action: String?) {
            val id = hintId(kind)
            hints[id] = kind
            items += LibraryItem.Status(line, action, id)
        }
        // After a reinstall: "Find earlier downloads · Allow access to music".
        if (relink) hint(Hint.RELINK, text.relinkHint, text.relinkAction)
        val reasons = waiting.mapNotNullTo(HashSet()) { (it.status as? DownloadStatus.Waiting)?.reason }
        when {
            WaitReason.OFFLINE_MODE in reasons -> hint(Hint.OFFLINE_MODE, text.offlineModeHint, text.offlineModeAction)
            WaitReason.NETWORK in reasons -> hint(Hint.OFFLINE, text.offlineHint, null)
            WaitReason.WIFI in reasons -> hint(Hint.WIFI, text.wifiHint, text.wifiAction)
        }
        if (input.notificationsOff && waiting.isNotEmpty()) hint(Hint.NOTIFICATIONS, text.notificationsHint, text.notificationsAction)

        // In progress.
        val failed = rows.count { it.mark == DownloadMark.FAILED }
        val paused = rows.count { it.mark == DownloadMark.PAUSED }
        val active = rows.size - failed - paused
        var bulk: Bulk? = null
        val transfers = HashMap<Long, DownloadRows.Row>()
        if (rows.isNotEmpty()) {
            bulk = when {
                active > 0 -> Bulk.PAUSE_ALL
                paused > 0 -> Bulk.RESUME_ALL
                else -> Bulk.RETRY_FAILED
            }
            val label = when (bulk) {
                Bulk.PAUSE_ALL -> text.pauseAll
                Bulk.RESUME_ALL -> text.resumeAll
                Bulk.RETRY_FAILED -> text.retryFailed
            }
            items += LibraryItem.SectionAction(text.inProgress(rows.size), label, IN_PROGRESS_ID)
            rows.forEach { row ->
                val id = transferId(row.job.videoId)
                transfers[id] = row
                items += LibraryItem.SongRow(
                    song = row.job.song.toSong(),
                    subtitle = row.line,
                    index = -1,
                    id = id,
                    download = row.mark,
                    fraction = row.fraction,
                    transfer = true,
                )
            }
        }

        // Downloaded.
        val collections = HashMap<Long, DownloadCollection>()
        val songs = ArrayList<Song>()
        if (downloaded.isNotEmpty()) {
            // Named only where something else stands over it: the page itself is called Downloads.
            if (rows.isNotEmpty()) items += LibraryItem.Section(text.downloaded, DOWNLOADED_ID)
            val present = downloaded.filter { !it.missing }
            items += LibraryItem.Header(sortLabel = text.sortName(input.sort), reversed = false, songCount = present.size)
            val inCollections = HashSet<String>()
            val shownCollections = sortCollections(snapshot.collections.values.filter { c -> c.songIds.any { snapshot.songs.containsKey(it) } }, snapshot, input.sort)
            shownCollections.forEach { collection ->
                val own = collection.songIds.mapNotNull { snapshot.songs[it] }
                own.forEach { inCollections += it.videoId }
                val id = collectionId(collection.id)
                collections[id] = collection
                items += LibraryItem.PlaylistRow(
                    key = collection.id,
                    title = collection.title,
                    subtitle = text.collectionLine(collection.kind, own.size, own.sumOf { it.sizeBytes }),
                    arts = listOfNotNull(collection.thumbnailUrl ?: own.firstOrNull()?.song?.thumbnailUrl),
                    id = id,
                    downloaded = true,
                )
            }
            val loose = sortSongs(downloaded.filter { it.single || it.videoId !in inCollections }, input.sort)
            loose.forEach { entry ->
                val song = entry.song.toSong()
                items += LibraryItem.SongRow(
                    song = song,
                    subtitle = if (entry.missing) text.missing else text.songLine(song.artist, entry.sizeBytes),
                    index = if (entry.missing) -1 else songs.size,
                    id = LibraryItem.songId(song),
                    missing = entry.missing,
                )
                if (!entry.missing) songs += song
            }
            // Play takes the albums' and playlists' songs too, after the loose ones.
            val listed = songs.mapTo(HashSet()) { it.videoId }
            shownCollections.forEach { collection ->
                collection.songIds.forEach { id ->
                    val entry = snapshot.songs[id]
                    if (entry != null && !entry.missing && listed.add(id)) songs += entry.song.toSong()
                }
            }
        }
        // Songs whole in the song cache: they play offline too, listed apart.
        items += AlsoReady.items(input.alsoReady, input.alsoReadyOpen, also)
        if (storage != null && !storageFirst) items += storage
        items += LibraryItem.End
        val present = downloaded.filter { !it.missing }
        return Page(
            model = ListModel(revision, items, songs, onlineSongs = input.alsoReady),
            summary = if (present.isEmpty()) null else text.summary(present.size, present.sumOf { it.sizeBytes }),
            loading = false,
            empty = false,
            hints = hints,
            bulk = bulk,
            rows = transfers,
            collections = collections,
            failed = failed,
            paused = paused,
            active = active,
        )
    }

    /** Albums and playlists: newest first, by name, or largest first. */
    fun sortCollections(list: List<DownloadCollection>, snapshot: DownloadSnapshot, sort: String): List<DownloadCollection> = when (sort) {
        DownloadSorts.NAME -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        DownloadSorts.SIZE -> list.sortedByDescending { c -> c.songIds.sumOf { snapshot.songs[it]?.sizeBytes ?: 0L } }
        else -> list.sortedByDescending { it.addedAt }
    }

    /** Songs: newest first, by title, or largest first. */
    fun sortSongs(list: List<DownloadedSong>, sort: String): List<DownloadedSong> = when (sort) {
        DownloadSorts.NAME -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.song.title })
        DownloadSorts.SIZE -> list.sortedByDescending { it.sizeBytes }
        else -> list.sortedWith(compareByDescending<DownloadedSong> { it.addedAt }.thenBy { it.song.title })
    }
}
