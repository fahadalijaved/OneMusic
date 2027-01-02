package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.DownloadLyrics
import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Downloads: what the screens, playback and the download hosts ask of them. One per process (the app's graph).
 *
 *  - [snapshot]: the finished downloads, the collections and the unfinished jobs, immutable; every lookup ([isDownloaded], [fileFor])
 *    is a map read, safe on any thread.
 *  - [progress]: the bytes of the running downloads, sampled at most every [sampleMs] (a sample of the latest, not a debounce), and
 *    only while something runs.
 *  - [batch]: the downloads of this sitting, for the notification and the In progress header.
 *
 * Every call returns at once; the work (the journal, the files) runs on [io]. The engine ([DownloadEngine]) is drained by a host
 * the app provides ([onWork] asks for one: the foreground service after a tap, else the background job).
 */
class Downloads(
    private val dir: () -> File,
    private val settings: SettingsStore,
    private val runtime: RuntimeState,
    private val scope: CoroutineScope,
    private val destination: DownloadDestination,
    private val tagger: () -> MediaTagger,
    private val resolver: DownloadResolver = DownloadResolver.YouTube,
    private val downloader: Downloader = Downloader(),
    /** Throws [videoId]'s song-cache copy away once its download is in place. */
    private val discardCached: (videoId: String) -> Unit = {},
    private val io: CoroutineDispatcher = defaultDispatcher,
    private val clock: () -> Long = System::currentTimeMillis,
    workers: Int = WORKERS,
    private val sampleMs: Long = PROGRESS_SAMPLE_MS,
    /** The song cache's whole copies: a download made from one spends no data. */
    cacheCopies: SongCacheCopies = SongCacheCopies.None,
    /** Opus into Ogg (High quality, and Opus copies from the song cache). */
    remuxer: OggRemuxer = OggRemuxer.None,
    /** The lyrics written into each file ([com.fahadali.onemusic.engine.download.tag.LyricsTag]). */
    lyrics: DownloadLyrics = DownloadLyrics.None,
    /** The album of a song that came without one. */
    albums: SongAlbums = SongAlbums.None,
) : DownloadedFiles {

    /** Asks the app for a host to drain the queue (called off the main thread after work was added). */
    @Volatile
    var onWork: () -> Unit = {}

    private val index by lazy { DownloadIndex(File(dir(), DownloadPaths.INDEX), scope, io, clock) }
    private val journal by lazy { DownloadJournal(File(dir(), DownloadPaths.JOURNAL), scope, io, clock) }

    private val batchState = DownloadBatch()
    val batch: StateFlow<DownloadBatch.State> get() = batchState.state

    private val engine by lazy {
        DownloadEngine(
            dir, index, journal, settings, runtime, destination, resolver, downloader, tagger, discardCached, batchState, io, clock, workers,
            cacheCopies, remuxer, lyrics, albums,
        )
    }

    private val mutableSnapshot = MutableStateFlow(DownloadSnapshot.EMPTY)
    val snapshot: StateFlow<DownloadSnapshot> = mutableSnapshot.asStateFlow()

    private val mutableProgress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = mutableProgress.asStateFlow()

    private val mutableStopped = MutableStateFlow<WaitReason?>(null)

    /** Why the drain was stopped by the system (time limit, the job's window), until a drain starts again; null otherwise. */
    val stoppedFor: StateFlow<WaitReason?> = mutableStopped.asStateFlow()

    @Volatile
    private var started = false
    private val startLock = Any()

    /** Reads the stores (off the main thread) and follows them into [snapshot]. Called by the first use; cheap after that. */
    fun start() {
        synchronized(startLock) {
            if (started) return
            started = true
        }
        scope.launch(io) {
            index.load()
            journal.load()
            combine(index.value.filterNotNull(), journal.value.filterNotNull()) { idx, jobs ->
                DownloadSnapshot(idx.songs, idx.collections, jobs.jobs.associateBy { it.videoId }, loaded = true)
            }.collect { mutableSnapshot.value = it }
        }
    }

    override fun fileFor(videoId: String): DownloadedFile? =
        snapshot.value.songs[videoId]?.takeIf { !it.missing }?.let { DownloadedFile(it.uri, it.path, it.mime, it.sizeBytes) }

    fun isDownloaded(videoId: String): Boolean = snapshot.value.isDownloaded(videoId)

    override fun markMissing(videoId: String) {
        scope.launch(io) {
            index.markMissing(videoId)
            TrackLog.w(TAG, "a downloaded file is missing", about = videoId)
        }
    }

    /**
     * Asks for [songs] to be downloaded (YouTube Music songs only; songs on the phone are left out), as [collection]'s when one is
     * given. Returns at once with the count; the journal is written on [io] before a host is asked for. With [host] false (the
     * background job asking, which drains itself) no host is asked for: a job never starts the foreground service.
     */
    fun download(
        songs: List<Song>,
        collection: DownloadCollection? = null,
        origin: String = DownloadOrigin.USER,
        allowMetered: Boolean = false,
        host: Boolean = true,
        /** The collection's songs in its own order, when [songs] are only its new ones (a followed playlist). */
        order: List<String>? = null,
    ): EnqueueResult {
        start()
        val online = songs.filter { it.isOnline() }.distinctBy { it.videoId }
        if (online.isEmpty()) return EnqueueResult.Nothing
        val now = snapshot.value
        val already = online.count { now.isDownloaded(it.videoId) || now.jobs[it.videoId]?.state == DownloadJob.STATE_QUEUED }
        val wanted = online.filter { !now.isDownloaded(it.videoId) }
        scope.launch(io) {
            collection?.let {
                index.putCollection(it.copy(songIds = order ?: online.map(Song::videoId), addedAt = it.addedAt.takeIf { at -> at > 0 } ?: clock()))
            }
            if (collection == null && origin == DownloadOrigin.USER) index.markSingle(online.map(Song::videoId).filter(now::isDownloaded))
            val added = journal.add(wanted.map(SongMeta::of), collection?.id, origin, clock(), allowMetered)
            added.forEach { batchState.queued(it.videoId, it.song.title, it.collectionId) }
            journal.flush()
            if (added.isNotEmpty()) {
                if (host) requestWork() else engine.poke()
            }
        }
        return EnqueueResult.Queued(added = online.size - already, already = already)
    }

    /**
     * Pauses [ids] (the listener's pause: they stay paused until resumed). Their transfers stop now, and the drain leaves them alone
     * until the journal says Paused, so a stopped transfer cannot be picked up again in between.
     */
    fun pause(ids: Set<String>): Job {
        engine.holdBack(ids)
        return scope.launch(io) {
            try {
                journal.updateAll({ it.videoId in ids && it.state == DownloadJob.STATE_QUEUED }) { it.copy(state = DownloadJob.STATE_PAUSED) }
            } finally {
                engine.release(ids)
            }
        }
    }

    fun resume(ids: Set<String>): Job =
        scope.launch(io) {
            journal.updateAll({ it.videoId in ids && it.state == DownloadJob.STATE_PAUSED }) { it.copy(state = DownloadJob.STATE_QUEUED) }
            requestWork()
        }

    /**
     * The listener's Pause all: every queued download is paused until resumed. The running ones stop now and are not picked up again
     * before the journal says Paused.
     */
    suspend fun pauseAll() {
        val ids = HashSet(engine.running.keys).apply {
            snapshot.value.jobs.values.filterTo(HashSet()) { it.state == DownloadJob.STATE_QUEUED }.mapTo(this) { it.videoId }
        }
        engine.holdBack(ids)
        try {
            withContext(io) {
                journal.updateAll({ it.state == DownloadJob.STATE_QUEUED }) { it.copy(state = DownloadJob.STATE_PAUSED) }
            }
        } finally {
            engine.release(ids)
        }
    }

    /**
     * The system stops [host] ([reason]: the service's time limit, the job's window ending): when [host] is the one draining, the drain
     * stops now with every partial kept and the jobs left queued, to go on later (waits at most [STOP_BOUND_MS]), and the rows say why.
     * Another host's drain is not touched, and a host only waiting for its turn has nothing to stop. Returns whether a drain stopped.
     */
    suspend fun stop(reason: WaitReason, host: Job): Boolean {
        if (!engine.holdsLease(host)) return false
        mutableStopped.value = reason
        val stopped = engine.stop(STOP_BOUND_MS, host)
        // It let go in between: another host may hold the lease now, and the rows are its to explain.
        if (!stopped) mutableStopped.compareAndSet(reason, null)
        return stopped
    }

    fun resumeAll(): Job =
        scope.launch(io) {
            journal.updateAll({ it.state == DownloadJob.STATE_PAUSED }) { it.copy(state = DownloadJob.STATE_QUEUED) }
            requestWork()
        }

    /**
     * The one-shot "Download now" / "Download using mobile data this time": the queued downloads among [ids] (all queued ones when
     * null) may run on mobile data although Downloads are set to Wi-Fi only. Only these downloads; the setting stays as it is.
     */
    fun allowMetered(ids: Set<String>? = null): Job =
        scope.launch(io) {
            journal.updateAll({ (ids == null || it.videoId in ids) && it.state != DownloadJob.STATE_FAILED && !it.allowMetered }) {
                it.copy(allowMetered = true)
            }
            requestWork()
        }

    /** Tries failed downloads again. */
    fun retry(ids: Set<String>): Job =
        scope.launch(io) {
            journal.updateAll({ it.videoId in ids && it.state == DownloadJob.STATE_FAILED }) {
                it.copy(state = DownloadJob.STATE_QUEUED, failure = null, attempts = 0)
            }
            requestWork()
        }

    /**
     * Calls off unfinished downloads: their jobs and partials go. Their transfers stop now and are not picked up again before the
     * journal has dropped them (a transfer started in between could otherwise finish a download the listener called off).
     */
    fun cancel(ids: Set<String>): Job {
        engine.holdBack(ids)
        return scope.launch(io) {
            try {
                // The transfers have wound down before their partials go (each is cancelled at its next buffer).
                withTimeoutOrNull(STOP_BOUND_MS) { engine.running.filterKeys { it in ids }.values.forEach { it.job.join() } }
                val gone = journal.remove(ids)
                gone.forEach { job -> job.partial?.let { File(File(dir(), DownloadPaths.PARTIAL), it.file).delete() } }
                ids.forEach(batchState::forget)
            } finally {
                engine.release(ids)
            }
        }
    }

    /**
     * Removes finished downloads (their files too) and calls off unfinished ones among [ids]. Returns how many and how big. Files in
     * Music this install does not own (found again after a reinstall) need Android's confirm: they are left, with their records, and
     * [RemoveResult.NeedsConsent] carries the one confirm for all of them; once it is accepted, [forgetRemoved] drops their records.
     */
    suspend fun remove(ids: Set<String>): RemoveResult = withContext(io) {
        cancel(ids).join()
        val records = index.load().songs
        val foreign = ids.mapNotNull { records[it] }.filter { !it.owned && it.uri.startsWith("content://") && !it.missing }
        val consent = if (foreign.isEmpty()) null else destination.deleteRequest(foreign.map { it.uri })
        val waiting = if (consent != null) foreign.mapTo(LinkedHashSet()) { it.videoId } else emptySet()
        val gone = index.remove(ids - waiting)
        gone.forEach { song -> runCatching { destination.delete(song.uri) } }
        val removed = RemoveResult.Removed(gone.size, gone.sumOf { it.sizeBytes })
        if (consent == null) removed else RemoveResult.NeedsConsent(waiting, consent, removed, foreign.sumOf { it.sizeBytes })
    }

    /** Android's confirm deleted the files of [ids] ([RemoveResult.NeedsConsent]): their records go too. */
    suspend fun forgetRemoved(ids: Set<String>): RemoveResult.Removed = withContext(io) {
        val gone = index.remove(ids)
        RemoveResult.Removed(gone.size, gone.sumOf { it.sizeBytes })
    }

    /** The downloads a re-tag pass may rewrite: this install's own files only (another install's need Android's confirm). */
    fun retaggable(): List<DownloadedSong> = snapshot.value.songs.values.filter { it.owned && !it.missing }

    /** Every download's record, read on [io] (a pass over the downloads, as "Add lyrics to downloaded songs"). */
    suspend fun records(): List<DownloadedSong> = withContext(io) { index.load().songs.values.toList() }

    /** Whether a drain holds the queue now (a pass that rewrites files waits for it). */
    val draining: Boolean get() = engine.draining

    /** Where the files are, for a pass that reads and writes them back. */
    val files: DownloadDestination get() = destination

    /** A pass rewrote [videoId]'s file in place (lyrics added): its record takes the new size. IO. */
    suspend fun rewritten(videoId: String, sizeBytes: Long) = withContext(io) {
        index.updateSong(videoId) { it.copy(sizeBytes = sizeBytes) }
    }

    /**
     * After a reinstall (or a restore, or a new phone), when the index is missing or empty: the files in Music/OneMusic that carry a
     * video id ([DownloadRelink]) become downloads again, with no data spent. Returns how many were found. IO.
     */
    suspend fun relink(relink: DownloadRelink): Int = withContext(io) {
        start()
        if (index.load().songs.isNotEmpty()) return@withContext 0
        val found = relink.records(clock())
        val added = index.putAll(found)
        if (added > 0) TrackLog.d(TAG, "found $added downloads again")
        added
    }

    /** Whether the index holds no download (nothing to show; a reinstall may have left files to find again). IO. */
    suspend fun indexEmpty(): Boolean = withContext(io) { index.load().songs.isEmpty() }

    /**
     * Moves every download of this install that is not at [to] there (the Location setting changed): copied, put in its place, the
     * record pointed at it, the old file deleted. Another install's files stay where they are (they cannot be deleted without
     * Android's confirm). Returns how many moved. IO.
     */
    suspend fun move(to: DownloadStore.Location): Int = withContext(io) {
        if (!destination.canWriteTo(to)) return@withContext 0
        var moved = 0
        val scratch = File(dir(), DownloadPaths.PARTIAL).apply { mkdirs() }
        for (song in index.load().songs.values) {
            coroutineContext.ensureActive()
            if (!song.owned || song.missing || destination.locationOf(song.uri) == to) continue
            val extension = if (song.mime == DownloadEngine.OGG_MIME) DownloadEngine.OGG_EXTENSION else DownloadEngine.EXTENSION
            val temp = File(scratch, "${song.videoId}.move.part")
            val done = runCatching {
                if (!destination.copyOut(song.uri, temp)) return@runCatching false
                val committed = destination.commit(temp, song.song.toSong(), extension, song.mime, to)
                index.updateSong(song.videoId) { it.copy(uri = committed.uri, path = committed.path, sizeBytes = committed.sizeBytes) }
                destination.delete(song.uri)
                true
            }.onFailure { TrackLog.w(TAG, "could not move a download: ${it.message}", about = song.videoId) }.getOrDefault(false)
            temp.delete()
            if (done) moved++
        }
        index.flush()
        moved
    }

    /** How many downloads [move] would move to [to]. */
    fun movableTo(to: DownloadStore.Location): Int =
        snapshot.value.songs.values.count { it.owned && !it.missing && destination.locationOf(it.uri) != to }

    /** Removes a downloaded collection: its card, and the songs that are only in it (not in another, nor downloaded on their own). */
    suspend fun removeCollection(id: String): RemoveResult = withContext(io) {
        val only = index.removeCollection(id)
        if (only.isEmpty()) RemoveResult.Removed(0, 0) else remove(only)
    }

    private var usageAt = Long.MIN_VALUE
    private var usageSpace = 0L to 0L

    /** The downloads' size and the free space where new ones go; the free space is measured at most every 5 s. */
    suspend fun usage(): DownloadUsage = withContext(io) {
        val location = DownloadStore.Location.of(settings[Keys.DOWNLOAD_LOCATION])
        val now = clock()
        if (now - usageAt >= USAGE_CACHE_MS || now < usageAt) {
            usageSpace = destination.space(location)
            usageAt = now
        }
        val songs = index.load().songs.values
        DownloadUsage(songs.sumOf { it.sizeBytes }, songs.size, usageSpace.first, usageSpace.second)
    }

    /** [videoId]'s state while it is not downloaded yet; null when it has no job. */
    fun statusOf(videoId: String): DownloadStatus? {
        val job = snapshot.value.jobs[videoId] ?: return null
        return when (job.state) {
            DownloadJob.STATE_PAUSED -> DownloadStatus.Paused
            DownloadJob.STATE_FAILED -> DownloadStatus.Failed(
                runCatching { DownloadFailure.valueOf(job.failure ?: "") }.getOrDefault(DownloadFailure.UNKNOWN),
            )
            else -> {
                engine.running[videoId]?.let { return DownloadStatus.Running(it.bytes.get(), it.total.get()) }
                val held = engine.heldFor(job) ?: mutableStopped.value
                if (held != null) DownloadStatus.Waiting(held) else DownloadStatus.Queued
            }
        }
    }

    // ---- For the hosts ------------------------------------------------------

    /**
     * Runs the queue until nothing runnable is left. One host at a time: a second waits for the first. [smartHost]: the caller is a
     * Smart downloads job (Wi-Fi, charging, or Update now), so Smart downloads' own songs run too; every other host leaves them queued.
     */
    suspend fun drain(smartHost: Boolean = false) {
        start()
        // Cleared once this host holds the lease, not before: until then the stop that was explained may still be the latest word.
        engine.drain(smartHost, onLeased = { mutableStopped.value = null }, onTransferStarted = ::ensureSampler)
    }

    /** Whether a queued download could run now in the foreground service's or the resume job's drain (Smart downloads' songs wait). */
    fun hasRunnableWork(): Boolean = engine.hasRunnableWork()

    /** Whether any download is queued (runnable or waiting for the network): the background job is kept scheduled while so. */
    suspend fun hasQueuedWork(): Boolean = withContext(io) {
        journal.load()
        engine.hasQueuedWork()
    }

    /** What is queued: the listener's (or the queue's) songs, and Smart downloads' own. IO. */
    data class QueuedWork(val listener: Boolean, val smart: Boolean)

    suspend fun queuedWork(): QueuedWork = withContext(io) {
        val queued = journal.load().jobs.filter { it.state == DownloadJob.STATE_QUEUED }
        QueuedWork(listener = queued.any { it.origin != DownloadOrigin.SMART }, smart = queued.any { it.origin == DownloadOrigin.SMART })
    }

    /** Whether Downloads are set to Wi-Fi only (the background job's network constraint). */
    val wifiOnly: Boolean get() = settings[Keys.DOWNLOAD_WIFI_ONLY]

    /**
     * At app start, on [io]: partials no job has touched for [PARTIAL_MAX_AGE_MS] go (and their jobs start again from the first
     * byte), this app's media store rows left pending by a kill more than an hour ago go, and so do artwork sidecars no download
     * names. Returns whether journaled work is waiting (the app then schedules the background job).
     */
    suspend fun reclaim(): Boolean = withContext(io) {
        start()
        val now = clock()
        val partialDir = File(dir(), DownloadPaths.PARTIAL)
        val stale = partialDir.listFiles()?.filter { it.isFile && now - it.lastModified() >= PARTIAL_MAX_AGE_MS }.orEmpty()
        if (stale.isNotEmpty()) {
            val names = stale.mapTo(HashSet()) { it.name }
            stale.forEach { it.delete() }
            journal.updateAll({ it.partial?.file in names }) { it.copy(partial = null) }
            TrackLog.d(TAG, "reclaimed ${stale.size} stale partials")
        }
        runCatching { destination.reclaimStale(now, PENDING_MAX_AGE_MS) }
        val referenced = index.load().let { idx ->
            idx.songs.values.mapNotNullTo(HashSet()) { MediaTagger.sidecarName(it.art) } +
                idx.collections.values.mapNotNull { MediaTagger.sidecarName(it.thumbnailUrl) }
        }
        runCatching { tagger().reclaimOrphanedArtwork(referenced, now) }
        engine.hasQueuedWork()
    }

    private fun requestWork() {
        engine.poke()
        runCatching { onWork() }.onFailure { TrackLog.w(TAG, "could not start the download host: ${it.message}") }
    }

    private val samplerLock = Any()
    private var sampler: Job? = null

    /** While something runs, [progress] and the batch take the latest bytes every [sampleMs]; once nothing runs, both settle. */
    private fun ensureSampler() = synchronized(samplerLock) {
        if (sampler?.isActive == true) return@synchronized
        sampler = scope.launch {
            while (true) {
                val sample = engine.running.mapValues { (_, run) -> DownloadProgress(run.bytes.get(), run.total.get()) }
                mutableProgress.value = sample
                sample.forEach { (id, p) -> if (p.total > 0) batchState.running(id, p.bytes, p.total) }
                val done = synchronized(samplerLock) {
                    if (engine.running.isEmpty()) {
                        sampler = null
                        true
                    } else {
                        false
                    }
                }
                if (done) break
                delay(sampleMs)
            }
            mutableProgress.value = emptyMap()
        }
    }

    /** The batch was looked at (the Downloads page). */
    fun markBatchSeen() = batchState.markSeen()

    companion object {
        private const val TAG = "OM/Download"

        /** Where the journal, the files and every decision run unless a test says otherwise: never the main thread. */
        val defaultDispatcher: CoroutineDispatcher get() = Dispatchers.IO

        /** Downloads running at once. */
        const val WORKERS = 3

        const val PROGRESS_SAMPLE_MS = 500L

        /** The longest a system stop waits for transfers to wind down (onTimeout must return within seconds). */
        const val STOP_BOUND_MS = 1_000L

        const val USAGE_CACHE_MS = 5_000L

        /** A partial untouched this long is given up on at the next start. */
        const val PARTIAL_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        /** A media store row of ours still pending after this long was left by a kill mid-copy. */
        const val PENDING_MAX_AGE_MS = 60L * 60 * 1000
    }
}

/** What removing downloads did. */
sealed interface RemoveResult {
    /** [count] downloads went, freeing [bytes]. */
    data class Removed(val count: Int, val bytes: Long) : RemoveResult

    /**
     * [removed] went; the files of [ids] were made by another install of the app (before a reinstall) and need Android's [consent]
     * first ([bytes] more). Once it is accepted, [Downloads.forgetRemoved] drops their records.
     */
    data class NeedsConsent(val ids: Set<String>, val consent: DeleteConsent, val removed: Removed, val bytes: Long) : RemoveResult
}
