package com.fahadali.onemusic.engine.playback.cache

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import com.fahadali.onemusic.engine.download.CachedCopy
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.settings.CacheLimits
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

/** The song cache's own state file: which layout the entries on disk were written in. */
@Serializable
data class AudioCacheState(val cacheFormat: Int = AudioCache.NO_FORMAT)

/**
 * The song cache: what has been streamed from YouTube Music stays on disk (in `noBackupFilesDir/audio_cache`, never offered to a
 * backup and never reclaimed by the system the way its cache folder is), so a replay costs no data and plays without a connection.
 *
 * Sits above the stream resolver in the data source chain ([playbackFactory]): a read the cache can answer never reaches the
 * resolver, so a track held in full plays in airplane mode. An entry is keyed by the track's video id alone (the `v` of its
 * `onemusic-src://` address), whatever stream URL filled it. Files on the phone go past it untouched.
 *
 * The size follows [Keys.AUDIO_CACHE_LIMIT] live ([DynamicLruCacheEvictor]). Each entry carries what the cache knows of its song in
 * its own metadata (`om_*`), which goes with the bytes when they are evicted, discarded or cleared.
 *
 * Read-ahead ([prefetchNext]) puts the next YouTube track of the queue on disk while the current one plays.
 *
 * The cache itself is opened on first use, which is always off the main thread (a loader thread, or [io]); every call that touches
 * the disk says so. Its folders ([dir], [stateFile]) are only asked for then too: making this object touches no disk.
 */
