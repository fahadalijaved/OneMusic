package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext

/**
 * The lists of what plays offline that the screens show besides the downloads themselves, worked out off the main thread and only
 * while a screen follows them.
 */
interface OfflineLists {
    /** YouTube Music songs whole in the song cache and not downloaded, most recently played first ("Also ready offline"). */
    val alsoReady: Flow<List<Song>>

    /** YouTube Music songs played lately that play offline (downloaded or whole in the song cache), latest first. */
    val recentReady: Flow<List<Song>>

    companion object {
        /** At most this many songs in [recentReady]. */
        const val RECENT_MAX = 20

        /**
         * The lists from the song cache's whole songs ([fullyCached], named by [songsOf]), the downloads, what plays offline
         * ([readyIds]) and the listening history ([listening], latest month first).
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        fun of(
            fullyCached: StateFlow<Set<String>>,
            songsOf: (Collection<String>) -> List<Song>,
            downloads: StateFlow<DownloadSnapshot>,
            readyIds: StateFlow<Set<String>>,
            listening: suspend () -> List<StoredBucket>,
            scope: CoroutineScope,
            io: CoroutineDispatcher = Dispatchers.IO,
        ): OfflineLists = object : OfflineLists {
            override val alsoReady: Flow<List<Song>> =
                combine(fullyCached, downloads) { cached, snapshot -> cached.filterTo(HashSet()) { !snapshot.isDownloaded(it) } }
                    .distinctUntilChanged()
                    .mapLatest { ids -> if (ids.isEmpty()) emptyList() else withContext(io) { alsoReadyOf(ids, songsOf(ids), runCatching { listening() }.getOrDefault(emptyList())) } }
                    .shareIn(scope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)

            override val recentReady: Flow<List<Song>> =
                readyIds
                    .mapLatest { ids -> if (ids.isEmpty()) emptyList() else withContext(io) { recentOf(ids, runCatching { listening() }.getOrDefault(emptyList())) } }
                    .distinctUntilChanged()
                    .shareIn(scope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)
        }

        private const val STOP_MS = 5_000L

        /**
         * The songs of [ids]: as the song cache names them ([named]), else as the listening history does; most recently played first,
         * then by title. A song neither knows the name of is left out.
         */
        fun alsoReadyOf(ids: Set<String>, named: List<Song>, months: List<StoredBucket>): List<Song> {
            val (last, entries) = history(months)
            val byId = named.associateBy { it.videoId }
            return ids.mapNotNull { id -> byId[id] ?: entries[id]?.let(::songOf) }
                .sortedWith(compareByDescending<Song> { last[it.videoId] ?: 0L }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        }

        /** The YouTube Music songs of [months] that are in [ready], latest played first, at most [RECENT_MAX]. */
        fun recentOf(ready: Set<String>, months: List<StoredBucket>): List<Song> {
            val (last, entries) = history(months)
            return last.entries.asSequence()
                .filter { it.key in ready }
                .sortedByDescending { it.value }
                .mapNotNull { entries[it.key]?.let(::songOf) }
                .take(RECENT_MAX)
                .toList()
        }

        /** The last time each YouTube Music song played, and its entry (the newest month's). */
        private fun history(months: List<StoredBucket>): Pair<Map<String, Long>, Map<String, TrackEntry>> {
            val last = HashMap<String, Long>()
            val entries = HashMap<String, TrackEntry>()
            for (month in months) for (track in month.tracks) {
                if (!YouTubeUris.isVideoId(track.id)) continue
                entries.putIfAbsent(track.id, track)
                last[track.id] = maxOf(last[track.id] ?: 0L, track.last)
            }
            return last to entries
        }

        private fun songOf(entry: TrackEntry): Song? =
            if (entry.title.isBlank()) null else Song(entry.id, entry.title, entry.artist, entry.art, albumName = entry.album)
    }
}
