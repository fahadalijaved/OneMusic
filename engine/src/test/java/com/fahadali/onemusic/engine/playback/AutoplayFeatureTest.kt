package com.fahadali.onemusic.engine.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoplayFeatureTest {

    private val settings = SettingsStore(MemoryPrefs())
    private val log = mutableListOf<String>()
    private val queue = mutableListOf<MediaItem>()
    private var current = 0
    private var repeatMode = Player.REPEAT_MODE_OFF
    private val radioAsked = mutableListOf<String>()
    private var radio: List<Song> = List(15) { online("radio${it.toString().padStart(6, '0')}", "Song $it", "Artist $it") }

    private val deck: ExoPlayer = RecordingPlayers.exoPlayer(
        log, "deck",
        mapOf(
            "getMediaItemCount" to { _: Array<Any?> -> queue.size },
            "getCurrentMediaItemIndex" to { _: Array<Any?> -> current },
            "getCurrentMediaItem" to { _: Array<Any?> -> queue.getOrNull(current) },
            "getMediaItemAt" to { args: Array<Any?> -> queue[args[0] as Int] },
            "getRepeatMode" to { _: Array<Any?> -> repeatMode },
            "addMediaItems" to { args: Array<Any?> ->
                @Suppress("UNCHECKED_CAST")
                queue += args[0] as List<MediaItem>
                log += "deck.add(${(args[0] as List<*>).size})"
            },
            "removeMediaItem" to { args: Array<Any?> -> queue.removeAt(args[0] as Int); log += "deck.remove(${args[0]})" },
        ),
    )

    private class Host(
        override val scope: CoroutineScope,
        override val settings: SettingsStore,
        override val player: ExoPlayer,
        override val events: SharedFlow<PlaybackEvent>,
        override val party: PartyGate,
        override val runtime: RuntimeState,
        val allowed: () -> Boolean,
    ) : ServiceHost {
        override val context: Context get() = error("not used")
        override val sessionPlayer: Player get() = error("not used")
        override fun autoplayAllowed(): Boolean = allowed()
    }

    private class Party(override val inParty: Boolean, host: Boolean) : PartyGate by PartyGate.None {
        override val addsAutoplay = !inParty || host
        var told = 0
        override fun onQueueChanged() {
            told++
        }
    }

    private fun online(id: String, title: String = id, artist: String = "Seed Artist") =
        Song(videoId = id.padEnd(11, 'x').take(11), title = title, artist = artist, thumbnailUrl = null)

    private fun local(id: Int) = Song(videoId = "content://media/external/audio/media/$id", title = "Local $id", artist = "Me", thumbnailUrl = null, localUri = "content://media/external/audio/media/$id")

    private val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 16)

    private val runtime = RuntimeState()

    /** A sleep timer waits for the end of the queue. */
    private val held = MutableStateFlow(false)

    /** The YouTube Music track a file is matched to; none by default. */
    private var matched: Song? = null

    private fun TestScope.attach(party: Party = Party(inParty = false, host = false), allowed: () -> Boolean = { true }, likeOf: (String) -> LikeStatus? = { null }): AutoplayFeature {
        val feature = AutoplayFeature(
            radio = { id -> radioAsked += id; Result.success(radio) },
            likeOf = likeOf,
            retryDelayMs = 1_000,
            seedFor = { song -> if (song.isOnline()) song else matched },
            held = held,
        )
        feature.onAttach(Host(backgroundScope, settings, deck, events, party, runtime, allowed))
        runCurrent()
        return feature
    }

    private fun TestScope.trackChanged() {
        events.tryEmit(PlaybackEvent.TrackChanged(queue.getOrNull(current), previousEnded = false))
        runCurrent()
    }

    private fun autoplayAhead() = (current + 1 until queue.size).count { queue[it].fromAutoplay }

    @Test
    fun aYouTubeTrackIsFollowedByUpToTenOfItsRadio() = runTest {
        queue += online("seed").toMediaItem()
        attach()
        trackChanged()
        assertEquals(listOf(online("seed").videoId), radioAsked)
        assertEquals(MAX_QUEUED_AUTOPLAY, queue.size - 1)
        assertEquals(MAX_QUEUED_AUTOPLAY, autoplayAhead())
        assertTrue(queue.drop(1).all { it.queueTier == QueueTier.AUTOPLAY })
    }

    @Test
    fun nothingIsAddedWhileASleepTimerWaitsForTheEndOfTheQueue() = runTest {
        held.value = true
        queue += online("seed").toMediaItem()
        attach()
        trackChanged()
        assertEquals(0, autoplayAhead())
        held.value = false
        runCurrent()
        assertEquals("the timer turned off, the queue goes on as usual", MAX_QUEUED_AUTOPLAY, autoplayAhead())
    }

    @Test
    fun theQueueIsLeftAloneWhileARemovalCanBeUndone() = runTest {
        queue += online("seed").toMediaItem()
        runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice("token", "Queue cleared")
        var allowed = true
        attach(allowed = { allowed })
        trackChanged()
        assertEquals("a song coming in would withdraw the undo", 1, queue.size)
        runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = null
        runCurrent()
        assertEquals(MAX_QUEUED_AUTOPLAY, autoplayAhead())

        // Undone: the list goes on, and AutoPlay is not due yet.
        current = 5
        radio = List(15) { online("more${it.toString().padStart(7, '0')}", "More $it", "Other $it") }
        runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice("token2", "Queue cleared")
        trackChanged()
        allowed = false
        runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = null
        runCurrent()
        assertEquals(1 + MAX_QUEUED_AUTOPLAY, queue.size)
    }

    @Test
    fun aFileOnThePhoneSeedsTheRadioOfItsMatch() = runTest {
        matched = online("matched")
        queue += local(1).toMediaItem()
        attach()
        trackChanged()
        assertEquals(listOf(online("matched").videoId), radioAsked)
        assertEquals(MAX_QUEUED_AUTOPLAY, autoplayAhead())
        assertTrue(queue.drop(1).all { it.queueTier == QueueTier.AUTOPLAY })
    }

    @Test
    fun aFileWithNoMatchSeedsNothing() = runTest {
        queue += local(1).toMediaItem()
        attach()
        trackChanged()
        assertTrue(radioAsked.isEmpty())
        assertEquals(1, queue.size)
    }

    @Test
    fun theSwitchOffAddsNothing() = runTest {
        settings[Keys.AUTOPLAY] = false
        queue += online("seed").toMediaItem()
        attach()
        trackChanged()
        assertTrue(radioAsked.isEmpty())
    }

    @Test
    fun turningTheSwitchOffTakesTheUpcomingAutoplayOut() = runTest {
        queue += online("seed").toMediaItem()
        attach()
        trackChanged()
        assertEquals(11, queue.size)
        settings[Keys.AUTOPLAY] = false
        runCurrent()
        assertEquals(1, queue.size)
    }

    @Test
    fun repeatAllAddsNothing() = runTest {
        queue += online("seed").toMediaItem()
        repeatMode = Player.REPEAT_MODE_ALL
        attach()
        trackChanged()
        assertTrue(radioAsked.isEmpty())
    }

    @Test
    fun aPartysQueueIsThePartys() = runTest {
        queue += online("seed").toMediaItem()
        attach(Party(inParty = true, host = false))
        trackChanged()
        assertTrue(radioAsked.isEmpty())
    }

    @Test
    fun aPartysHostAddsForEverybodyAndTheyAreTold() = runTest {
        queue += online("seed").toMediaItem()
        val party = Party(inParty = true, host = true)
        attach(party)
        trackChanged()
        assertEquals(1, radioAsked.size)
        assertEquals(1, party.told)
    }

    @Test
    fun aBoundedContextWaitsForItsLastTrack() = runTest {
        queue += online("seed").toMediaItem()
        var allowed = false
        attach(allowed = { allowed })
        trackChanged()
        assertTrue(radioAsked.isEmpty())
        allowed = true
        trackChanged()
        assertEquals(1, radioAsked.size)
    }

    @Test
    fun dislikedTracksAreLeftOut() = runTest {
        radio = listOf(online("liked", "A", "One"), online("hated", "B", "Two"), online("plain", "C", "Three"))
        queue += online("seed").toMediaItem()
        attach(likeOf = { if (it == online("hated").videoId) LikeStatus.DISLIKE else null })
        trackChanged()
        assertEquals(listOf(online("liked").videoId, online("plain").videoId), queue.drop(1).map { it.mediaId })
    }

    @Test
    fun oneLoadPerTrackHoweverManyCallbacks() = runTest {
        queue += online("seed").toMediaItem()
        attach()
        repeat(3) { trackChanged() }
        assertEquals(1, radioAsked.size)
    }

    @Test
    fun theQueueIsToppedUpAsAutoplayIsPlayed() = runTest {
        queue += online("seed").toMediaItem()
        attach()
        trackChanged()
        current = 3
        radio = List(15) { online("more${it.toString().padStart(7, '0')}", "More $it", "Other $it") }
        trackChanged()
        assertEquals(MAX_QUEUED_AUTOPLAY, autoplayAhead())
        assertEquals(2, radioAsked.size)
    }
}
