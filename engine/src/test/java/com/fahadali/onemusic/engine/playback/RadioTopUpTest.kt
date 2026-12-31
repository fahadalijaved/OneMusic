package com.fahadali.onemusic.engine.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A radio goes on past its first [INITIAL_RADIO_TRACKS]: its tracks are AutoPlay's, and AutoPlay tops them up as they run low. */
class RadioTopUpTest {

    private val log = mutableListOf<String>()
    private val queue = mutableListOf<MediaItem>()
    private var current = 0
    private val radioAsked = mutableListOf<String>()
    private var related: List<Song> = List(30) { online("radio$it", "Radio $it").copy(artist = "Artist $it") }

    private var whileLoading: () -> Unit = {}

    private val deck: ExoPlayer = RecordingPlayers.exoPlayer(
        log, "deck",
        mapOf(
            "getMediaItemCount" to { _: Array<Any?> -> queue.size },
            "getCurrentMediaItemIndex" to { _: Array<Any?> -> if (queue.isEmpty()) -1 else current },
            "getCurrentMediaItem" to { _: Array<Any?> -> queue.getOrNull(current) },
            "getMediaItemAt" to { args: Array<Any?> -> queue[args[0] as Int] },
            "addMediaItems" to { args: Array<Any?> ->
                @Suppress("UNCHECKED_CAST")
                if (args.size == 2) queue.addAll(args[0] as Int, args[1] as List<MediaItem>) else queue += args[0] as List<MediaItem>
                log += "deck.add"
            },
            "removeMediaItems" to { args: Array<Any?> ->
                repeat((args[1] as Int) - (args[0] as Int)) { queue.removeAt(args[0] as Int) }
                log += "deck.removeRange(${args[0]},${args[1]})"
            },
            "setMediaItems" to { args: Array<Any?> ->
                @Suppress("UNCHECKED_CAST")
                val items = args[0] as List<MediaItem>
                queue.clear()
                queue += items
                current = args[1] as Int
                log += "deck.set(${items.size})"
            },
        ),
    )

    private class Host(
        override val scope: CoroutineScope,
        override val player: ExoPlayer,
        override val runtime: RuntimeState,
        override val events: SharedFlow<PlaybackEvent>,
    ) : ServiceHost {
        override val context: Context get() = error("not used")
        override val settings = SettingsStore(MemoryPrefs())
        override val sessionPlayer: Player get() = error("not used")
        override fun autoplayAllowed(): Boolean = true
    }

    private fun online(id: String, title: String = id) =
        Song(videoId = id.padEnd(11, 'x').take(11), title = title, artist = "Marlow Fen", thumbnailUrl = null)

    private val runtime = RuntimeState()
    private var cleared = 0

    private fun feature(seedFor: suspend (Song) -> Song? = { if (it.isOnline()) it else null }): RadioFeature = RadioFeature(
        radio = { id -> radioAsked += id; whileLoading(); Result.success(related) },
        seedFor = seedFor,
        likeOf = { null },
        clearContext = { cleared++ },
    )

    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 16)

    private fun ids() = queue.map { it.mediaId }

    @Test
    fun theRadioKeepsAddingPastItsFirstTracks() = runTest {
        val seed = online("seed")
        queue += seed.toMediaItem()
        val host = Host(backgroundScope, deck, runtime, events)
        val radio = feature().also { it.onAttach(host) }
        // AutoPlay asks the radio of the track playing; its answers are fresh tracks each time.
        var batch = 0
        val autoplay = AutoplayFeature(
            radio = { id ->
                radioAsked += id
                batch++
                Result.success(List(15) { online("m${batch}x$it").copy(artist = "Band ${batch}x$it") })
            },
            likeOf = { null },
            seedFor = { it },
        )
        autoplay.onAttach(host)
        runCurrent()
        assertEquals(RadioResult.STARTED, radio.start(seed))
        val started = queue.size
        assertEquals(1 + INITIAL_RADIO_TRACKS, started)
        // Near the radio's end: AutoPlay tops its part of the queue up from the track playing.
        current = started - 3
        events.tryEmit(PlaybackEvent.TrackChanged(queue[current], previousEnded = true))
        runCurrent()
        assertTrue("more tracks came: ${queue.size}", queue.size > started)
        assertEquals(MAX_QUEUED_AUTOPLAY, (current + 1 until queue.size).count { queue[it].fromAutoplay })
        assertTrue(queue.drop(started).all { it.queueTier == QueueTier.AUTOPLAY })
        autoplay.onDetach()
    }
}
