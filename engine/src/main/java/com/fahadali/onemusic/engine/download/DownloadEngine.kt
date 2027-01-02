package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.DownloadLyrics
import com.fahadali.onemusic.engine.download.tag.LyricsTag
import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.settings.DownloadQualities
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * The drain: takes queued downloads from the [journal] and runs up to [workers] of them at once, until nothing runnable is left. One
 * host drains at a time (the foreground service after a tap, or the background job): [drain] holds a single lease, and a second host
 * asking waits for it, by which time the first has taken any new work too.
 *
 * Each transfer:
 *  0. takes the song from the song cache when the cache holds all of it ([cacheCopies]; no data at all): an MP4 as it is, Opus in
 *     WebM moved into Ogg ([remuxer]); else, for High quality, fetches Opus and moves it into Ogg; else fetches AAC;
 *  1. resolves the stream ([resolver]), measures it, and carries on its partial (`<id>.<itag>.part`) when the rung and the
 *     length are unchanged, with a range from the partial's last byte; otherwise it starts again and deletes the partial;
 *  2. checks the space (64 MB free before it starts, the rest of the song plus headroom every 8 MB), and stands aside between ranges
 *     while the song playing is buffering, so a download never makes it stall;
 *  3. checkpoints the partial in the journal every 4 MB or 5 s;
 *  4. tags the finished file, moves it to its place ([destination]: Music/OneMusic through the media store, or the app's folder),
 *     records it in the [index], drops it from the journal, and throws its song-cache copy away so it is not kept twice.
 *
 * A transfer held by the network (offline, Offline mode, mobile data with Wi-Fi only) is cancelled with its partial kept, and stays
 * queued; the drain ends when only held jobs are left, and the host's job resumes them when the network allows. A song whole in the
 * song cache is never held by the network: it is made from that copy. Smart downloads' own songs run only in a drain of a Smart
 * downloads job ([drain] with `smartHost`), on unmetered networks.
 *
 * Nothing here runs on the main thread: the drain runs on [io], and every decision reads the journal there.
 */
class DownloadEngine internal constructor(
    private val dir: () -> File,
    private val index: DownloadIndex,
    private val journal: DownloadJournal,
    private val settings: SettingsStore,
    private val runtime: RuntimeState,
    private val destination: DownloadDestination,
    private val resolver: DownloadResolver,
    private val downloader: Downloader,
    private val tagger: () -> MediaTagger,
    private val discardCached: (String) -> Unit,
    private val batch: DownloadBatch,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val workers: Int,
    private val cacheCopies: SongCacheCopies = SongCacheCopies.None,
    private val remuxer: OggRemuxer = OggRemuxer.None,
    /** The lyrics written into each file, looked up while the song arrives (Settings > Lyrics > Save lyrics with downloads). */
    private val lyrics: DownloadLyrics = DownloadLyrics.None,
    /** The album of a song that came without one, looked up while it arrives. */
    private val albums: SongAlbums = SongAlbums.None,
) {

    /** One transfer under way: its coroutine and how far it has got (updated by the transfer, read by the sampler). */
    class Running(val job: Job) {
        val bytes = AtomicLong(0)
        val total = AtomicLong(0)
    }

    private val lease = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** The transfers running now, by video id. */
    val running = ConcurrentHashMap<String, Running>()

    @Volatile
    private var drainJob: Job? = null

    /** The host's coroutine that holds the lease now (the job or the service's pass that called [drain]); null between drains. */
    @Volatile
    private var owner: Job? = null

    /** The drain holding the lease is a Smart downloads job's (its songs may run). */
    @Volatile
    private var leaseSmart = false

    /** Ids being paused or called off: the drain does not start them again until their journal edit has landed ([release]). */
    private val stopping = ConcurrentHashMap.newKeySet<String>()

    /** Songs the song cache was thought to hold whole but could not give: they are held by the network like any other, from now on. */
    private val cacheMissed = ConcurrentHashMap.newKeySet<String>()

    /** Whether a host is draining now. */
    val draining: Boolean get() = drainJob?.isActive == true

    /** Something changed (a download asked for, resumed, retried): the drain looks at the journal again. */
    fun poke() {
        wake.trySend(Unit)
    }

    /**
     * Why [job] may not run now, or null when it may; [smartHost] says whether the drain is a Smart downloads job's (by default, the
     * drain running now). With [ignoreCache], as if the song cache held none of it (what holds a transfer that must use the network).
     */
    fun heldFor(job: DownloadJob, smartHost: Boolean = leaseSmart, ignoreCache: Boolean = false): WaitReason? = DownloadPlanner.waitReason(
        network = runtime[NETWORK_STATE],
        offlineReason = runtime[OFFLINE_REASON],
        wifiOnly = settings[Keys.DOWNLOAD_WIFI_ONLY],
        allowMetered = job.allowMetered,
        smart = job.origin == DownloadOrigin.SMART,
        smartHost = smartHost,
        fromCache = !ignoreCache && wholeInCache(job.videoId),
    )

    /** Whether the song cache holds all of [id] and a download can be made of it (a cheap in-memory read). */
    private fun wholeInCache(id: String): Boolean =
        id !in cacheMissed && runCatching { cacheCopies.isWhole(id) }.getOrDefault(false)

    /**
     * Runs the queue until nothing runnable is left (returns then), or until it is cancelled ([stop]). One host at a time; a second
     * caller waits for the first. [smartHost]: the caller is a Smart downloads job, so Smart downloads' songs may run too. [onLeased]
     * runs once the lease is this caller's, before any transfer starts.
     */
    suspend fun drain(smartHost: Boolean = false, onLeased: () -> Unit = {}, onTransferStarted: () -> Unit = {}) {
        val caller = currentCoroutineContext()[Job]
        withContext(io) { drainLeased(caller, smartHost, onLeased, onTransferStarted) }
    }

    private suspend fun drainLeased(caller: Job?, smartHost: Boolean, onLeased: () -> Unit, onTransferStarted: () -> Unit) {
        lease.withLock {
            coroutineScope {
                drainJob = coroutineContext[Job]
                owner = caller
                leaseSmart = smartHost
                onLeased()
                // A change of network or setting: a transfer it now holds stops (its partial kept), and the queue is looked at again.
                val watcher = launch {
                    combine(
                        runtime.flow(NETWORK_STATE),
                        runtime.flow(OFFLINE_REASON),
                        settings.flow(Keys.DOWNLOAD_WIFI_ONLY),
                    ) { _, _, _ -> Unit }.collect {
                        val jobs = journal.jobs().associateBy { it.videoId }
                        for ((id, run) in running) {
                            val job = jobs[id] ?: continue
                            if (heldFor(job) != null) run.job.cancel(HoldCancellation())
                        }
                        wake.trySend(Unit)
                    }
                }
                try {
                    while (true) {
                        val jobs = journal.jobs()
                        val picks = DownloadPlanner.next(jobs, running.keys + stopping, workers - running.size) { heldFor(it) }
                        for (job in picks) start(this, job, onTransferStarted)
                        if (running.isEmpty()) break
                        wake.receive()
                    }
                } finally {
                    watcher.cancel()
                    drainJob = null
                    owner = null
                    leaseSmart = false
                }
            }
        }
    }

    /**
     * Whether a queued job could run now in a drain of the given kind ([smartHost]: a Smart downloads job's; by default the foreground
     * service's or the resume job's, which leave Smart downloads' songs alone). Reads the journal as it stands in memory.
     */
    fun hasRunnableWork(smartHost: Boolean = false): Boolean =
        journal.value.value?.jobs?.any { it.state == DownloadJob.STATE_QUEUED && it.videoId !in stopping && heldFor(it, smartHost) == null } == true

    /** Whether any job is queued, runnable or held: the background job is scheduled while there is. */
    fun hasQueuedWork(): Boolean = journal.value.value?.jobs?.any { it.state == DownloadJob.STATE_QUEUED } == true

    /**
     * Whether [host] (a host's coroutine: the job's run, the service's pass) holds the lease now, itself or through a coroutine of its
     * own. A host still waiting for the lease does not.
     */
    fun holdsLease(host: Job): Boolean = owner?.let { host.isOrHas(it) } == true

    /**
     * Stops the drain of [host] now, when it holds the lease ([holdsLease]); another host's drain is left running, and a host only
     * waiting for the lease has nothing here to stop (cancelling its own coroutine ends the wait). Running transfers are cancelled with
     * their partials kept, and their jobs stay queued. Waits at most [boundMs] for them to wind down (a blocked read is abandoned, not
     * waited out), then makes sure the journal is on disk. Returns whether it stopped a drain.
     */
    suspend fun stop(boundMs: Long, host: Job): Boolean {
        if (!holdsLease(host)) return false
        val job = drainJob
        running.values.forEach { it.job.cancel(HoldCancellation()) }
        job?.cancel(HoldCancellation())
        withTimeoutOrNull(boundMs) {
            job?.join()
            journal.flush()
        }
        return true
    }

    /** Cancels the transfers of [ids] (paused, cancelled or removed by the listener). */
    fun cancelRunning(ids: Set<String>) {
        ids.forEach { id -> running[id]?.job?.cancel(HoldCancellation()) }
    }

    /**
     * Holds [ids] back while the listener's pause or cancel is written: their transfers are cancelled now, and the drain does not
     * start them again (it would, from the journal as it was) until [release].
     */
    fun holdBack(ids: Set<String>) {
        stopping.addAll(ids)
        cancelRunning(ids)
    }

    /** The journal edit for [ids] has landed: the drain may look at them again. */
    fun release(ids: Set<String>) {
        stopping.removeAll(ids)
        poke()
    }

    private fun start(scope: CoroutineScope, job: DownloadJob, onTransferStarted: () -> Unit) {
        val id = job.videoId
        lateinit var entry: Running
        val worker = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { transfer(job, entry) }
        entry = Running(worker)
        // Off the list however it ends, a cancel before it ever started included (its body, and a finally in it, never runs then):
        // a song left on the list would keep the drain waiting for it for good.
        worker.invokeOnCompletion {
            running.remove(id, entry)
            wake.trySend(Unit)
        }
        running[id] = entry
        // A pause or cancel can land between the drain's look at the journal and here: [holdBack] then found no transfer to cancel,
        // and starting it anyway would download the song under a "Paused" row. It marks [stopping] before it looks at [running],
        // and this registers in [running] before it looks at [stopping], so one of the two always sees the other.
        if (id in stopping) {
            worker.cancel()
            return
        }
        onTransferStarted()
        worker.start()
    }

    private fun partialDir(): File = File(dir(), DownloadPaths.PARTIAL).apply { mkdirs() }

    /** A finished file in the partial folder, ready to tag and put in its place. */
    private class Fetched(val file: File, val container: Downloader.Container, val kbps: Int, val itag: Int)

    private suspend fun transfer(job: DownloadJob, run: Running) {
        val id = job.videoId
        var song = job.song.toSong()
        batch.queued(id, song.title, job.collectionId)
        batch.running(id, 0, 0)
        val context = coroutineContext + TrackLog.about(id)
        withContext(context) {
            // The lyrics are looked up while the song arrives, and waited on (what is left of their 30 s) only to tag the file.
            var lyricsLookup: Deferred<LyricsTag.Embeddable?>? = null
            var albumLookup: Deferred<Song?>? = null
            try {
                if (alreadyHere(id)) {
                    journal.remove(setOf(id))
                    batch.done(id)
                    return@withContext
                }
                val quality = settings[Keys.DOWNLOAD_QUALITY]
                val location = DownloadStore.Location.of(settings[Keys.DOWNLOAD_LOCATION])
                DownloadStore.requireFreeSpace(destination.freeBytes(location))
                val asked = song
                lyricsLookup = async { lyricsFor(asked) }
                // Not while the network holds everything but a song made from its copy: that one spends no data at all.
                if (asked.albumName.isNullOrBlank() && !asked.isVideo && heldFor(job, ignoreCache = true) == null) albumLookup = async { albumOf(id) }

                // The song cache first (no data at all), then Opus for High quality, then AAC, which every song has.
                val copy = runCatching { cacheCopies.completeCopyOf(id) }.getOrNull()
                val cached = copy?.let { containerOfCopy(id, it) }
                var fetched: Fetched? = null
                for (route in DownloadPlanner.routes(cached?.second, quality, remuxer.available)) {
                    // Started because the song cache holds it, while the network holds everything else: when that copy could not be
                    // used after all, the song waits like any other instead of fetching.
                    if (route !is DownloadPlanner.Route.CacheCopy && heldFor(job, ignoreCache = true) != null) {
                        cacheMissed += id
                        cached?.first?.delete()
                        batch.queued(id, song.title, job.collectionId)
                        TrackLog.d(TAG, "the song cache could not give the song; it waits for the network")
                        return@withContext
                    }
                    fetched = when (route) {
                        is DownloadPlanner.Route.CacheCopy -> fromCache(id, cached!!.first, route.container, song)
                        DownloadPlanner.Route.OpusStream -> fromOpusStream(job, run)
                        DownloadPlanner.Route.AacStream -> fetchStream(job, run, resolver.resolve(id, DownloadPlanner.maxKbps(quality)), quality)
                    }
                    if (fetched != null) break
                }
                val result = fetched ?: throw IOException("no route gave the song")
                cached?.first?.takeIf { it != result.file }?.delete()

                val ogg = result.container == Downloader.Container.OGG
                val extension = if (ogg) OGG_EXTENSION else EXTENSION
                val mime = if (ogg) OGG_MIME else MIME
                albumLookup?.await()?.let { song = song.copy(albumName = it.albumName, albumId = song.albumId ?: it.albumId) }
                val tags = tagger()
                // Made from the song cache while the network holds everything else: no cover fetched either (no data at all).
                val artwork = tags.artworkFor(song, fetch = heldFor(job, ignoreCache = true) == null)
                tags.embed(result.file, song, extension, artwork, lyricsLookup.await())
                val art = tags.persistArtwork(song.thumbnailUrl, artwork)

                val committed = destination.commit(result.file, song, extension, mime, location)
                index.put(
                    DownloadedSong(
                        song = job.song.copy(albumName = song.albumName, albumId = song.albumId),
                        uri = committed.uri,
                        path = committed.path,
                        mime = mime,
                        sizeBytes = committed.sizeBytes,
                        kbps = result.kbps.takeIf { it > 0 }
                            ?: DownloadPlanner.estimatedKbps(committed.sizeBytes, song.durationMillis() / 1000)
                            ?: 0,
                        itag = result.itag,
                        addedAt = clock(),
                        art = art,
                        origin = job.origin,
                        single = job.collectionId == null && job.origin != DownloadOrigin.SMART,
                    ),
                    job.collectionId,
                )
                journal.remove(setOf(id))
                // Kept once: the song cache's copy goes now the download holds it (only now: a kill before the commit keeps both).
                runCatching { discardCached(id) }
                batch.done(id)
                TrackLog.d(TAG, "downloaded ${committed.sizeBytes}B (${result.container.name})")
            } catch (e: CancellationException) {
                lyricsLookup?.cancel()
                // Paused, held or stopped: the partial stays, and so does the job (unless the listener removed it).
                if (journal.value.value?.jobs?.any { it.videoId == id } == true) batch.queued(id, song.title, job.collectionId)
                throw e
            } catch (e: Throwable) {
                lyricsLookup?.cancel()
                // Stopped while a read was failing: still a stop, with the partial kept.
                coroutineContext.ensureActive()
                onFailure(job, e)
            } finally {
                // A song that ended early (already here, held, failed) does not wait for its lyrics or its album.
                lyricsLookup?.cancel()
                albumLookup?.cancel()
            }
        }
    }

    /** The row that names [id]'s album; null on any failure or after [ALBUM_WAIT_MS] (it costs the album, never the download). */
    private suspend fun albumOf(id: String): Song? = try {
        withTimeoutOrNull(ALBUM_WAIT_MS) { albums.find(id) }?.takeIf { !it.albumName.isNullOrBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        TrackLog.d(TAG, "no album found: ${e.javaClass.simpleName}")
        null
    }

    /** [song]'s lyrics for its file; null on any failure (it costs the lyrics, never the download). */
    private suspend fun lyricsFor(song: Song): LyricsTag.Embeddable? = try {
        lyrics.find(song)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        TrackLog.d(TAG, "no lyrics saved: ${e.javaClass.simpleName}")
        null
    }

    /**
     * The song cache's whole copy of [id] in the partial folder (`<id>.cache.part`), and what it is; null when it could not be read or
     * is no container a download can be made of.
     */
    private fun containerOfCopy(id: String, copy: CachedCopy): Pair<File, Downloader.Container>? {
        val file = File(partialDir(), "$id.$CACHE_PART")
        val written = runCatching {
            FileOutputStream(file).use { out -> copy.writeTo(out) }
            file.length() == copy.length && copy.length > 0
        }.getOrDefault(false)
        if (!written) {
            file.delete()
            return null
        }
        val head = file.inputStream().use { input -> ByteArray(PROBE_BYTES).let { buf -> buf.copyOf(input.read(buf).coerceAtLeast(0)) } }
        val container = (Downloader.sniff(head, "", null, copy.length) as? Downloader.Probe.File)?.container
        if (container != Downloader.Container.MP4 && container != Downloader.Container.WEBM) {
            file.delete()
            return null
        }
        TrackLog.d(TAG, "made from the song cache (${container.name}), no data")
        return file to container
    }

    /** The song cache's copy as a download: an MP4 as it is, Opus in WebM moved into Ogg. Null when the move failed (AAC is fetched). */
    private fun fromCache(id: String, file: File, container: Downloader.Container, song: Song): Fetched? {
        if (container == Downloader.Container.MP4) return Fetched(file, container, 0, 0)
        val ogg = File(partialDir(), "$id.$REMUX_PART")
        val moved = remuxer.remux(file, ogg)
        file.delete()
        if (!moved) {
            TrackLog.w(TAG, "the song cache's Opus could not be moved into Ogg; fetching AAC")
            return null
        }
        return Fetched(ogg, Downloader.Container.OGG, DownloadPlanner.estimatedKbps(ogg.length(), song.durationMillis() / 1000) ?: 0, 0)
    }

    /** High quality: Opus in WebM, moved into Ogg. Null (AAC follows) when there is no Opus stream or the move failed. */
    private suspend fun fromOpusStream(job: DownloadJob, run: Running): Fetched? {
        val id = job.videoId
        val resolved = try {
            resolver.resolveOpus(id, DownloadPlanner.maxKbps(DownloadQualities.HIGH))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TrackLog.d(TAG, "no Opus to download: ${e.message}")
            null
        } ?: return null
        val webm = fetchStream(job, run, resolved, DownloadQualities.HIGH, expected = Downloader.Container.WEBM, opus = true)
            ?: return null
        val ogg = File(partialDir(), "$id.$REMUX_PART")
        val moved = remuxer.remux(webm.file, ogg)
        webm.file.delete()
        journal.update(id) { it.copy(partial = null) }
        if (!moved) {
            TrackLog.w(TAG, "the Opus download could not be moved into Ogg; fetching AAC")
            return null
        }
        return Fetched(ogg, Downloader.Container.OGG, webm.kbps, webm.itag)
    }

    /**
     * Fetches [resolved] into its partial (`<id>.<itag>.part`), carrying on a partial of the same rung and length with a range from
     * its last byte, else from the first byte. Returns the finished file; it has to be what it claims ([expected]): a file that is not
     * would be refused by Music or play as noise. For [opus] a mismatch gives null (AAC follows) rather than a failure.
     */
    private suspend fun fetchStream(
        job: DownloadJob,
        run: Running,
        resolved: ResolvedDownload,
        quality: String,
        expected: Downloader.Container = Downloader.Container.MP4,
        opus: Boolean = false,
    ): Fetched? {
        val id = job.videoId
        val maxKbps = DownloadPlanner.maxKbps(quality)
        val itag = Downloader.itagOf(resolved.url)
        val length = downloader.contentLength(resolved.url) ?: throw IOException("the stream has no length")
        val folder = partialDir()
        val file = File(folder, DownloadPaths.partialName(id, itag))
        // A partial of another rung of this song can never be carried on.
        folder.listFiles()?.filter { it.name.startsWith("$id.") && it.name.endsWith(".part") && it.name != file.name && !it.name.endsWith(CACHE_PART) }
            ?.forEach { it.delete() }
        val onDisk = if (file.exists()) file.length() else 0L
        val current = journal.jobs().firstOrNull { it.videoId == id }?.partial ?: job.partial
        val plan = DownloadPlanner.resume(current, onDisk, itag, length)
        if (plan.discard) file.delete()
        if (plan.from > 0) TrackLog.d(TAG, "carrying on from ${plan.from} of $length")
        DownloadStore.requireTransferSpace(destination.partialFreeBytes(), length - plan.from)
        val partial = PartialInfo(file.name, plan.from, length, itag, resolved.mime)
        journal.update(id) { it.copy(partial = partial) }
        run.total.set(length)
        run.bytes.set(plan.from)

        var spaceCheckedAt = plan.from
        var checkpointBytes = plan.from
        var checkpointAt = clock()
        FileOutputStream(file, true).use { out ->
            downloader.fetch(
                url = resolved.url,
                total = length,
                from = plan.from,
                sink = out,
                reresolve = {
                    if (opus) (resolver.resolveOpus(id, maxKbps) ?: throw IOException("the Opus stream went")).url
                    else resolver.resolve(id, maxKbps).url
                },
                beforeChunk = { position ->
                    yieldToPlayback()
                    if (position - spaceCheckedAt >= SPACE_CHECK_BYTES) {
                        spaceCheckedAt = position
                        DownloadStore.requireTransferSpace(destination.partialFreeBytes(), length - position)
                    }
                    if (position - checkpointBytes >= CHECKPOINT_BYTES || clock() - checkpointAt >= CHECKPOINT_MS) {
                        out.flush()
                        checkpointBytes = position
                        checkpointAt = clock()
                        journal.update(id) { it.copy(partial = partial.copy(bytes = position)) }
                    }
                },
                onProgress = { bytes, total ->
                    run.bytes.set(bytes)
                    run.total.set(total)
                },
            )
        }
        journal.update(id) { it.copy(partial = partial.copy(bytes = length)) }

        val head = file.inputStream().use { input -> ByteArray(PROBE_BYTES).let { buf -> buf.copyOf(input.read(buf).coerceAtLeast(0)) } }
        val probe = Downloader.sniff(head, resolved.mime, null, length) as? Downloader.Probe.File
        if (probe?.container != expected) {
            file.delete()
            journal.update(id) { it.copy(partial = null) }
            if (opus) return null
            throw IOException("the download is not an MP4")
        }
        return Fetched(file, expected, resolved.kbps, itag)
    }

    private suspend fun onFailure(job: DownloadJob, error: Throwable) {
        val id = job.videoId
        val failure = failureOf(error)
        val current = journal.jobs().firstOrNull { it.videoId == id } ?: return
        TrackLog.w(TAG, "download failed (${failure.name}): ${error.message}")
        // A dropped connection that took the network with it is not the song's fault: it waits, and costs no attempt.
        if (failure == DownloadFailure.NETWORK && heldFor(current) != null) {
            batch.queued(id, job.song.title, job.collectionId)
            return
        }
        val attempts = current.attempts + 1
        if (failure == DownloadFailure.NETWORK && attempts < MAX_ATTEMPTS) {
            journal.update(id) { it.copy(attempts = attempts) }
            batch.queued(id, job.song.title, job.collectionId)
            delay(RETRY_DELAY_MS * attempts)
            return
        }
        if (failure == DownloadFailure.UNAVAILABLE) {
            current.partial?.let { File(partialDir(), it.file).delete() }
        }
        journal.update(id) {
            it.copy(
                state = DownloadJob.STATE_FAILED,
                failure = failure.name,
                attempts = attempts,
                partial = if (failure == DownloadFailure.UNAVAILABLE) null else it.partial,
            )
        }
        batch.failed(id, failure)
    }

    /** Whether [id] is downloaded already and its file still there: a second ask is not a second copy. */
    private suspend fun alreadyHere(id: String): Boolean {
        val song = index.load().songs[id] ?: return false
        return !song.missing && destination.exists(song.uri)
    }

    /** Stands aside while the song playing is loading, so the download never makes it stall (bounded: a stuck flag holds nothing). */
    private suspend fun yieldToPlayback() {
        val loading = runtime.flow(PlaybackRuntime.STREAM_LOADING)
        if (!loading.value) return
        withTimeoutOrNull(YIELD_MAX_MS) { loading.first { !it } }
    }

    /** A transfer stopped on purpose (held, paused, the host stopping): its partial is kept. */
    class HoldCancellation : CancellationException("download held")

    /** Whether this job is [other] or one of its descendants. */
    private fun Job.isOrHas(other: Job): Boolean = this === other || children.any { it.isOrHas(other) }

    companion object {
        private const val TAG = "OM/Download"

        const val EXTENSION = "m4a"
        const val MIME = "audio/mp4"

        /** Opus downloads (High quality, and Opus copies from the song cache) are Ogg files. */
        const val OGG_EXTENSION = "ogg"
        const val OGG_MIME = "audio/ogg"

        /** The song cache's copy, in the partial folder while it is made into a download. */
        const val CACHE_PART = "cache.part"

        private const val ALBUM_WAIT_MS = 10_000L

        /** Opus moved into Ogg, in the partial folder until it is tagged and put in its place. */
        const val REMUX_PART = "remux.ogg"

        /** The rest of the song is checked to fit this often. */
        const val SPACE_CHECK_BYTES = 8L * 1024 * 1024

        /** The journal records a partial's bytes at least this often (bytes, then time). */
        const val CHECKPOINT_BYTES = 4L * 1024 * 1024
        const val CHECKPOINT_MS = 5_000L

        /** Attempts at a song whose failures were the network's before it is marked failed. */
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 5_000L

        /** The longest a transfer stands aside for playback before it carries on regardless. */
        const val YIELD_MAX_MS = 30_000L

        private const val PROBE_BYTES = 512
    }
}
