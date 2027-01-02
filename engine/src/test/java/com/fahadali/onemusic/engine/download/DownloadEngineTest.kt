package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.fahadali.onemusic.engine.download.tag.DownloadLyrics
import com.fahadali.onemusic.engine.download.tag.LyricsTag
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections

/**
 * The drain end to end, against a local server: a song asked for becomes a tagged file in its place and a record in the index; a
 * partial is carried on only with the same stream; the network, the setting and the phone's space hold or fail a download for the
 * reason they should. No request leaves the machine.
 */
class DownloadEngineTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var root: File
    private lateinit var out: File
    private val settings = SettingsStore(MemoryPrefs())
    private val runtime = RuntimeState()
    private val ranges = Collections.synchronizedList(mutableListOf<String>())
    private val discarded = Collections.synchronizedList(mutableListOf<String>())
    private val unavailable = Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile private var itag = 140

    /** The server sends slowly (a transfer stays under way until the test is done with it). */
    @Volatile private var slow = false
    @Volatile private var freeBytes = 10L * 1024 * 1024 * 1024

    private val audio: ByteArray = fakeMp4(600_000)

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        root = folder.newFolder("downloads")
        out = folder.newFolder("music")
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range") ?: return MockResponse().setResponseCode(416)
                ranges += range
                val (start, end) = range.removePrefix("bytes=").split('-').map(String::toLong)
                val last = minOf(end, audio.size - 1L)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$last/${audio.size}")
                    .setBody(Buffer().write(audio, start.toInt(), (last - start + 1).toInt()))
                    .apply { if (slow) throttleBody(1024, 1, java.util.concurrent.TimeUnit.SECONDS) }
            }
        }
        server.start()
        // Unmetered and online unless a test says otherwise.
        runtime[NETWORK_STATE] = NetworkState.UNMETERED
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private val destination = object : DownloadDestination {
        override fun freeBytes(location: DownloadStore.Location): Long = freeBytes
        override fun space(location: DownloadStore.Location): Pair<Long, Long> = freeBytes to freeBytes * 2
        override fun partialFreeBytes(): Long = freeBytes
        override fun commit(partial: File, song: Song, extension: String, mime: String, location: DownloadStore.Location): Committed {
            val target = File(out, "${song.videoId}.$extension")
            partial.copyTo(target, overwrite = true)
            partial.delete()
            return Committed("file://" + target.absolutePath, target.absolutePath, target.length())
        }
        override fun exists(uri: String): Boolean = File(uri.removePrefix("file://")).exists()
        override fun delete(uri: String): Boolean = File(uri.removePrefix("file://")).delete()
    }

    private val resolver = DownloadResolver { videoId, _ ->
        if (videoId in unavailable) throw DownloadUnavailableException("No downloadable audio")
        ResolvedDownload(server.url("/videoplayback?id=$videoId&itag=$itag&clen=${audio.size}").toString(), "audio/mp4", 128)
    }

    private val downloads by lazy {
        Downloads(
            dir = { root },
            settings = settings,
            runtime = runtime,
            scope = scope,
            destination = destination,
            tagger = { MediaTagger(File(root, DownloadPaths.ART), folder.root, mayFetch = { false }) },
            resolver = resolver,
            downloader = Downloader(client = { Http.client }, headersFor = { emptyMap() }, rangeBytesFor = { Long.MAX_VALUE }, onRefused = { _, _ -> }),
            discardCached = { discarded += it },
            io = Dispatchers.IO,
            clock = { NOW },
            lyrics = DownloadLyrics { song -> lyricsFor(song) },
            albums = SongAlbums { id -> albumOf(id) },
        )
    }

    /** What a download's lyrics lookup gives (none unless a test says). */
    @Volatile private var lyricsFor: suspend (Song) -> LyricsTag.Embeddable? = { null }

    /** What the album lookup of a song without one gives (none unless a test says). */
    @Volatile private var albumOf: suspend (String) -> Song? = { null }

    private fun song(id: String) = Song(videoId = id, title = "Title $id", artist = "Artist", thumbnailUrl = null)

    /** Asks for [ids] and waits until the journal holds them (the ask returns before it is written). */
    private suspend fun ask(vararg ids: String, collection: DownloadCollection? = null): EnqueueResult {
        val result = downloads.download(ids.map(::song), collection)
        withTimeout(WAIT_MS) { downloads.snapshot.first { s -> ids.all { it in s.jobs || s.isDownloaded(it) } } }
        return result
    }

    private suspend fun awaitDownloaded(id: String) = withTimeout(WAIT_MS) { downloads.snapshot.first { it.isDownloaded(id) } }

    private suspend fun awaitJob(id: String, predicate: (DownloadJob?) -> Boolean) =
        withTimeout(WAIT_MS) { downloads.snapshot.first { predicate(it.jobs[id]) } }

    @Test
    fun `a download carries the lyrics looked up while it arrived`() = runBlocking<Unit> {
        lyricsFor = { LyricsTag.embeddable(listOf(LyricLine(1_000L, "Paper boats along the kerb"))) }
        ask("aaaaaaaaaaa")
        downloads.drain()
        val file = File(awaitDownloaded("aaaaaaaaaaa").songs.getValue("aaaaaaaaaaa").path!!)
        assertEquals("[00:01.00]Paper boats along the kerb", EmbeddedLyrics.fromBytes(file.readBytes()))
    }

    @Test
    fun `a song that came without an album is saved with the one its page names`() = runBlocking<Unit> {
        albumOf = { id -> song(id).copy(title = "Another title", albumName = "Paper Boats", albumId = "MPREb9") }
        ask("aaaaaaaaaaa")
        downloads.drain()
        val record = awaitDownloaded("aaaaaaaaaaa").songs.getValue("aaaaaaaaaaa")
        assertEquals("Paper Boats", record.song.albumName)
        assertEquals("MPREb9", record.song.albumId)
        assertEquals("the rest stays as it was asked for", "Title aaaaaaaaaaa", record.song.title)
        assertTrue(String(File(record.path!!).readBytes(), Charsets.ISO_8859_1).contains("Paper Boats"))
    }

    @Test
    fun `no album is looked up for a song that has one, and a lookup that fails costs nothing else`() = runBlocking<Unit> {
        val asked = Collections.synchronizedList(mutableListOf<String>())
        albumOf = { id -> asked += id; throw java.io.IOException("down") }
        downloads.download(listOf(song("aaaaaaaaaaa").copy(albumName = "Its own"), song("bbbbbbbbbbb")))
        withTimeout(WAIT_MS) { downloads.snapshot.first { it.jobs.size == 2 } }
        downloads.drain()
        assertEquals("Its own", awaitDownloaded("aaaaaaaaaaa").songs.getValue("aaaaaaaaaaa").song.albumName)
        assertNull(awaitDownloaded("bbbbbbbbbbb").songs.getValue("bbbbbbbbbbb").song.albumName)
        assertEquals(listOf("bbbbbbbbbbb"), asked.toList())
    }

    @Test
    fun `a lyrics lookup that fails costs the lyrics, never the download`() = runBlocking<Unit> {
        lyricsFor = { throw java.io.IOException("lyrics server down") }
        ask("aaaaaaaaaaa")
        downloads.drain()
        val file = File(awaitDownloaded("aaaaaaaaaaa").songs.getValue("aaaaaaaaaaa").path!!)
        assertTrue(file.exists())
        assertEquals(null, EmbeddedLyrics.fromBytes(file.readBytes()))
    }

    @Test
    fun `a song asked for becomes a tagged file, a record, and no song-cache copy`() = runBlocking<Unit> {
        assertEquals(EnqueueResult.Queued(added = 1, already = 0), ask("aaaaaaaaaaa"))
        downloads.drain()
        val snapshot = awaitDownloaded("aaaaaaaaaaa")
        val record = snapshot.songs.getValue("aaaaaaaaaaa")
        val file = File(record.path!!)
        assertTrue(file.exists())
        // Tagged: the video id rides in the file.
        assertTrue(String(file.readBytes(), Charsets.ISO_8859_1).contains("com.fahadali.onemusic"))
        assertEquals(140, record.itag)
        assertTrue(record.single)
        assertEquals(listOf("aaaaaaaaaaa"), discarded.toList())
        awaitJob("aaaaaaaaaaa") { it == null }
        assertTrue(File(root, DownloadPaths.PARTIAL).listFiles().orEmpty().isEmpty())
        assertEquals(DownloadBatch.Step.Done, downloads.batch.value.items.single().step)
        assertEquals(DownloadedFile(record.uri, record.path, "audio/mp4", record.sizeBytes), downloads.fileFor("aaaaaaaaaaa"))
    }

    @Test
    fun `several songs drain through the workers, and an album keeps its order`() = runBlocking<Unit> {
        val ids = arrayOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd", "eeeeeeeeeee")
        ask(*ids, collection = DownloadCollection("MPREb1", "Album", kind = DownloadCollection.KIND_ALBUM))
        downloads.drain()
        ids.forEach { awaitDownloaded(it) }
        val album = downloads.snapshot.value.collections.getValue("MPREb1")
        assertEquals(ids.toList(), album.songIds)
        assertFalse(downloads.snapshot.value.songs.getValue("aaaaaaaaaaa").single)
    }

    @Test
    fun `asking again for a downloaded song is not a second copy`() = runBlocking<Unit> {
        ask("aaaaaaaaaaa")
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
        assertEquals(EnqueueResult.Queued(added = 0, already = 1), downloads.download(listOf(song("aaaaaaaaaaa"))))
    }

    @Test
    fun `songs on the phone are left out`() {
        val local = song("local:1").copy(localUri = "content://media/external/audio/media/1")
        assertEquals(EnqueueResult.Nothing, downloads.download(listOf(local)))
    }

    @Test
    fun `a partial of the same stream is carried on from its last byte`() = runBlocking<Unit> {
        val kept = 250_000
        seedPartial("aaaaaaaaaaa", itag = 140, bytes = kept)
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
        assertTrue(ranges.first(), ranges.first().startsWith("bytes=$kept-"))
    }

    @Test
    fun `a partial of another rung is deleted and the song starts again`() = runBlocking<Unit> {
        seedPartial("aaaaaaaaaaa", itag = 251, bytes = 250_000)
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
        assertTrue(ranges.first(), ranges.first().startsWith("bytes=0-"))
        assertFalse(File(File(root, DownloadPaths.PARTIAL), DownloadPaths.partialName("aaaaaaaaaaa", 251)).exists())
    }

    @Test
    fun `mobile data with wifi only holds the download, and fetches nothing`() = runBlocking<Unit> {
        runtime[NETWORK_STATE] = NetworkState.METERED
        settings[Keys.DOWNLOAD_WIFI_ONLY] = true
        ask("aaaaaaaaaaa")
        assertFalse(downloads.hasRunnableWork())
        downloads.drain()
        assertEquals(DownloadStatus.Waiting(WaitReason.WIFI), downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(0, server.requestCount)
        assertTrue(downloads.hasQueuedWork())

        settings[Keys.DOWNLOAD_WIFI_ONLY] = false
        assertTrue(downloads.hasRunnableWork())
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
    }

    @Test
    fun `offline mode holds every download`() = runBlocking<Unit> {
        runtime[OFFLINE_REASON] = OfflineReason.OFFLINE_MODE
        runtime[NETWORK_STATE] = NetworkState.OFFLINE
        ask("aaaaaaaaaaa")
        downloads.drain()
        assertEquals(DownloadStatus.Waiting(WaitReason.OFFLINE_MODE), downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a song with nothing to download fails as unavailable, at once`() = runBlocking<Unit> {
        unavailable += "aaaaaaaaaaa"
        ask("aaaaaaaaaaa")
        downloads.drain()
        awaitJob("aaaaaaaaaaa") { it?.state == DownloadJob.STATE_FAILED }
        assertEquals(DownloadStatus.Failed(DownloadFailure.UNAVAILABLE), downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(DownloadBatch.Step.Failed(DownloadFailure.UNAVAILABLE), downloads.batch.value.items.single().step)
    }

    @Test
    fun `a full phone fails the download as a space problem, before a byte is fetched`() = runBlocking<Unit> {
        freeBytes = 10L * 1024 * 1024
        ask("aaaaaaaaaaa")
        downloads.drain()
        awaitJob("aaaaaaaaaaa") { it?.state == DownloadJob.STATE_FAILED }
        assertEquals(DownloadStatus.Failed(DownloadFailure.NO_SPACE), downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(0, server.requestCount)

        freeBytes = 10L * 1024 * 1024 * 1024
        downloads.retry(setOf("aaaaaaaaaaa")).join()
        awaitJob("aaaaaaaaaaa") { it?.state == DownloadJob.STATE_QUEUED }
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
    }

    @Test
    fun `a paused download waits until resumed`() = runBlocking<Unit> {
        ask("aaaaaaaaaaa")
        downloads.pause(setOf("aaaaaaaaaaa")).join()
        awaitJob("aaaaaaaaaaa") { it?.state == DownloadJob.STATE_PAUSED }
        downloads.drain()
        assertEquals(DownloadStatus.Paused, downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(0, server.requestCount)

        downloads.resumeAll().join()
        awaitJob("aaaaaaaaaaa") { it?.state == DownloadJob.STATE_QUEUED }
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
    }

    @Test
    fun `pause all pauses everything queued`() = runBlocking<Unit> {
        ask("aaaaaaaaaaa", "bbbbbbbbbbb")
        downloads.pauseAll()
        awaitJob("bbbbbbbbbbb") { it?.state == DownloadJob.STATE_PAUSED }
        assertEquals(DownloadJob.STATE_PAUSED, downloads.snapshot.value.jobs.getValue("aaaaaaaaaaa").state)
        assertFalse(downloads.hasRunnableWork())
    }

    /** Starts a host draining (its own coroutine, as a job's run or the service's pass is) and waits until [id] is under way. */
    private suspend fun drainingHost(id: String): kotlinx.coroutines.Job {
        val host = scope.launch { downloads.drain() }
        withTimeout(WAIT_MS) { while (downloads.statusOf(id) !is DownloadStatus.Running) kotlinx.coroutines.delay(10) }
        return host
    }

    @Test
    fun `a system stop of the host draining keeps the jobs queued and says why`() = runBlocking<Unit> {
        slow = true
        ask("aaaaaaaaaaa")
        val host = drainingHost("aaaaaaaaaaa")
        assertTrue(downloads.stop(WaitReason.TIME_LIMIT, host))
        withTimeout(WAIT_MS) { host.join() }
        assertEquals(DownloadJob.STATE_QUEUED, downloads.snapshot.value.jobs.getValue("aaaaaaaaaaa").state)
        assertEquals(DownloadStatus.Waiting(WaitReason.TIME_LIMIT), downloads.statusOf("aaaaaaaaaaa"))
        assertTrue(downloads.hasQueuedWork())
    }

    @Test
    fun `a stop of a host only waiting its turn leaves the other host's drain running`() = runBlocking<Unit> {
        slow = true
        ask("aaaaaaaaaaa")
        val first = drainingHost("aaaaaaaaaaa")
        val second = scope.launch { downloads.drain() }
        // The second waits for the lease: stopping it stops nothing of the first's, and says nothing on the rows.
        assertFalse(downloads.stop(WaitReason.JOB_STOPPED, second))
        second.cancel()
        withTimeout(WAIT_MS) { second.join() }
        assertTrue(first.isActive)
        assertTrue(downloads.statusOf("aaaaaaaaaaa") is DownloadStatus.Running)
        assertNull(downloads.stoppedFor.value)
        first.cancel()
    }

    @Test
    fun `pause all with a transfer under way leaves it paused, not picked up again`() = runBlocking<Unit> {
        slow = true
        ask("aaaaaaaaaaa", "bbbbbbbbbbb")
        val host = drainingHost("aaaaaaaaaaa")
        downloads.pauseAll()
        // Nothing runnable is left: the drain ends by itself, with both paused and nothing running.
        withTimeout(WAIT_MS) { host.join() }
        assertEquals(DownloadStatus.Paused, downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(DownloadStatus.Paused, downloads.statusOf("bbbbbbbbbbb"))
    }

    @Test
    fun `cancelling a transfer under way drops it for good`() = runBlocking<Unit> {
        slow = true
        ask("aaaaaaaaaaa")
        val host = drainingHost("aaaaaaaaaaa")
        downloads.cancel(setOf("aaaaaaaaaaa")).join()
        withTimeout(WAIT_MS) { host.join() }
        // The snapshot follows the journal a moment later; and nothing the transfer still had to say brings the job back.
        awaitJob("aaaaaaaaaaa") { it == null }
        kotlinx.coroutines.delay(300)
        assertNull(downloads.snapshot.value.jobs["aaaaaaaaaaa"])
        assertFalse(downloads.isDownloaded("aaaaaaaaaaa"))
    }

    @Test
    fun `Smart downloads songs wait for a Smart downloads job, and never take mobile data`() = runBlocking<Unit> {
        downloads.download(listOf(song("aaaaaaaaaaa")), origin = DownloadOrigin.SMART, host = false)
        awaitJob("aaaaaaaaaaa") { it != null }
        assertFalse(downloads.hasRunnableWork())
        downloads.drain()
        assertEquals(DownloadStatus.Waiting(WaitReason.SMART), downloads.statusOf("aaaaaaaaaaa"))
        assertEquals(0, server.requestCount)

        // A Smart downloads job on mobile data (Wi-Fi only off): still not.
        runtime[NETWORK_STATE] = NetworkState.METERED
        settings[Keys.DOWNLOAD_WIFI_ONLY] = false
        downloads.drain(smartHost = true)
        assertEquals(0, server.requestCount)

        runtime[NETWORK_STATE] = NetworkState.UNMETERED
        downloads.drain(smartHost = true)
        awaitDownloaded("aaaaaaaaaaa")
    }

    @Test
    fun `cancelling drops the job and its partial`() = runBlocking<Unit> {
        seedPartial("aaaaaaaaaaa", itag = 140, bytes = 1000)
        downloads.start()
        awaitJob("aaaaaaaaaaa") { it != null }
        downloads.cancel(setOf("aaaaaaaaaaa")).join()
        awaitJob("aaaaaaaaaaa") { it == null }
        assertFalse(File(File(root, DownloadPaths.PARTIAL), DownloadPaths.partialName("aaaaaaaaaaa", 140)).exists())
    }

    @Test
    fun `removing a download deletes its file and its record`() = runBlocking<Unit> {
        ask("aaaaaaaaaaa")
        downloads.drain()
        val path = awaitDownloaded("aaaaaaaaaaa").songs.getValue("aaaaaaaaaaa").path!!
        assertEquals(RemoveResult.Removed(1, File(path).length()), downloads.remove(setOf("aaaaaaaaaaa")))
        assertFalse(File(path).exists())
        withTimeout(WAIT_MS) { downloads.snapshot.first { "aaaaaaaaaaa" !in it.songs } }
        assertNull(downloads.fileFor("aaaaaaaaaaa"))
    }

    @Test
    fun `removing an album keeps a song downloaded on its own`() = runBlocking<Unit> {
        ask("aaaaaaaaaaa")
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
        ask("aaaaaaaaaaa", "bbbbbbbbbbb", collection = DownloadCollection("MPREb1", "Album"))
        downloads.drain()
        awaitDownloaded("bbbbbbbbbbb")
        val size = downloads.snapshot.value.songs.getValue("bbbbbbbbbbb").sizeBytes
        assertEquals(RemoveResult.Removed(1, size), downloads.removeCollection("MPREb1"))
        val after = withTimeout(WAIT_MS) { downloads.snapshot.first { "bbbbbbbbbbb" !in it.songs } }
        assertTrue(after.isDownloaded("aaaaaaaaaaa"))
    }

    @Test
    fun `a missing file is marked and stops being served`() = runBlocking<Unit> {
        ask("aaaaaaaaaaa")
        downloads.drain()
        awaitDownloaded("aaaaaaaaaaa")
        downloads.markMissing("aaaaaaaaaaa")
        withTimeout(WAIT_MS) { downloads.snapshot.first { !it.isDownloaded("aaaaaaaaaaa") } }
        assertNull(downloads.fileFor("aaaaaaaaaaa"))
    }

    @Test
    fun `at start, partials untouched for a week go and their jobs start again`() = runBlocking<Unit> {
        val partial = seedPartial("aaaaaaaaaaa", itag = 140, bytes = 1000)
        assertTrue(partial.setLastModified(NOW - Downloads.PARTIAL_MAX_AGE_MS - 1))
        assertTrue(downloads.reclaim())
        assertFalse(partial.exists())
        awaitJob("aaaaaaaaaaa") { it != null && it.partial == null }
    }

    /** Writes a journal holding [id] with a partial of [bytes] bytes of [itag], as a killed process leaves it. */
    private fun seedPartial(id: String, itag: Int, bytes: Int): File {
        val dir = File(root, DownloadPaths.PARTIAL).apply { mkdirs() }
        val file = File(dir, DownloadPaths.partialName(id, itag))
        file.writeBytes(audio.copyOf(bytes))
        val journal = DownloadJournalFile(
            jobs = listOf(
                DownloadJob(
                    song = SongMeta(id, "Title $id", "Artist"),
                    sequence = 1,
                    partial = PartialInfo(file.name, bytes.toLong(), audio.size.toLong(), itag, "audio/mp4"),
                ),
            ),
            nextSequence = 2,
        )
        val body = Json.encodeToJsonElement(DownloadJournalFile.serializer(), journal).jsonObject
        File(root, DownloadPaths.JOURNAL).writeText(JsonObject(mapOf("schemaVersion" to JsonPrimitive(1)) + body).toString())
        return file
    }

    companion object {
        private const val NOW = 1_800_000_000_000L
        private const val WAIT_MS = 20_000L

        private fun u32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

        private fun box(type: String, vararg parts: ByteArray): ByteArray {
            val body = ByteArrayOutputStream().also { o -> parts.forEach(o::write) }.toByteArray()
            return u32(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body
        }

        /** A plain (unfragmented) MP4 of [payload] bytes of audio: what an AAC rung is to everything here. */
        fun fakeMp4(payload: Int): ByteArray {
            val ftyp = box("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1), u32(0))
            fun moov(offset: Int) = box("moov", box("trak", box("mdia", box("minf", box("stbl", box("stco", u32(0), u32(1), u32(offset)))))))
            val offset = ftyp.size + moov(0).size + 8
            return ftyp + moov(offset) + box("mdat", ByteArray(payload) { (it % 251).toByte() })
        }
    }
}
