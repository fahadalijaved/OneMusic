package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.settings.SmartLimits
import com.fahadali.onemusic.engine.settings.SmartSources
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What Smart downloads keeps downloaded, worked out on values alone: the songs of its sources, in order, within its storage cap.
 *
 *  - **Favourites** first: the Favourites tab's YouTube Music songs, newest first.
 *  - **On repeat** next: the [ON_REPEAT_SIZE] songs played most in the last [ON_REPEAT_DAYS] days ([onRepeat]).
 *
 * The cap counts what Smart downloads holds itself (every download it made, the songs it fetched for a followed playlist too, and its
 * queued ones), run after run; a song the listener downloaded is there already and costs it nothing. A song that does not fit is
 * passed over, and the next one is tried.
 *
 * Only songs Smart downloads made itself ever go, and only once they have left every source (unliked, no longer played) and are in
 * no downloaded album or playlist: a song the listener downloaded is never removed by it. Lowering the cap stops new Smart downloads
 * until what it holds is under the cap again; nothing is deleted for it.
 */
object SmartDownloadsPlanner {

    const val ON_REPEAT_SIZE = 50
    const val ON_REPEAT_DAYS = 30

    /** What a run does: download [add], remove [remove] (downloads and queued ones), and what Smart downloads then holds ([usedBytes]). */
    data class Plan(val add: List<Song>, val remove: Set<String>, val usedBytes: Long)

    /**
     * The songs played most from the listening history ([months]) in the [days] days up to [today], most plays first (the latest
     * play breaks ties), at most [limit]; YouTube Music songs only (a file on the phone is offline already).
     */
    fun onRepeat(months: List<StoredBucket>, today: LocalDate, days: Int = ON_REPEAT_DAYS, limit: Int = ON_REPEAT_SIZE): List<Song> {
        val from = today.minusDays((days - 1).toLong())
        val plays = HashMap<String, Int>()
        val last = HashMap<String, Long>()
        val named = HashMap<String, Song>()
        for (month in months) for (track in month.tracks) {
            if (!YouTubeUris.isVideoId(track.id)) continue
            val recent = track.days.entries.sumOf { (day, stats) ->
                val date = runCatching { LocalDate.parse(day) }.getOrNull()
                if (date != null && !date.isBefore(from) && !date.isAfter(today)) stats.plays else 0
            }
            if (recent <= 0) continue
            plays[track.id] = (plays[track.id] ?: 0) + recent
            last[track.id] = maxOf(last[track.id] ?: 0L, track.last)
            named.putIfAbsent(
                track.id,
                Song(videoId = track.id, title = track.title, artist = track.artist, thumbnailUrl = track.art, albumName = track.album),
            )
        }
        return plays.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { last[it.key] ?: 0L })
            .take(limit)
            .mapNotNull { named[it.key] }
    }

    /** Whether Smart downloads may remove [song]: its own, and in no downloaded album or playlist. */
    private fun smartOnly(song: DownloadedSong, inCollections: Set<String>) =
        song.origin == DownloadOrigin.SMART && song.videoId !in inCollections

    /**
     * The plan for [snapshot]: [favourites], then [onRepeat], within [capBytes]; [estimate] says what a song not downloaded yet will
     * take.
     */
    fun plan(
        favourites: List<Song>,
        onRepeat: List<Song>,
        snapshot: DownloadSnapshot,
        capBytes: Long,
        estimate: (Song) -> Long,
    ): Plan {
        val wanted = (favourites + onRepeat).filter { it.isOnline() }.distinctBy { it.videoId }
        val wantedIds = wanted.mapTo(HashSet()) { it.videoId }
        val inCollections = snapshot.collections.values.flatMapTo(HashSet()) { it.songIds }

        val remove = LinkedHashSet<String>()
        snapshot.songs.values.filter { smartOnly(it, inCollections) && it.videoId !in wantedIds }.forEach { remove += it.videoId }
        snapshot.jobs.values
            .filter { it.origin == DownloadOrigin.SMART && it.collectionId == null && it.videoId !in wantedIds && it.videoId !in inCollections }
            .forEach { remove += it.videoId }

        // Everything Smart downloads fetched counts, in a downloaded playlist or not: the songs it fetched for a followed playlist were
        // charged when they were fetched, and stay charged (only removing them is off limits).
        var used = snapshot.songs.values.filter { it.origin == DownloadOrigin.SMART && !it.missing && it.videoId !in remove }.sumOf { it.sizeBytes } +
            snapshot.jobs.values.filter { it.origin == DownloadOrigin.SMART && it.videoId !in remove && it.videoId !in snapshot.songs }
                .sumOf { estimate(it.song.toSong()) }

        val add = ArrayList<Song>()
        for (song in wanted) {
            if (snapshot.isDownloaded(song.videoId) || song.videoId in snapshot.jobs) continue
            val cost = estimate(song)
            if (used + cost > capBytes) continue
            add += song
            used += cost
        }
        return Plan(add, remove, used)
    }

    /** The bytes [song] will take at [kbps], from its length (a song whose length is not known counts as four minutes). */
    fun estimate(song: Song, kbps: Int): Long {
        val seconds = (song.durationMillis() / 1000).takeIf { it > 0 } ?: UNKNOWN_SECONDS
        return DownloadPlanner.estimatedBytes(kbps, seconds)
    }

    const val UNKNOWN_SECONDS = 240L
}

