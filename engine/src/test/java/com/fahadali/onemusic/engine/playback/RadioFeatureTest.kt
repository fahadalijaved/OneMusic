package com.fahadali.onemusic.engine.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A radio from a song ([RadioFeature]): loaded before the player is touched, applied only to the queue it was asked for. */
class RadioFeatureTest {

    private val log = mutableListOf<String>()
    private val queue = mutableListOf<MediaItem>()
    private var current = 0
    private val radioAsked = mutableListOf<String>()
    private var related: List<Song> = List(30) { online("radio$it", "Radio $it").copy(artist = "Artist $it") }

    /** Runs while the radio loads (a queue edit made meanwhile). */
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
    ) : ServiceHost {
        override val context: Context get() = error("not used")
        override val settings = SettingsStore(MemoryPrefs())
        override val sessionPlayer: Player get() = error("not used")
        override val events: SharedFlow<PlaybackEvent> = MutableSharedFlow()
        override fun autoplayAllowed(): Boolean = true
    }

    private fun online(id: String, title: String = id) =
        Song(videoId = id.padEnd(11, 'x').take(11), title = title, artist = "Marlow Fen", thumbnailUrl = null)

    private fun local(id: Int, title: String) =
        Song(videoId = "content://media/external/audio/media/$id", title = title, artist = "Marlow Fen", thumbnailUrl = null, localUri = "content://media/external/audio/media/$id")

    private val runtime = RuntimeState()
    private var cleared = 0

    private fun feature(seedFor: suspend (Song) -> Song? = { if (it.isOnline()) it else null }): RadioFeature = RadioFeature(
        radio = { id -> radioAsked += id; whileLoading(); Result.success(related) },
        seedFor = seedFor,
        likeOf = { null },
        clearContext = { cleared++ },
    )

    private fun ids() = queue.map { it.mediaId }

    @Test
    fun theSongPlayingKeepsPlayingWithTheRadioAfterItAndTheOldRestGone() = runTest {
        val seed = online("seed")
        queue += listOf(online("before"), seed, online("after1"), online("after2")).map { it.toMediaItem() }
        current = 1
        val radio = feature().also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.STARTED, radio.start(seed))
        assertEquals(listOf(seed.videoId), radioAsked)
        assertEquals(listOf(online("before").videoId, seed.videoId), ids().take(2))
        assertEquals(INITIAL_RADIO_TRACKS, queue.size - 2)
        assertTrue("the old rest went", online("after1").videoId !in ids() && online("after2").videoId !in ids())
        assertTrue("the radio is AutoPlay's", queue.drop(2).all { it.queueTier == QueueTier.AUTOPLAY })
        assertTrue("the seed was not replaced", log.none { it.startsWith("deck.set") })
        assertEquals(1, cleared)
    }

    @Test
    fun anotherSongPlaysAtOnceFollowedByItsRadio() = runTest {
        queue += listOf(online("one"), online("two")).map { it.toMediaItem() }
        val seed = online("seed")
        val radio = feature().also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.STARTED, radio.start(seed))
        assertEquals(seed.videoId, ids().first())
        assertEquals(1 + INITIAL_RADIO_TRACKS, queue.size)
        assertTrue(log.contains("deck.set(${1 + INITIAL_RADIO_TRACKS})"))
        assertTrue(log.contains("deck.play()"))
    }

    @Test
    fun aQueueChangedWhileTheRadioLoadedIsLeftAlone() = runTest {
        val seed = online("seed")
        queue += listOf(seed, online("next")).map { it.toMediaItem() }
        whileLoading = { queue += online("added").toMediaItem() }
        val radio = feature().also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.FAILED, radio.start(seed))
        assertEquals(listOf(seed.videoId, online("next").videoId, online("added").videoId), ids())
        assertEquals(0, cleared)
    }

    @Test
    fun aSeedThatEndedWhileTheRadioLoadedLeavesTheQueueAlone() = runTest {
        val seed = online("seed")
        queue += listOf(online("before"), seed, online("after1"), online("after2")).map { it.toMediaItem() }
        current = 1
        // The seed ends while the radio loads: the next song plays (the queue's ids are the same).
        whileLoading = { current = 2 }
        val radio = feature().also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.FAILED, radio.start(seed))
        assertEquals(listOf("before", "seed", "after1", "after2").map { online(it).videoId }, ids())
        assertTrue(log.none { it.startsWith("deck.set") || it == "deck.add" })
        assertEquals(0, cleared)
    }

    @Test
    fun aSongOnThePhoneRidesItsMatch() = runTest {
        val file = local(7, "Low Tide")
        val match = online("matched", "Low Tide")
        queue += file.toMediaItem()
        val radio = feature(seedFor = { if (it.isOnline()) it else match }).also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.STARTED, radio.start(file))
        assertEquals(listOf(match.videoId), radioAsked)
        // The file plays on; the radio follows it.
        assertEquals(file.videoId, ids().first())
        assertEquals(1 + INITIAL_RADIO_TRACKS, queue.size)
    }

    @Test
    fun aSongOnThePhoneWithNoMatchChangesNothing() = runTest {
        val file = local(7, "Low Tide")
        queue += file.toMediaItem()
        val radio = feature(seedFor = { null }).also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.NO_MATCH, radio.start(file))
        assertTrue(radioAsked.isEmpty())
        assertEquals(listOf(file.videoId), ids())
    }

    @Test
    fun offlineNothingIsAsked() = runTest {
        runtime[NETWORK_STATE] = NetworkState.OFFLINE
        val radio = feature().also { it.onAttach(Host(backgroundScope, deck, runtime)) }
        assertEquals(RadioResult.OFFLINE, radio.start(online("seed")))
        assertTrue(radioAsked.isEmpty())
        assertTrue(queue.isEmpty())
    }
}
