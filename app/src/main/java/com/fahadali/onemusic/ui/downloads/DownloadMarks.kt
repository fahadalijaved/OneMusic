package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.Downloads
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.common.throttleLatest
import com.fahadali.onemusic.ui.library.list.LibraryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Where a song's download stands, as a row's badge shows it. */
enum class DownloadMark {
    /** Not downloaded and not asked for. */
    NONE,

    /** Asked for, waiting its turn (or for Wi-Fi, the network, the phone's time limit). */
    QUEUED,

    /** Its bytes are coming in now. */
    RUNNING,

    /** Paused by the listener. */
    PAUSED,

    /** Downloaded: plays with no connection, kept for good. */
    DONE,

    /** It stopped and needs a retry (no space, no copy, the connection). */
    FAILED,
}

/** A row's badge: its [mark] and, while it runs, how far ([fraction], null while the length is not known). */
data class RowBadge(val mark: DownloadMark, val fraction: Float? = null) {
    companion object {
        val NONE = RowBadge(DownloadMark.NONE)
        val DONE = RowBadge(DownloadMark.DONE)
    }
}

/** Where a downloaded album's or playlist's songs stand, as its page's Download action and its row's badge show it. */
sealed interface CollectionDownload {
    /** Not asked for. */
    data object Off : CollectionDownload

    /**
     * [done] of [total] are downloaded and more are on their way ([fraction] of the whole, the running ones in part); [waiting]: none of
     * them is arriving now (held for the network, Wi-Fi or storage, or waiting their turn).
     */
    data class Running(
        val done: Int,
        val total: Int,
        val fraction: Float,
        val paused: Boolean = false,
        val waiting: Boolean = false,
    ) : CollectionDownload

    /** Every song is downloaded. */
    data object Done : CollectionDownload

    /** Some songs are not downloaded and none is on its way (removed one by one, failed, or new on the playlist): [more] of them. */
    data class Partial(val more: Int) : CollectionDownload
}

/**
 * The badges of every list, worked out once from the downloads (off the main thread) and shared by all of them: a YouTube Music song
 * by its video id ([songs]), a file of Music/OneMusic by its media store id ([local], so a download shows as downloaded among the
 * phone's own songs too), and a downloaded album or playlist by its id ([collections]). Lookups are map reads.
 */
