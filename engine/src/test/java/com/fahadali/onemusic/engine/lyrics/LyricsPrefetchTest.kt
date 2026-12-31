package com.fahadali.onemusic.engine.lyrics

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.lyrics.FakeSource.Companion.lineSynced
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy

/** The next song's lyrics, looked up once a track has stayed current for two seconds, and never offline. */
class LyricsPrefetchTest {

    @get:Rule val folder = TemporaryFolder()

    private val runtime = RuntimeState()
    private val queue = listOf("dQw4w9WgXcQ", "aaaaaaaaaaa", "bbbbbbbbbbb").map { MediaItem.Builder().setMediaId(it).build() }
    private var current = 0

    private val deck: ExoPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
        when (method.name) {
            "getNextMediaItemIndex" -> if (current + 1 < queue.size) current + 1 else C.INDEX_UNSET
            "getMediaItemCount" -> queue.size
            "getMediaItemAt" -> queue[args!![0] as Int]
            "getCurrentMediaItem" -> queue[current]
            else -> if (method.returnType == java.lang.Boolean.TYPE) false else null
        }
    } as ExoPlayer

    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 16)

    private inner class Host(override val scope: CoroutineScope, override val settings: SettingsStore) : ServiceHost {
        override val context: Context get() = error("not used")
        override val runtime = this@LyricsPrefetchTest.runtime
        override val player = deck
        override val sessionPlayer: Player get() = error("not used")
        override val events: SharedFlow<PlaybackEvent> = this@LyricsPrefetchTest.events
    }

    private val asked = mutableListOf<String>()

    private fun TestScope.attach(): Pair<LyricsPrefetch, RepositoryRig> {
        val rig = RepositoryRig(this, folder.root)
        rig.of(LyricsSource.LRCLIB).answer = { track -> asked += track.mediaId; lineSynced("next song's words") }
        val prefetch = LyricsPrefetch(rig.repository) { item ->
            LyricsTrack(mediaId = item.mediaId, title = "Made Up", artist = "Nobody", videoId = item.mediaId)
        }
        prefetch.onAttach(Host(backgroundScope, rig.settings))
        runCurrent()
        return prefetch to rig
    }

    private fun TestScope.changeTo(index: Int) {
        current = index
        events.tryEmit(PlaybackEvent.TrackChanged(queue[index], previousEnded = false))
        runCurrent()
    }

    @Test
    fun `the next song is looked up once this one has stayed for two seconds`() = runTest {
        val (_, rig) = attach()
        changeTo(0)
        advanceTimeBy(LyricsPrefetch.IDLE_MS - 1)
        runCurrent()
        assertTrue(asked.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa"), asked)
        assertTrue(rig.cache.read("yt:aaaaaaaaaaa") is LyricsCache.Entry.Found)
    }

    @Test
    fun `a run of skips looks up only where it stopped`() = runTest {
        attach()
        changeTo(0)
        advanceTimeBy(1_000)
        changeTo(1)
        advanceTimeBy(LyricsPrefetch.IDLE_MS + 1)
        runCurrent()
        assertEquals(listOf("bbbbbbbbbbb"), asked)
    }

    @Test
    fun `nothing is looked up offline`() = runTest {
        attach()
        runtime[OFFLINE_REASON] = OfflineReason.OFFLINE_MODE
        changeTo(0)
        advanceTimeBy(LyricsPrefetch.IDLE_MS * 2)
        runCurrent()
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `the last song has no next one to look up`() = runTest {
        attach()
        changeTo(2)
        advanceTimeBy(LyricsPrefetch.IDLE_MS * 2)
        runCurrent()
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `detaching cancels a lookup that has not started`() = runTest {
        val (prefetch, _) = attach()
        changeTo(0)
        prefetch.onDetach()
        advanceTimeBy(LyricsPrefetch.IDLE_MS * 2)
        runCurrent()
        assertTrue(asked.isEmpty())
    }
}