@OptIn(UnstableApi::class)
class AudioCache(
    private val dir: () -> File,
    private val stateFile: () -> File,
    private val databaseProvider: () -> DatabaseProvider,
    limitBytes: Flow<Long>,
    initialLimitBytes: Long,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The full size of a track's stream, for read-ahead to know where the last range ends. */
    private val contentLength: suspend (String) -> Long? = StreamResolver::contentLength,
    private val cacheFormat: Int = CACHE_FORMAT,
    private val prefetchDelayMs: Long = PREFETCH_DELAY_MS,
) {

    private val evictor = DynamicLruCacheEvictor(initialLimitBytes)
    private val state by lazy { JsonFileStore(stateFile(), AudioCacheState.serializer(), STATE_SCHEMA, ::AudioCacheState, scope, io) }

    @Volatile
    private var opened = false

    /** Opened on first use (off the main thread), once per process. */
    private val cache: SimpleCache by lazy {
        val made = SimpleCache(dir(), evictor, databaseProvider())
        checkFormat(made)
        opened = true
        changedSignal.trySend(Unit)
        made
    }

    /** What playback reads YouTube tracks through below the cache; set by [playbackFactory], used by read-ahead too. */
    @Volatile
    private var upstream: DataSource.Factory? = null

    /** The cache key of a spec: the video id of a YouTube address, else what Media3 would use. */
    val keyFactory = CacheKeyFactory { spec -> keyOf(spec) }

    private val noted = object : LinkedHashMap<String, Song>(NOTED_SONGS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Song>?) = size > NOTED_SONGS
    }
    private val played = HashSet<String>()

    private val fully = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The YouTube Music songs held whole on disk (they play with no connection), by video id. Empty until the cache is open
     * ([warmUp]); kept current as entries are written and evicted. Reading it is free.
     */
    val fullyCached: StateFlow<Set<String>> = fully.asStateFlow()

    /** Entries whose spans changed since [fullyCached] was last brought up to date. */
    private val changed = LinkedHashSet<String>()
    private val changedSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        evictor.onSpansChanged = { key ->
            synchronized(changed) { changed.add(key) }
            changedSignal.trySend(Unit)
        }
        scope.launch(io) {
            for (signal in changedSignal) refreshFullyCached()
        }
        scope.launch {
            limitBytes.distinctUntilChanged().collect { bytes ->
                evictor.maxBytes = bytes
                if (opened) withContext(io) { synchronized(cache) { evictor.applyNow(cache) } }
            }
        }
    }

    /** Opens the cache in the background, so the first play does not wait for its index to be read. */
    fun warmUp() {
        scope.launch(io) { cache }
    }

    /**
     * The data sources playback reads through: a YouTube track's address goes through the cache to [upstream] (which resolves it),
     * anything else (a file on the phone) straight to [upstream]. A failed write to the cache (a full disk, an entry evicted
     * mid-write) only stops caching: the bytes still reach the player.
     */
    fun playbackFactory(upstream: DataSource.Factory): DataSource.Factory {
        this.upstream = upstream
        // Made on a loader thread, at the first YouTube open: making it opens the cache.
        val cached by lazy { cacheFactory(upstream, CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR) }
        return DataSource.Factory {
            val upstreamSource = upstream.createDataSource()
            // The cache's source is made on the first YouTube open only: making it opens the cache, which a file never needs.
            var cachedSource: DataSource? = null
            val listeners = ArrayList<TransferListener>(2)
            object : DataSource {
                private var active: DataSource = upstreamSource

                override fun addTransferListener(transferListener: TransferListener) {
                    listeners += transferListener
                    upstreamSource.addTransferListener(transferListener)
                    cachedSource?.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    active = if (YouTubeUris.videoIdOf(dataSpec.uri) == null) {
                        upstreamSource
                    } else {
                        cachedSource ?: cached.createDataSource().also { made ->
                            listeners.forEach(made::addTransferListener)
                            cachedSource = made
                        }
                    }
                    return active.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)

                override fun getUri(): Uri? = active.uri

                override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders

                override fun close() = active.close()
            }
        }
    }

    private fun cacheFactory(upstream: DataSource.Factory, flags: Int): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(upstream)
        .setCacheKeyFactory(keyFactory)
        .setFlags(flags)

    /** Remembers what [song] is, so its entry can say so (title, artist, length, art). */
    fun note(song: Song) {
        if (!song.isOnline()) return
        synchronized(noted) { noted[song.videoId] = song }
    }

    /** [videoId] started playing (not only read ahead): its entry says it was played. Off the main thread. */
    fun markPlayed(videoId: String) {
        synchronized(noted) { played += videoId }
        if (!opened) return
        runCatching {
            if (cache.getContentMetadata(videoId).get(META_PLAYED, null as String?) == null && cache.keys.contains(videoId)) {
                cache.applyContentMetadataMutations(videoId, ContentMetadataMutations().set(META_PLAYED, "1"))
            }
        }
    }

    /**
     * The resolver answered [spec] with [servedUrl]: the entry is tagged with whose track it is (only when something would change,
     * since every re-open of a track passes here). Called on the loader thread.
     */
    fun recordServed(spec: DataSpec, servedUrl: String) {
        val videoId = YouTubeUris.videoIdOf(spec.uri) ?: return
        val (song, wasPlayed) = synchronized(noted) { noted[videoId] to (videoId in played) }
        runCatching {
            val meta = cache.getContentMetadata(videoId)
            fun has(name: String) = meta.get(name, null as String?) != null
            val origin = if (Uri.parse(servedUrl).host?.endsWith(GOOGLE_VIDEO_HOST) == true) ORIGIN_YOUTUBE else ORIGIN_OTHER
            val tagged = meta.get(META_ORIGIN, null as String?) == origin && has(META_MEDIA_ID) &&
                has(META_PLAYED) == wasPlayed && (song == null || has(META_TITLE))
            if (tagged) return
            cache.applyContentMetadataMutations(
                videoId,
                ContentMetadataMutations().apply {
                    set(META_ORIGIN, origin)
                    set(META_MEDIA_ID, videoId)
                    if (wasPlayed) set(META_PLAYED, "1")
                    song?.title?.takeIf { it.isNotBlank() }?.let { set(META_TITLE, it) }
                    song?.artist?.takeIf { it.isNotBlank() }?.let { set(META_ARTIST, it) }
                    song?.durationText?.takeIf { it.isNotBlank() }?.let { set(META_DURATION, it) }
                    song?.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { set(META_ART, it) }
                },
            )
        }.onFailure { TrackLog.d(TAG, "could not tag the cache entry: ${it.message}", about = videoId) }
    }

    /**
     * Whether any of [videoId]'s stream is on disk. False while the cache is not open (nothing was streamed or read ahead this run).
     * Reads the cache's index in memory only.
     */
    fun holdsBytes(videoId: String): Boolean =
        opened && runCatching { cache.getCachedSpans(videoId).isNotEmpty() }.getOrDefault(false)

    /** Brings [fullyCached] up to date for the entries that changed. On [io]. */
    private fun refreshFullyCached() {
        // Spans are reported while the cache opens, before it is usable: they wait for [opened].
        if (!opened) return
        val keys = synchronized(changed) { changed.toList().also { changed.clear() } }
        if (keys.isEmpty()) return
        val whole = keys.filter { YouTubeUris.isVideoId(it) }.associateWith { key -> runCatching { isFullyCached(key) }.getOrDefault(false) }
        fully.update { set ->
            val next = set.toMutableSet()
            whole.forEach { (key, held) -> if (held) next.add(key) else next.remove(key) }
            if (next == set) set else next
        }
    }

    /**
     * The songs of [ids] as their entries describe them (title, artist, length, art), in [ids]' order; an entry that never learnt
     * its song's title is left out (it would have no name to show). Reads the cache's index in memory. Off the main thread.
     */
    fun songsOf(ids: Collection<String>): List<Song> {
        if (!opened || ids.isEmpty()) return emptyList()
        return ids.mapNotNull { id ->
            runCatching {
                val meta = cache.getContentMetadata(id)
                val title = meta.get(META_TITLE, null as String?)?.takeIf { it.isNotBlank() } ?: return@runCatching null
                Song(
                    videoId = id,
                    title = title,
                    artist = meta.get(META_ARTIST, null as String?).orEmpty(),
                    thumbnailUrl = meta.get(META_ART, null as String?),
                    durationText = meta.get(META_DURATION, null as String?),
                )
            }.getOrNull()
        }
    }

    /**
     * Whether all of [videoId]'s stream is on disk, from its first byte to its last. Opens the cache; off the main thread. Where a
     * free answer will do, read [fullyCached].
     */
    fun isFullyCached(videoId: String): Boolean {
        val length = contentLengthOf(videoId)
        return length > 0 && cache.getCachedLength(videoId, 0, length) >= length
    }

    /**
     * [videoId]'s copy when every byte of it is on disk (a download can then be made of it without spending data), else null. Reads
     * only the cache, never the network. Opens the cache; off the main thread.
     */
    fun completeCopyOf(videoId: String): CachedCopy? {
        if (!YouTubeUris.isVideoId(videoId)) return null
        if (!runCatching { isFullyCached(videoId) }.getOrDefault(false)) return null
        val length = contentLengthOf(videoId)
        return object : CachedCopy {
            override val length: Long = length

            override fun writeTo(out: OutputStream) {
                // No upstream: a byte the cache does not hold is an error, never a request.
                val source = CacheDataSource(cache, null)
                val spec = DataSpec.Builder().setUri(YouTubeUris.watch(videoId)).setKey(videoId).setPosition(0).setLength(length).build()
                try {
                    source.open(spec)
                    val buffer = ByteArray(COPY_BUFFER)
                    var copied = 0L
                    while (true) {
                        val read = source.read(buffer, 0, buffer.size)
                        if (read == C.RESULT_END_OF_INPUT) break
                        out.write(buffer, 0, read)
                        copied += read
                    }
                    if (copied != length) throw java.io.IOException("the song cache gave $copied of $length bytes")
                } finally {
                    source.close()
                }
            }
        }
    }

    /**
     * How many of [videoId]'s bytes are on disk (all its pieces, wherever they are in the stream); 0 while the cache is not open.
     * Reads the cache's index in memory. Off the main thread.
     */
    fun cachedBytesOf(videoId: String): Long {
        if (!opened) return 0L
        val length = contentLengthOf(videoId).takeIf { it > 0 } ?: Long.MAX_VALUE
        return runCatching { cache.getCachedBytes(videoId, 0, length) }.getOrDefault(0L).coerceAtLeast(0L)
    }

    /** The full size of [videoId]'s stream as the first response gave it; 0 while no read has said. Off the main thread. */
    fun contentLengthOf(videoId: String): Long = ContentMetadata.getContentLength(cache.getContentMetadata(videoId)).coerceAtLeast(0L)

    /**
     * Throws away what is held for [videoId], so the next open fetches it from the top: a half-written entry, or one filled from two
     * different streams, reads fine until playback reaches the seam and then fails for ever. With [keepComplete] (a failure that was
     * the network's, not the bytes') an entry on disk in full stays: it is never written again, so it cannot be that seam, and
     * throwing it away is how playing offline would delete the very songs it was playing. An entry a reader still holds cannot be
     * removed; that is let go. Off the main thread.
     */
    fun discard(videoId: String, keepComplete: Boolean) {
        if (!YouTubeUris.isVideoId(videoId)) return
        if (keepComplete && isFullyCached(videoId)) return
        runCatching { cache.removeResource(videoId) }
            .onFailure { TrackLog.d(TAG, "cache entry still in use: ${it.message}", about = videoId) }
    }

    /** What the cache holds on disk, in bytes. */
    suspend fun sizeBytes(): Long = withContext(io) { cache.cacheSpace }

    /** Everything on disk goes (read-ahead stops first, so it holds no entry). */
    suspend fun clear() {
        cancelPrefetch()
        withContext(io) { cache.keys.toList().forEach { key -> runCatching { cache.removeResource(key) } } }
    }

    /** Closes the cache (tests; the app keeps its one cache for the life of the process). */
    fun release() {
        cancelPrefetch()
        if (opened) {
            cache.release()
            opened = false
        }
        fully.value = emptySet()
    }

    // Read-ahead.

    private var prefetchJob: Job? = null

    @Volatile
    private var prefetchTarget: String? = null

    /** The track read-ahead is filling now, if any. */
    val prefetching: String? get() = prefetchTarget

    /**
     * Puts [item] on disk ahead of time, when it is a YouTube track: its first seconds almost at once, the rest after
     * [prefetchDelayMs] (the seconds after a track starts are the player's, filling its own buffer), in ranges, stopping as soon as a range does not land (the player has reached the track
     * and holds its entry). Asking again for the same track goes on with the read already under way; another track (or null) stops it.
     * Main thread.
     */
    fun prefetchNext(item: MediaItem?) {
        val videoId = item?.toSong()?.takeIf { it.isOnline() }?.also(::note)?.videoId
        if (videoId != null && videoId == prefetchTarget && prefetchJob?.isActive == true) return
        cancelPrefetch()
        if (videoId == null || upstream == null) return
        prefetchTarget = videoId
        prefetchJob = scope.launch(io + TrackLog.about(videoId)) {
            // Its address and its first seconds soon, so that a quick skip doesn't wait for them; the rest when the player has its own.
            val soon = minOf(prefetchDelayMs, START_DELAY_MS)
            delay(soon)
            fetchStart(videoId)
            delay(prefetchDelayMs - soon)
            repeat(MAX_ATTEMPTS) { attempt ->
                if (prefetchTarget != videoId) return@launch
                if (fetchWhole(videoId)) return@launch
                if (attempt < MAX_ATTEMPTS - 1) delay(RETRY_DELAY_MS)
            }
            TrackLog.d(TAG, "read-ahead stopped short")
        }
    }

    /** Stops read-ahead (another queue, a metered connection, offline, a clear). */
    fun cancelPrefetch() {
        prefetchTarget = null
        prefetchJob?.cancel()
        prefetchJob = null
    }

    /** The beginning of [videoId], enough to start playing it at once. Finding its address, which [contentLength] does, is most of a wait. */
    private suspend fun fetchStart(videoId: String) {
        val upstream = upstream ?: return
        if (cache.getCachedBytes(videoId, 0, START_BYTES) > 0) return
        val total = runCatching { contentLength(videoId) }.getOrNull()?.takeIf { it > 0 } ?: return
        if (prefetchTarget == videoId) write(upstream, videoId, 0, minOf(START_BYTES, total))
    }

    /** True once every byte of [videoId] is on disk. */
    private suspend fun fetchWhole(videoId: String): Boolean {
        val upstream = upstream ?: return false
        if (isFullyCached(videoId)) return true
        val total = runCatching { contentLength(videoId) }.getOrNull()?.takeIf { it > 0 } ?: return false
        var position = 0L
        while (position < total) {
            if (prefetchTarget != videoId) return false
            val length = minOf(CHUNK_BYTES, total - position)
            if (cache.getCachedBytes(videoId, position, length) < length) {
                // A small first knock: losing the entry to the player is not reported as a failure (the read passes the cache by),
                // so only a probe that lands is followed with the rest of the range.
                val probe = minOf(LOCK_PROBE_BYTES, length)
                write(upstream, videoId, position, probe)
                if (cache.getCachedBytes(videoId, position, probe) < probe) return false
                if (probe < length) write(upstream, videoId, position + probe, length - probe)
                if (cache.getCachedBytes(videoId, position, length) < length) return false
            }
            position += length
        }
        // Bounded ranges never tell the cache how long the stream is (only an open-ended read does), so the length is written here:
        // without it the entry is never "whole", and an offline replay would ask the resolver where the track ends.
        if (contentLengthOf(videoId) != total) {
            runCatching {
                cache.applyContentMetadataMutations(
                    videoId,
                    ContentMetadataMutations().also { ContentMetadataMutations.setContentLength(it, total) },
                )
            }.onFailure { TrackLog.d(TAG, "could not record the length: ${it.message}") }
        }
        return true
    }

    private suspend fun write(upstream: DataSource.Factory, videoId: String, position: Long, length: Long) {
        // Without FLAG_IGNORE_CACHE_ON_ERROR: read-ahead has no listener to serve, so a failed write is a reason to stop.
        val source = cacheFactory(upstream, 0).createDataSource()
        val spec = DataSpec.Builder().setUri(YouTubeUris.watch(videoId)).setPosition(position).setLength(length).build()
        val writer = CacheWriter(source, spec, null, null)
        runCatching {
            // CacheWriter blocks in a read loop and checks its own flag between reads; cancelling the coroutine sets it.
            val handle = coroutineContext.job.invokeOnCompletion { writer.cancel() }
            try {
                writer.cache()
            } finally {
                handle.dispose()
            }
        }.onFailure { TrackLog.d(TAG, "read-ahead range stopped: ${it.message}") }
    }

    private fun keyOf(spec: DataSpec): String = YouTubeUris.videoIdOf(spec.uri) ?: spec.key ?: spec.uri.toString()

    /** Drops every entry once when the entries on disk were written in an older layout than [cacheFormat]. */
    private fun checkFormat(made: SimpleCache) {
        val stored = runBlocking { state.load() }.cacheFormat
        if (stored in 0 until cacheFormat) {
            made.keys.toList().forEach { runCatching { made.removeResource(it) } }
            TrackLog.d(TAG, "cleared the song cache for format $cacheFormat")
        }
        if (stored != cacheFormat) {
            runBlocking {
                state.replace(AudioCacheState(cacheFormat))
                state.flush()
            }
        }
    }

    companion object {
        private const val TAG = "OM/Cache"

        /** The layout of the entries on disk; bump it when what a key means, or how its bytes lie, changes. */
        const val CACHE_FORMAT = 1

        /** No format recorded yet: what is there is taken to be current. */
        const val NO_FORMAT = -1

        private const val STATE_SCHEMA = 1

        const val DIRECTORY = "audio_cache"
        const val STATE_FILE = "audio_cache_state.json"

        /** The seconds after a track starts belong to the player's own buffer. */
        const val PREFETCH_DELAY_MS = 8_000L

        /** When the next track's first seconds are fetched, and how much: about 15 s of sound. */
        private const val START_DELAY_MS = 1_200L
        private const val START_BYTES = 256L * 1024
        private const val RETRY_DELAY_MS = 5_000L
        private const val MAX_ATTEMPTS = 4
        private const val CHUNK_BYTES = 2L * 1024 * 1024
        private const val LOCK_PROBE_BYTES = 64L * 1024
        private const val NOTED_SONGS = 64
        private const val COPY_BUFFER = 64 * 1024
        private const val GOOGLE_VIDEO_HOST = "googlevideo.com"

        const val META_ORIGIN = "om_origin"
        const val META_MEDIA_ID = "om_media_id"
        const val META_TITLE = "om_title"
        const val META_ARTIST = "om_artist"
        const val META_DURATION = "om_duration"
        const val META_ART = "om_art"
        const val META_PLAYED = "om_played"

        const val ORIGIN_YOUTUBE = "youtube"
        const val ORIGIN_OTHER = "other"

        /** The app's song cache, sized by [Keys.AUDIO_CACHE_LIMIT]. Make one per process. */
        fun open(context: Context, settings: SettingsStore, scope: CoroutineScope): AudioCache {
            val app = context.applicationContext
            val limit = settings.flow(Keys.AUDIO_CACHE_LIMIT).map(CacheLimits::bytes)
            // noBackupFilesDir creates its folder: asked for only when the cache opens, off the main thread.
            return AudioCache(
                dir = { File(app.noBackupFilesDir, DIRECTORY) },
                stateFile = { File(app.noBackupFilesDir, STATE_FILE) },
                databaseProvider = { StandaloneDatabaseProvider(app) },
                limitBytes = limit,
                initialLimitBytes = CacheLimits.bytes(settings[Keys.AUDIO_CACHE_LIMIT]),
                scope = scope,
            )
        }
    }
}