class DownloadMarks(
    val songs: Map<String, RowBadge> = emptyMap(),
    val local: Map<Long, RowBadge> = emptyMap(),
    val collections: Map<String, CollectionDownload> = emptyMap(),
) {

    /** [song]'s badge: a file on the phone by its media store id, a YouTube Music song by its video id. */
    fun of(song: Song): RowBadge = song.localId?.let { local[it] } ?: songs[song.videoId] ?: RowBadge.NONE

    /** The download state of the album or playlist [id]. */
    fun collection(id: String?): CollectionDownload = id?.let { collections[it] } ?: CollectionDownload.Off

    companion object {
        val EMPTY = DownloadMarks()

        /** The marks of [snapshot] with the running downloads' [progress]. Pure; meant for a background thread. */
        fun of(snapshot: DownloadSnapshot, progress: Map<String, DownloadProgress>): DownloadMarks {
            val songs = HashMap<String, RowBadge>(snapshot.songs.size + snapshot.jobs.size)
            val local = HashMap<Long, RowBadge>()
            for (song in snapshot.songs.values) {
                if (song.missing) continue
                songs[song.videoId] = RowBadge.DONE
                mediaStoreId(song.uri)?.let { local[it] = RowBadge.DONE }
            }
            for ((id, job) in snapshot.jobs) {
                if (snapshot.isDownloaded(id)) continue
                songs[id] = badgeOf(job, progress[id])
            }
            val collections = HashMap<String, CollectionDownload>(snapshot.collections.size)
            for (collection in snapshot.collections.values) collections[collection.id] = stateOf(collection, snapshot, progress)
            return DownloadMarks(songs, local, collections)
        }

        /** A job's badge: running while bytes come in, else as its state says. */
        fun badgeOf(job: DownloadJob, progress: DownloadProgress?): RowBadge = when (job.state) {
            DownloadJob.STATE_PAUSED -> RowBadge(DownloadMark.PAUSED, job.partial?.let { fractionOf(it.bytes, it.length) })
            DownloadJob.STATE_FAILED -> RowBadge(DownloadMark.FAILED)
            else -> if (progress != null) RowBadge(DownloadMark.RUNNING, progress.fraction.takeIf { progress.total > 0 })
            else RowBadge(DownloadMark.QUEUED)
        }

        /** How far [collection]'s songs are. */
        fun stateOf(collection: DownloadCollection, snapshot: DownloadSnapshot, progress: Map<String, DownloadProgress>): CollectionDownload {
            val ids = collection.songIds.distinct()
            if (ids.isEmpty()) return CollectionDownload.Off
            var done = 0
            var partial = 0f
            var active = 0
            var paused = 0
            var moving = 0
            for (id in ids) {
                if (snapshot.isDownloaded(id)) {
                    done++
                    continue
                }
                val job = snapshot.jobs[id] ?: continue
                when (job.state) {
                    DownloadJob.STATE_QUEUED -> {
                        active++
                        progress[id]?.let {
                            partial += it.fraction
                            moving++
                        }
                    }
                    DownloadJob.STATE_PAUSED -> {
                        active++
                        paused++
                    }
                }
            }
            return when {
                active > 0 -> CollectionDownload.Running(
                    done, ids.size, ((done + partial) / ids.size).coerceIn(0f, 1f), paused = paused == active,
                    waiting = paused < active && moving == 0,
                )
                done == ids.size -> CollectionDownload.Done
                else -> CollectionDownload.Partial(ids.size - done)
            }
        }

        /**
         * A page's Download action ([collectionId]: the album's or playlist's id) over the songs it shows ([songIds], YouTube Music
         * songs only): the collection's own state once it is downloaded, with songs added to it since counted as [Partial] once
         * nothing runs; before, the songs already downloaded on their own (all of them: [Done]; some: "Download 3 more").
         */
        fun page(marks: DownloadMarks, collectionId: String?, songIds: List<String>): CollectionDownload {
            val ids = songIds.distinct()
            val own = marks.collection(collectionId)
            if (ids.isEmpty() || own is CollectionDownload.Running) return own
            val badges = ids.map { marks.songs[it]?.mark }
            if (badges.any { it.isActive() }) return running(marks, ids)
            val missing = badges.count { it != DownloadMark.DONE }
            return when {
                missing == 0 -> CollectionDownload.Done
                missing == ids.size && own == CollectionDownload.Off -> CollectionDownload.Off
                else -> CollectionDownload.Partial(missing)
            }
        }

        private fun DownloadMark?.isActive() = this == DownloadMark.QUEUED || this == DownloadMark.RUNNING || this == DownloadMark.PAUSED

        /** A page's songs downloaded one by one, some still on their way: counted as the collection would be. */
        private fun running(marks: DownloadMarks, ids: List<String>): CollectionDownload {
            var done = 0
            var partial = 0f
            var active = 0
            var paused = 0
            var moving = 0
            for (id in ids) {
                val badge = marks.songs[id] ?: continue
                when (badge.mark) {
                    DownloadMark.DONE -> done++
                    DownloadMark.RUNNING -> {
                        active++
                        moving++
                        partial += badge.fraction ?: 0f
                    }
                    DownloadMark.QUEUED -> active++
                    DownloadMark.PAUSED -> {
                        active++
                        paused++
                    }
                    else -> Unit
                }
            }
            return CollectionDownload.Running(
                done, ids.size, ((done + partial) / ids.size).coerceIn(0f, 1f), paused = active > 0 && paused == active,
                waiting = paused < active && moving == 0,
            )
        }

        private fun fractionOf(bytes: Long, length: Long): Float? = if (length <= 0) null else (bytes.toFloat() / length).coerceIn(0f, 1f)

        /** The media store row id at the end of a `content://` address; null for a private file. */
        fun mediaStoreId(uri: String): Long? {
            if (!uri.startsWith("content://")) return null
            return uri.substringAfterLast('/').toLongOrNull()
        }

        /**
         * The marks of [downloads], worked out on [Dispatchers.Default] whenever the downloads or their sampled progress change, at
         * most every [Downloads.PROGRESS_SAMPLE_MS] (the latest always comes through), and kept while anything follows them.
         */
        fun follow(downloads: DownloadsViewModel.DownloadsPort, scope: CoroutineScope): StateFlow<DownloadMarks> =
            combine(downloads.snapshot, downloads.progress) { snapshot, progress -> snapshot to progress }
                .throttleLatest(Downloads.PROGRESS_SAMPLE_MS)
                .map { (snapshot, progress) -> of(snapshot, progress) }
                .flowOn(Dispatchers.Default)
                .stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), EMPTY)

        /** A list off screen for this long stops the marks being worked out. */
        private const val STOP_AFTER_MS = 5_000L

        /** The badge [item] shows with [marks]: a song's own (the Downloads page) or the followed one; a collection's once whole. */
        fun badgeOf(item: LibraryItem, marks: DownloadMarks): RowBadge = when (item) {
            is LibraryItem.SongRow -> if (item.download != DownloadMark.NONE) RowBadge(item.download, item.fraction) else marks.of(item.song)
            is LibraryItem.PlaylistRow -> collectionBadge(marks.collection(collectionOf(item)))
            is LibraryItem.OnlineRow -> collectionBadge(marks.collection(item.page.browseId))
            else -> RowBadge.NONE
        }

        /** The download id of a playlist row: one of the account's (its browse id), one of the user's own, or (Downloads) its own. */
        fun collectionOf(row: LibraryItem.PlaylistRow): String? = when {
            row.smart != null -> null
            row.online != null -> row.online
            row.playlistId != null -> localPlaylistId(row.playlistId)
            else -> row.key
        }

        private fun collectionBadge(state: CollectionDownload): RowBadge = when (state) {
            CollectionDownload.Done -> RowBadge.DONE
            is CollectionDownload.Running -> RowBadge(if (state.paused) DownloadMark.PAUSED else DownloadMark.RUNNING, state.fraction)
            else -> RowBadge.NONE
        }

        /** The id of the user's own playlist [playlistId] downloaded as a whole. */
        fun localPlaylistId(playlistId: String): String = DownloadCollection.LOCAL_PLAYLIST_PREFIX + playlistId
    }
}
