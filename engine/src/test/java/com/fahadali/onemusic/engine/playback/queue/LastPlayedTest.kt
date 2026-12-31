package com.fahadali.onemusic.engine.playback.queue

import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import kotlin.test.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The restart snapshot: what is stored, what comes back, and what is refused. */
class LastPlayedTest {

    private lateinit var prefs: MemoryPrefs

    @Before
    fun setUp() {
        prefs = MemoryPrefs()
        LastPlayed.initForTesting(prefs)
    }

    private fun song(n: Int, tier: QueueTier = QueueTier.CONTEXT) = Song(
        videoId = "content://media/external/audio/media/$n",
        title = "Title $n",
        artist = "Artist $n",
        thumbnailUrl = "content://media/external/audio/albumart/$n",
        durationText = "3:0$n",
        albumName = "Album",
        queueTier = tier,
        queueEntryId = "entry-$n",
        localUri = "content://media/external/audio/media/$n",
        localPath = "/storage/emulated/0/Music/$n.flac",
        playbackSource = "Album",
        playbackSourceType = PlaybackSourceType.BROWSE,
        playbackSourceId = "album-1",
        isExplicit = n % 2 == 0,
    )

    @Test
    fun `a saved queue comes back with every field the queue rows use`() {
        val songs = listOf(song(1), song(2, QueueTier.USER_QUEUE), song(3, QueueTier.AUTOPLAY))
        LastPlayed.saveQueueImmediately(songs, index = 1, positionMs = 42_000L)

        val snapshot = assertNotNull(LastPlayed.load())
        assertEquals(songs, snapshot.songs)
        assertEquals(1, snapshot.index)
        assertEquals(42_000L, snapshot.positionMs)
        assertEquals(LastPlayed.SCHEMA_VERSION, prefs.values["schema_version"])
    }

    @Test
    fun `progress updates touch only the index and position`() {
        LastPlayed.saveQueue(listOf(song(1), song(2)), index = 0)
        val queue = prefs.values["queue"]
        LastPlayed.savePlaybackState(index = 1, positionMs = 9_000L)

        val snapshot = assertNotNull(LastPlayed.load())
        assertEquals(1, snapshot.index)
        assertEquals(9_000L, snapshot.positionMs)
        assertEquals(queue, prefs.values["queue"])
    }

    @Test
    fun `progress with no queue stored writes nothing`() {
        LastPlayed.savePlaybackState(index = 3, positionMs = 1_000L)
        assertFalse("index" in prefs.values)
        assertNull(LastPlayed.load())
    }

    @Test
    fun `a long queue is stored as the window around the current entry`() {
        val songs = (0 until 200).map { song(it) }
        LastPlayed.saveQueue(songs, index = 100)

        val snapshot = assertNotNull(LastPlayed.load())
        assertEquals(MAX_QUEUE_HISTORY + 1 + 50, snapshot.songs.size)
        assertEquals(MAX_QUEUE_HISTORY, snapshot.index)
        assertEquals(songs[100], snapshot.songs[snapshot.index])
    }

    @Test
    fun `an empty queue clears the snapshot`() {
        LastPlayed.saveQueue(listOf(song(1)), index = 0)
        LastPlayed.saveQueue(emptyList(), index = 0)
        assertNull(LastPlayed.load())
        assertEquals(emptyMap<String, Any?>(), prefs.values)
    }

    @Test
    fun `a snapshot of another schema is not read`() {
        LastPlayed.saveQueue(listOf(song(1)), index = 0)
        prefs.values["schema_version"] = LastPlayed.SCHEMA_VERSION + 1
        assertNull(LastPlayed.load())
        prefs.values.remove("schema_version")
        assertNull(LastPlayed.load())
    }

    @Test
    fun `the length of the last track is remembered for that track alone`() {
        LastPlayed.saveLength("a", 214_000L)
        LastPlayed.saveLength("a", 0L)
        assertEquals(214_000L, LastPlayed.lengthOf("a"))
        assertEquals(0L, LastPlayed.lengthOf("b"))
    }

    @Test
    fun `an unreadable queue is no queue`() {
        prefs.values["schema_version"] = LastPlayed.SCHEMA_VERSION
        prefs.values["queue"] = "{not json"
        assertNull(LastPlayed.load())
    }

    @Test
    fun `an unknown tier reads as a context row and a stale index is clamped`() {
        LastPlayed.saveQueue(listOf(song(1)), index = 0)
        prefs.values["queue"] = (prefs.values["queue"] as String).replace("\"CONTEXT\"", "\"LATER_TIER\"")
        prefs.values["index"] = 7
        val snapshot = assertNotNull(LastPlayed.load())
        assertEquals(QueueTier.CONTEXT, snapshot.songs.single().queueTier)
        assertEquals(0, snapshot.index)
    }
}
