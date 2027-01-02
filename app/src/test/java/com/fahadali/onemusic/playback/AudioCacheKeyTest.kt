package com.fahadali.onemusic.playback

import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.cache.AudioCache
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * The song cache: keyed by the video id alone, files on the phone pass it by, a track held whole replays with no connection (the
 * cache sits above the resolver), and a layout change clears it once.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AudioCacheKeyTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var root: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val open = mutableListOf<AudioCache>()
    private val content = Random(3).nextBytes(64 * 1024)
    private val id = "dQw4w9WgXcQ"

    @Before
    fun setUp() {
        root = File(context.cacheDir, "audio-cache-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        open.forEach { it.release() }
        scope.cancel()
        root.deleteRecursively()
    }

    private fun cache(format: Int = AudioCache.CACHE_FORMAT, wait: Long = 0L) = AudioCache(
        dir = { File(root, "audio_cache") },
        stateFile = { File(root, "audio_cache_state.json") },
        databaseProvider = { StandaloneDatabaseProvider(context) },
        limitBytes = flowOf(1L shl 30),
        initialLimitBytes = 1L shl 30,
        scope = scope,
        io = Dispatchers.IO,
        contentLength = { content.size.toLong() },
        cacheFormat = format,
        prefetchDelayMs = wait,
    ).also { open += it }

    private fun spec(uri: String) = DataSpec(Uri.parse(uri))

    @Test
    fun theKeyIsTheVideoIdAlone() {
        val cache = cache()
        assertEquals(id, cache.keyFactory.buildCacheKey(spec(YouTubeUris.watchString(id))))
        assertEquals(id, cache.keyFactory.buildCacheKey(spec("onemusic-src://watch?list=RD&v=$id")))
        val file = "content://media/external/audio/media/5"
        assertEquals(file, cache.keyFactory.buildCacheKey(spec(file)))
    }

    @Test
    fun aTrackHeldWholeReplaysWithNoConnection() {
        val cache = cache()
        val network = FakeStream(content)
        val factory = cache.playbackFactory(network.factory())

        assertArrayEquals(content, readAll(factory.createDataSource(), spec(YouTubeUris.watchString(id))))
        assertTrue(cache.isFullyCached(id))
        val opens = network.opened.size

        // Airplane mode: anything that reaches below the cache (the resolver, the network) fails.
        network.offline = true
        assertArrayEquals(content, readAll(factory.createDataSource(), spec(YouTubeUris.watchString(id))))
        assertEquals("the resolver was never asked", opens, network.opened.size)
    }

    @Test
    fun aTrackReadAheadWholeReplaysWithNoConnection() {
        val cache = cache()
        val network = FakeStream(content)
        val factory = cache.playbackFactory(network.factory())

        cache.prefetchNext(Song(id, "Song", "Artist", null).toMediaItem())
        val deadline = System.nanoTime() + 20_000_000_000L
        while (!cache.isFullyCached(id) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue("read-ahead records the whole length", cache.isFullyCached(id))
        assertTrue(cache.holdsBytes(id))
        val opens = network.opened.size

        network.offline = true
        assertArrayEquals(content, readAll(factory.createDataSource(), spec(YouTubeUris.watchString(id))))
        assertEquals("nothing below the cache was asked where the track ends", opens, network.opened.size)
    }

    /** Long before the whole of it is read ahead, the next track has its beginning on disk: a quick skip starts from there. */
    @Test
    fun aTracksBeginningIsThereSoon() {
        val cache = cache(wait = 60_000L)
        cache.playbackFactory(FakeStream(content).factory())
        cache.prefetchNext(Song(id, "Song", "Artist", null).toMediaItem())
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!cache.holdsBytes(id) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(cache.holdsBytes(id))
        cache.cancelPrefetch()
    }

    @Test
    fun filesOnThePhonePassTheCacheBy() {
        val cache = cache()
        val disk = FakeStream(content)
        val factory = cache.playbackFactory(disk.factory())
        val file = "file:///sdcard/Music/song.mp3"
        repeat(2) { assertArrayEquals(content, readAll(factory.createDataSource(), spec(file))) }
        assertEquals("read from the file each time", 2, disk.opened.size)
        assertEquals(0L, runBlocking { cache.sizeBytes() })
    }

    @Test
    fun discardKeepsAWholeCopyOnlyWhenAsked() {
        val cache = cache()
        val factory = cache.playbackFactory(FakeStream(content).factory())
        readAll(factory.createDataSource(), spec(YouTubeUris.watchString(id)))
        cache.discard(id, keepComplete = true)
        assertTrue(cache.isFullyCached(id))
        cache.discard(id, keepComplete = false)
        assertFalse(cache.isFullyCached(id))
    }

    @Test
    fun clearEmptiesIt() {
        val cache = cache()
        readAll(cache.playbackFactory(FakeStream(content).factory()).createDataSource(), spec(YouTubeUris.watchString(id)))
        assertTrue(runBlocking { cache.sizeBytes() } >= content.size)
        runBlocking { cache.clear() }
        assertEquals(0L, runBlocking { cache.sizeBytes() })
    }

    @Test
    fun aNewLayoutClearsTheCacheOnce() {
        val first = cache(format = 1)
        readAll(first.playbackFactory(FakeStream(content).factory()).createDataSource(), spec(YouTubeUris.watchString(id)))
        assertTrue(first.isFullyCached(id))
        first.release()

        val bumped = cache(format = 2)
        assertFalse("entries of the old layout are gone", bumped.isFullyCached(id))
        readAll(bumped.playbackFactory(FakeStream(content).factory()).createDataSource(), spec(YouTubeUris.watchString(id)))
        bumped.release()

        val again = cache(format = 2)
        assertTrue("only once", again.isFullyCached(id))
    }

    @Test
    fun aFailedNetworkReadIsAFailure() {
        val cache = cache()
        val network = FakeStream(content).apply { offline = true }
        try {
            readAll(cache.playbackFactory(network.factory()).createDataSource(), spec(YouTubeUris.watchString(id)))
            throw AssertionError("read with no connection and nothing cached")
        } catch (expected: IOException) {
            assertFalse(cache.isFullyCached(id))
        }
    }
}
