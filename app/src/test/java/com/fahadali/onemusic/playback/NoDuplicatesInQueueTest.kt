package com.fahadali.onemusic.playback

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.playback.queueTier
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.QueueOnTap
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Adding songs to the queue from the app, on a real ExoPlayer standing in for the controller: "No duplicates in queue" moves a song
 * already coming up instead of queueing it twice, and a tap in a list does what "Queue on tap" says.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NoDuplicatesInQueueTest {

    private lateinit var player: ExoPlayer
    private lateinit var settings: SettingsStore
    private val sent = mutableListOf<Pair<String, Bundle>>()
    private val source = QueueSource("Album", PlaybackSourceType.BROWSE, "a1")

    private inner class FakeLink : SessionLink {
        override val player: Player get() = this@NoDuplicatesInQueueTest.player
        override val sessionExtras: Bundle = Bundle()
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> {
            sent += action to Bundle(args)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun release() = Unit
    }

    private fun song(id: String, tier: QueueTier = QueueTier.CONTEXT) =
        Song(videoId = id, title = "Song $id", artist = "Artist", thumbnailUrl = null, queueTier = tier, queueEntryId = "e-$id", localUri = "file:///music/$id.flac")

    private fun TestScope.actions() = PlaybackActions(
        PlaybackClient(connector = { Futures.immediateFuture<SessionLink>(FakeLink()) }, scope = backgroundScope),
        settings,
    )

    private fun queue(vararg songs: Song, current: Int = 0) {
        player.setMediaItems(songs.map { it.toMediaItem() }, current, 0L)
    }

    private fun ids() = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }

    @Before
    fun setUp() {
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).setLooper(Looper.getMainLooper()).build()
        settings = SettingsStore.open(ApplicationProvider.getApplicationContext(), "queue-test")
    }

    @After
    fun tearDown() {
        player.release()
    }

    @Test
    fun aSongAlreadyComingUpMovesInsteadOfQueueingTwice() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("b"), song("c"), song("d"))

        val result = actions().addToQueue(song("d"), next = true)

        assertEquals(QueueAddResult.MOVED, result)
        assertEquals("nothing added by the app", listOf("a", "b", "c", "d"), ids())
        val (action, args) = sent.single()
        assertEquals(SessionCommands.QUEUE_MOVE_TO_USER, action)
        assertEquals(3, args.getInt(SessionCommands.EXTRA_QUEUE_MOVE_INDEX))
        assertEquals("e-d", args.getString(SessionCommands.EXTRA_QUEUE_MOVE_ENTRY))
        assertTrue(args.getBoolean(SessionCommands.EXTRA_QUEUE_MOVE_NEXT))
    }

    @Test
    fun theSongPlayingNowOrInHistoryIsNotADuplicate() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("b"), song("c"), current = 1)

        assertEquals(QueueAddResult.ADDED, actions().addToQueue(song("b"), next = false))
        assertEquals(QueueAddResult.PLAYS_NEXT, actions().addToQueue(song("a"), next = true))

        // Queued songs go ahead of the rest of the album.
        assertEquals(listOf("a", "b", "a", "b", "c"), ids())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun withTheSettingOffTheSongIsQueuedAgain() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = false
        queue(song("a"), song("b"), song("c"))

        assertEquals(QueueAddResult.ADDED, actions().addToQueue(song("c"), next = false))

        assertEquals(listOf("a", "c", "b", "c"), ids())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun addToQueueGoesAfterTheSongsAlreadyQueuedAndPlayNextAheadOfThem() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("u", QueueTier.USER_QUEUE), song("c"))
        val actions = actions()

        actions.addToQueue(song("x"), next = false)
        actions.addToQueue(song("y"), next = true)

        assertEquals(listOf("a", "y", "u", "x", "c"), ids())
        assertEquals(QueueTier.USER_QUEUE, player.getMediaItemAt(3).queueTier)
    }

    @Test
    fun queueOnTapAddToQueueQueuesTheTappedSong() = runTest {
        settings[Keys.QUEUE_ON_TAP] = QueueOnTap.ADD_TO_QUEUE
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("b"))

        val result = actions().playFromList(listOf(song("x"), song("y")), index = 1, source = source)

        assertEquals(QueueAddResult.ADDED, result)
        assertEquals(listOf("a", "y", "b"), ids())
    }

    @Test
    fun queueOnTapPlayAllHandsTheListToTheService() = runTest {
        settings[Keys.QUEUE_ON_TAP] = QueueOnTap.PLAY_ALL
        queue(song("a"))

        val result = actions().playFromList(listOf(song("x"), song("y"), song("z")), index = 1, source = source)

        assertEquals(QueueAddResult.PLAYING, result)
        val (action, args) = sent.single()
        assertEquals(SessionCommands.START_BOUNDED_CONTEXT, action)
        assertTrue(!args.getString(SessionCommands.EXTRA_BOUNDED_CONTEXT_TOKEN).isNullOrEmpty())
    }

    @Test
    fun queueOnTapPlayOneKeepsTheUsersQueueBehindIt() = runTest {
        settings[Keys.QUEUE_ON_TAP] = QueueOnTap.PLAY_ONE
        queue(song("a"), song("u", QueueTier.USER_QUEUE), song("c"))

        val result = actions().playFromList(listOf(song("x"), song("y")), index = 1, source = source)

        assertEquals(QueueAddResult.PLAYING, result)
        assertEquals(SessionCommands.CLEAR_BOUNDED_CONTEXT, sent.single().first)
        assertEquals(listOf("y", "u"), ids())
    }

    @Test
    fun seeksStayClearOfTheEnd() {
        assertEquals(199_000L, PlaybackActions.guardedSeekTarget(250_000, 200_000))
        assertEquals(0L, PlaybackActions.guardedSeekTarget(-5, 200_000))
        assertEquals(50_000L, PlaybackActions.guardedSeekTarget(50_000, 200_000))
        assertEquals("length not known yet", 50_000L, PlaybackActions.guardedSeekTarget(50_000, 0))
    }

    @Test
    fun severalSongsGoInOneEditPassingOverThoseAlreadyComingUp() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("u", QueueTier.USER_QUEUE), song("c"), song("d"))

        val result = actions().addAllToQueue(listOf(song("x"), song("c"), song("y"), song("x")), next = false, source = source)

        assertEquals(BulkQueueResult(added = 2, alreadyQueued = 2), result)
        // After the songs already queued, in the order given.
        assertEquals(listOf("a", "u", "x", "y", "c", "d"), ids())
        assertEquals(QueueTier.USER_QUEUE, player.getMediaItemAt(2).queueTier)
        assertEquals(QueueTier.USER_QUEUE, player.getMediaItemAt(3).queueTier)
        assertTrue("one edit, no commands", sent.isEmpty())
    }

    @Test
    fun severalSongsToPlayNextGoAheadOfTheQueuedOnes() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("u", QueueTier.USER_QUEUE), song("c"))

        val result = actions().addAllToQueue(listOf(song("x"), song("y")), next = true)

        assertEquals(BulkQueueResult(added = 2, alreadyQueued = 0), result)
        assertEquals(listOf("a", "x", "y", "u", "c"), ids())
    }

    @Test
    fun withTheSettingOffSeveralSongsAreAllQueued() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = false
        queue(song("a"), song("b"))

        val result = actions().addAllToQueue(listOf(song("b"), song("b")), next = false)

        assertEquals(BulkQueueResult(added = 2, alreadyQueued = 0), result)
        assertEquals(listOf("a", "b", "b", "b"), ids())
    }

    @Test
    fun allAlreadyComingUpAddsNothing() = runTest {
        settings[Keys.NO_DUPLICATES_IN_QUEUE] = true
        queue(song("a"), song("b"))

        assertEquals(BulkQueueResult(added = 0, alreadyQueued = 1), actions().addAllToQueue(listOf(song("b")), next = true))
        assertEquals(listOf("a", "b"), ids())
    }
}
