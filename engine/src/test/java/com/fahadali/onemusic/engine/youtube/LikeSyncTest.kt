package com.fahadali.onemusic.engine.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LikeSyncTest {

    private val track = Song(videoId = "dQw4w9WgXcQ", title = "Track", artist = "Band", thumbnailUrl = null)
    private val file = Song(videoId = "content://media/external/audio/media/9", title = "File", artist = "Me", thumbnailUrl = null, localUri = "content://media/external/audio/media/9")
    private val rated = mutableListOf<Pair<String, LikeStatus>>()

    @Before
    @After
    fun forget() = LikeState.clear()

    @Test
    fun aHeartOnATrackLikesItOnTheAccount() = runTest {
        val sync = LikeSync(backgroundScope, signedIn = { true }, rate = { id, status -> rated += id to status; Result.success(Unit) })
        sync.changed(track, favourite = true)
        assertEquals("shown at once", LikeStatus.LIKE, LikeState.overrides.value[track.videoId])
        runCurrent()
        assertEquals(listOf(track.videoId to LikeStatus.LIKE), rated)

        sync.changed(track, favourite = false)
        runCurrent()
        assertEquals(track.videoId to LikeStatus.INDIFFERENT, rated.last())
        assertEquals(LikeStatus.INDIFFERENT, LikeState.overrides.value[track.videoId])
    }

    @Test
    fun aRefusalPutsTheRatingBack() = runTest {
        val sync = LikeSync(backgroundScope, signedIn = { true }, rate = { _, _ -> Result.failure(IllegalStateException("403")) })
        sync.changed(track, favourite = true)
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value[track.videoId])
        runCurrent()
        assertNull("nothing was known before", LikeState.overrides.value[track.videoId])

        LikeState.set(track.videoId, LikeStatus.LIKE)
        sync.changed(track, favourite = false)
        runCurrent()
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value[track.videoId])
    }

    @Test
    fun aLaterTapIsNotUndoneByAnEarlierRefusal() = runTest {
        val first = CompletableDeferred<Result<Unit>>()
        var calls = 0
        val sync = LikeSync(backgroundScope, signedIn = { true }, rate = { _, _ -> if (calls++ == 0) first.await() else Result.success(Unit) })
        sync.changed(track, favourite = true)
        runCurrent()
        sync.changed(track, favourite = false)
        first.complete(Result.failure(IllegalStateException("late")))
        runCurrent()
        assertEquals(LikeStatus.INDIFFERENT, LikeState.overrides.value[track.videoId])
    }

    @Test
    fun signedOutOrAFileSendsNothing() = runTest {
        LikeSync(backgroundScope, signedIn = { false }, rate = { id, s -> rated += id to s; Result.success(Unit) }).changed(track, true)
        LikeSync(backgroundScope, signedIn = { true }, rate = { id, s -> rated += id to s; Result.success(Unit) }).changed(file, true)
        runCurrent()
        assertTrue(rated.isEmpty())
        assertTrue(LikeState.overrides.value.isEmpty())
    }
}