/**
 * Smart downloads, run by the background job (on Wi-Fi while charging, every 12 hours or so, and when the app opens after a day
 * without a run): what [SmartDownloadsPlanner] plans is downloaded and removed, then the downloaded playlists are followed
 * ([CollectionFollow]) within what is left of the cap. Downloads it asks for never start the foreground service ([Downloads.download]
 * with no host): the job drains them itself, in its own window.
 *
 * A run that went through everything to the end is stamped ([DeviceKeys.SMART_LAST_RUN]); one cut short is due again.
 */
class SmartDownloads(
    private val downloads: Downloads,
    private val settings: SettingsStore,
    private val device: SettingsStore,
    private val sources: Sources,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val pauseMs: Long = CollectionFollow.PAUSE_MS,
) {

    /** Where the songs come from, and how the listener is asked about a big batch. */
    interface Sources {
        /** The Favourites tab's YouTube Music songs, newest first. */
        suspend fun favourites(): List<Song>

        /** The listening history, newest month first. */
        suspend fun listening(): List<StoredBucket>

        /** One of the listener's own playlists' songs, in order; null when it is gone. */
        suspend fun localPlaylist(id: String): List<Song>?

        suspend fun firstPage(browseId: String): Result<OnlineMusic.SongPage>

        suspend fun morePage(token: String): Result<OnlineMusic.SongPage>

        /** [count] new songs of [collection] are over [CollectionFollow.ASK_ABOVE]: ask before downloading them. */
        fun askToFollow(collection: DownloadCollection, count: Int)
    }

    /** What a run did. */
    data class Outcome(val added: Int, val removed: Int, val asked: Int, val complete: Boolean)

    private val running = Mutex()

    /**
     * One run, when Smart downloads is on (null when it is off). [approved]: the collection whose big batch the listener said yes to
     * (the notification's Download). One run at a time: a second waits for the first.
     */
    suspend fun run(approved: String? = null): Outcome? {
        if (!settings[Keys.SMART_DOWNLOADS]) return null
        return running.withLock { runNow(approved) }
    }

    /** Whether a catch-up is due: Smart downloads on, and no complete run for [CATCH_UP_MS]. */
    fun catchUpDue(): Boolean = settings[Keys.SMART_DOWNLOADS] && clock() - device[DeviceKeys.SMART_LAST_RUN] >= CATCH_UP_MS

    private suspend fun runNow(approved: String?): Outcome {
        downloads.start()
        val snapshot = downloads.snapshot.first { it.loaded }
        val chosen = settings[Keys.SMART_DOWNLOADS_SOURCES].toSet()
        val cap = SmartLimits.bytes(settings[Keys.SMART_DOWNLOADS_LIMIT])
        val kbps = DownloadPlanner.maxKbps(settings[Keys.DOWNLOAD_QUALITY])
        val estimate = { song: Song -> SmartDownloadsPlanner.estimate(song, kbps) }

        val favourites = if (SmartSources.FAVORITES in chosen) runCatching { sources.favourites() }.getOrDefault(emptyList()) else emptyList()
        val today = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()
        val onRepeat = if (SmartSources.ON_REPEAT in chosen) {
            SmartDownloadsPlanner.onRepeat(runCatching { sources.listening() }.getOrDefault(emptyList()), today)
        } else {
            emptyList()
        }
        val plan = SmartDownloadsPlanner.plan(favourites, onRepeat, snapshot, cap, estimate)
        var removed = 0
        if (plan.remove.isNotEmpty()) removed = (downloads.remove(plan.remove) as? RemoveResult.Removed)?.count ?: 0
        if (plan.add.isNotEmpty()) downloads.download(plan.add, origin = DownloadOrigin.SMART, host = false)

        var used = plan.usedBytes
        var added = plan.add.size
        var asked = 0
        var complete = true
        if (SmartSources.FOLLOWED in chosen) {
            for (collection in snapshot.collections.values.sortedBy { it.addedAt }) {
                val source = CollectionFollow.sourceOf(collection) ?: continue
                val listing = when (source) {
                    is CollectionFollow.Source.Online -> CollectionFollow.readWholePlaylist(
                        first = { sources.firstPage(source.browseId) },
                        more = { sources.morePage(it) },
                        pauseMs = pauseMs,
                    )
                    CollectionFollow.Source.Favourites ->
                        CollectionFollow.Listing(runCatching { sources.favourites() }.getOrDefault(emptyList()), complete = true)
                    is CollectionFollow.Source.Local -> sources.localPlaylist(source.playlistId)
                        ?.let { CollectionFollow.Listing(it, complete = true) } ?: continue
                }
                if (!listing.complete) complete = false
                val fresh = CollectionFollow.newTracks(listing.songs.filter { it.isOnline() }, collection)
                if (fresh.isEmpty()) continue
                if (fresh.size > CollectionFollow.ASK_ABOVE && approved != collection.id) {
                    sources.askToFollow(collection, fresh.size)
                    asked++
                    continue
                }
                val handled = LinkedHashSet<String>()
                val take = ArrayList<Song>()
                var fetched = 0
                for (song in fresh) {
                    // Already on the phone for some other reason: it joins the collection without being fetched again.
                    if (!snapshot.isDownloaded(song.videoId)) {
                        val cost = estimate(song)
                        if (used + cost > cap) continue
                        used += cost
                        fetched++
                    }
                    handled += song.videoId
                    take += song.let { if (it.thumbnailUrl.isNullOrBlank()) it.copy(thumbnailUrl = listing.cover ?: collection.thumbnailUrl) else it }
                }
                if (handled.isEmpty()) continue
                // Read again: the listener may have removed this collection meanwhile, and writing it back would bring it back.
                val current = downloads.snapshot.value.collections[collection.id] ?: continue
                val order = CollectionFollow.listingToRecord(listing.songs, current, handled)
                downloads.download(songs = take, collection = current, origin = DownloadOrigin.SMART, host = false, order = order)
                added += fetched
            }
        }
        if (complete) device[DeviceKeys.SMART_LAST_RUN] = clock()
        TrackLog.d(TAG, "smart downloads: +$added -$removed, asked $asked, ${if (complete) "complete" else "cut short"}")
        return Outcome(added, removed, asked, complete)
    }

    companion object {
        private const val TAG = "OM/Download"

        /** Opening the app runs Smart downloads when it has not run to the end for this long. */
        const val CATCH_UP_MS = 24L * 60 * 60 * 1000
    }
}
