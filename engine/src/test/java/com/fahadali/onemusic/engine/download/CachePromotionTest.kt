package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.download.tag.MediaTagger
import com.fahadali.onemusic.engine.download.tag.OggOpusTagger
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.DownloadQualities
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.OutputStream
import java.util.Collections

/**
 * Zero-data downloads: a song whole in the song cache becomes a download from that copy (an MP4 as it is, Opus in WebM moved into
 * Ogg through the remuxer, a fake here), with no request at all; the cache's copy goes only once the download is in place. When the
 * copy cannot be used (no Ogg on this phone, the move failed) the song is fetched as AAC. High quality fetches Opus and moves it the
 * same way. The server is local; nothing leaves the machine.
 */
class CachePromotionTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var root: File
    private lateinit var out: File
    private val settings = SettingsStore(MemoryPrefs())
    private val runtime = RuntimeState()
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    private val discarded = Collections.synchronizedList(mutableListOf<String>())
    private val events = Collections.synchronizedList(mutableListOf<String>())
    private val cached = HashMap<String, ByteArray>()

    @Volatile private var oggWritable = true
    @Volatile private var remuxWorks = true
    @Volatile private var commitFails = false

    private val mp4: ByteArray = DownloadEngineTest.fakeMp4(400_000)
    private val webm: ByteArray = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(300_000) { (it % 211).toByte() }

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        root = folder.newFolder("downloads")
        out = folder.newFolder("music")
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request.path.orEmpty()
                val body = if (request.path.orEmpty().contains("itag=251")) webm else mp4
                val range = request.getHeader("Range") ?: return MockResponse().setResponseCode(416)
                val (start, end) = range.removePrefix("bytes=").split('-').map(String::toLong)
                val last = minOf(end, body.size - 1L)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$last/${body.size}")
                    .setBody(Buffer().write(body, start.toInt(), (last - start + 1).toInt()))
            }
        }
        server.start()
        runtime[NETWORK_STATE] = NetworkState.UNMETERED
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private val destination = object : DownloadDestination {
        override fun freeBytes(location: DownloadStore.Location): Long = 10L shl 30
        override fun space(location: DownloadStore.Location): Pair<Long, Long> = (10L shl 30) to (20L shl 30)
        override fun partialFreeBytes(): Long = 10L shl 30
        override fun commit(partial: File, song: Song, extension: String, mime: String, location: DownloadStore.Location): Committed {
            if (commitFails) throw DownloadStorageException("could not create the file in Music")
            val target = File(out, "${song.videoId}.$extension")
            partial.copyTo(target, overwrite = true)
            partial.delete()
            events += "commit"
            return Committed("file://" + target.absolutePath, target.absolutePath, target.length())
        }
        override fun exists(uri: String): Boolean = File(uri.removePrefix("file://")).exists()
        override fun delete(uri: String): Boolean = File(uri.removePrefix("file://")).delete()
    }

    private val resolver = object : DownloadResolver {
        override suspend fun resolve(videoId: String, maxKbps: Int) =
            ResolvedDownload(server.url("/videoplayback?id=$videoId&itag=140&clen=${mp4.size}").toString(), "audio/mp4", 128)

        override suspend fun resolveOpus(videoId: String, maxKbps: Int) =
            ResolvedDownload(server.url("/videoplayback?id=$videoId&itag=251&clen=${webm.size}").toString(), "audio/webm", 160)
    }

    /** Writes an Ogg Opus file for whatever WebM it is given (what Android's muxer would). */
    private val remuxer = object : OggRemuxer {
        override val available: Boolean get() = oggWritable
        override fun remux(webm: File, ogg: File): Boolean {
            events += "remux"
            if (!remuxWorks) {
                ogg.delete()
                return false
            }
            ogg.writeBytes(OggFixtures.opusFile())
            return true
        }
    }

    /** Songs the song cache says it holds whole, beyond those in [cached] (one it then cannot give). */
    private val claimed = Collections.synchronizedSet(mutableSetOf<String>())

    private val copies = SongCacheCopies.of(whole = { id -> id in cached || id in claimed }) { id ->
        cached[id]?.let { bytes ->
            object : CachedCopy {
                override val length: Long = bytes.size.toLong()
                override fun writeTo(out: OutputStream) = out.write(bytes)
            }
        }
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
            discardCached = { discarded += it; events += "discard" },
            io = Dispatchers.IO,
            clock = { 1_800_000_000_000L },
            cacheCopies = copies,
            remuxer = remuxer,
        )
    }

    private fun song(id: String) = Song(videoId = id, title = "Title $id", artist = "Artist", thumbnailUrl = null, durationText = "3:20")

    private suspend fun download(id: String): DownloadedSong {
        downloads.download(listOf(song(id)))
        withTimeout(WAIT_MS) { downloads.snapshot.first { id in it.jobs || it.isDownloaded(id) } }
        downloads.drain()
        return withTimeout(WAIT_MS) { downloads.snapshot.first { it.isDownloaded(id) } }.songs.getValue(id)
    }

    @Test
    fun `an MP4 copy in the song cache becomes the download with no data, then leaves the cache`() = runBlocking<Unit> {
        cached["aaaaaaaaaaa"] = mp4
        val record = download("aaaaaaaaaaa")
        assertTrue("no request at all", requests.isEmpty())
        assertEquals("audio/mp4", record.mime)
        assertTrue(record.path!!.endsWith(".m4a"))
        assertTrue(String(File(record.path!!).readBytes(), Charsets.ISO_8859_1).contains("com.fahadali.onemusic"))
        assertEquals(listOf("commit", "discard"), events.toList())
        assertEquals(listOf("aaaaaaaaaaa"), discarded.toList())
        assertTrue(record.kbps > 0)
    }

    @Test
    fun `an Opus copy in WebM is moved into Ogg and tagged, with no data`() = runBlocking<Unit> {
        cached["bbbbbbbbbbb"] = webm
        val record = download("bbbbbbbbbbb")
        assertTrue("no request at all", requests.isEmpty())
        assertEquals(DownloadEngine.OGG_MIME, record.mime)
        assertTrue(record.path!!.endsWith(".ogg"))
        val bytes = File(record.path!!).readBytes()
        assertTrue(OggOpusTagger.pagesOf(bytes) != null)
        assertEquals("bbbbbbbbbbb", DownloadRelink.idIn(bytes))
        assertEquals(listOf("remux", "commit", "discard"), events.toList())
        // Nothing of the copy or the move stays in the partial folder.
        assertTrue(File(root, DownloadPaths.PARTIAL).listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `an Opus copy on a phone that cannot write Ogg is fetched as AAC instead`() = runBlocking<Unit> {
        oggWritable = false
        cached["ccccccccccc"] = webm
        val record = download("ccccccccccc")
        assertTrue(requests.isNotEmpty())
        assertTrue(requests.all { "itag=140" in it })
        assertEquals("audio/mp4", record.mime)
        assertTrue("remux" !in events)
    }

    @Test
    fun `a failed move into Ogg falls back to fetching AAC`() = runBlocking<Unit> {
        remuxWorks = false
        cached["ddddddddddd"] = webm
        val record = download("ddddddddddd")
        assertEquals("audio/mp4", record.mime)
        assertTrue(requests.all { "itag=140" in it })
        assertEquals(listOf("remux", "commit", "discard"), events.toList())
    }

    @Test
    fun `the cache copy stays when the download could not be put in its place`() = runBlocking<Unit> {
        commitFails = true
        cached["eeeeeeeeeee"] = mp4
        downloads.download(listOf(song("eeeeeeeeeee")))
        withTimeout(WAIT_MS) { downloads.snapshot.first { "eeeeeeeeeee" in it.jobs } }
        downloads.drain()
        withTimeout(WAIT_MS) { downloads.snapshot.first { it.jobs["eeeeeeeeeee"]?.state == DownloadJob.STATE_FAILED } }
        assertTrue("commit first, then discard", discarded.isEmpty())
    }

    @Test
    fun `High quality fetches Opus and moves it into Ogg`() = runBlocking<Unit> {
        settings[Keys.DOWNLOAD_QUALITY] = DownloadQualities.HIGH
        val record = download("fffffffffff")
        assertTrue(requests.isNotEmpty() && requests.all { "itag=251" in it })
        assertEquals(DownloadEngine.OGG_MIME, record.mime)
        assertEquals(251, record.itag)
        assertEquals(160, record.kbps)
    }

    @Test
    fun `High quality where the move fails is AAC`() = runBlocking<Unit> {
        settings[Keys.DOWNLOAD_QUALITY] = DownloadQualities.HIGH
        remuxWorks = false
        val record = download("ggggggggggg")
        assertEquals("audio/mp4", record.mime)
        assertTrue(requests.any { "itag=251" in it } && requests.any { "itag=140" in it })
    }

    @Test
    fun `a song whole in the song cache downloads on mobile data with Wi-Fi only on, with no data`() = runBlocking<Unit> {
        runtime[NETWORK_STATE] = NetworkState.METERED
        settings[Keys.DOWNLOAD_WIFI_ONLY] = true
        cached["hhhhhhhhhhh"] = mp4
        val record = download("hhhhhhhhhhh")
        assertTrue("no request at all", requests.isEmpty())
        assertEquals("audio/mp4", record.mime)
    }

    @Test
    fun `a song whole in the song cache downloads offline and in Offline mode`() = runBlocking<Unit> {
        runtime[NETWORK_STATE] = NetworkState.OFFLINE
        runtime[OFFLINE_REASON] = OfflineReason.NO_NETWORK
        cached["iiiiiiiiiii"] = mp4
        download("iiiiiiiiiii")
        runtime[OFFLINE_REASON] = OfflineReason.OFFLINE_MODE
        cached["jjjjjjjjjjj"] = mp4
        download("jjjjjjjjjjj")
        assertTrue("no request at all", requests.isEmpty())
    }

    @Test
    fun `a copy the song cache cannot give after all waits for the network instead of fetching`() = runBlocking<Unit> {
        runtime[NETWORK_STATE] = NetworkState.METERED
        settings[Keys.DOWNLOAD_WIFI_ONLY] = true
        claimed += "kkkkkkkkkkk"
        downloads.download(listOf(song("kkkkkkkkkkk")))
        withTimeout(WAIT_MS) { downloads.snapshot.first { "kkkkkkkkkkk" in it.jobs } }
        // The drain tries the copy once, finds none, and ends with the song waiting for Wi-Fi like any other.
        downloads.drain()
        assertTrue("no request at all", requests.isEmpty())
        assertEquals(DownloadStatus.Waiting(WaitReason.WIFI), downloads.statusOf("kkkkkkkkkkk"))
        assertEquals(DownloadJob.STATE_QUEUED, downloads.snapshot.value.jobs.getValue("kkkkkkkkkkk").state)
    }

    @Test
    fun `the routes a download tries`() {
        val webmCopy = DownloadPlanner.Route.CacheCopy(Downloader.Container.WEBM)
        val mp4Copy = DownloadPlanner.Route.CacheCopy(Downloader.Container.MP4)
        val aac = DownloadPlanner.Route.AacStream
        val opus = DownloadPlanner.Route.OpusStream
        assertEquals(listOf(mp4Copy, aac), DownloadPlanner.routes(Downloader.Container.MP4, DownloadQualities.NORMAL, oggWritable = false))
        assertEquals(listOf(webmCopy, aac), DownloadPlanner.routes(Downloader.Container.WEBM, DownloadQualities.NORMAL, oggWritable = true))
        assertEquals(listOf(aac), DownloadPlanner.routes(Downloader.Container.WEBM, DownloadQualities.NORMAL, oggWritable = false))
        assertEquals(listOf(opus, aac), DownloadPlanner.routes(null, DownloadQualities.HIGH, oggWritable = true))
        assertEquals(listOf(aac), DownloadPlanner.routes(null, DownloadQualities.HIGH, oggWritable = false))
    }

    companion object {
        private const val WAIT_MS = 20_000L
    }
}
