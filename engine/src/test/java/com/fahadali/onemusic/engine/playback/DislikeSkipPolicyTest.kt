package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DislikeSkipPolicyTest {

    @Test
    fun anIndifferentCurrentTrackSkips() = assertTrue(shouldSkipAfterDislike(LikeStatus.INDIFFERENT, "target", "target"))

    @Test
    fun aLikedCurrentTrackSkips() = assertTrue(shouldSkipAfterDislike(LikeStatus.LIKE, "target", "target"))

    @Test
    fun undoingADislikeDoesNotSkip() = assertFalse(shouldSkipAfterDislike(LikeStatus.DISLIKE, "target", "target"))

    @Test
    fun aTrackThatIsNotCurrentDoesNotSkip() {
        assertFalse(shouldSkipAfterDislike(LikeStatus.INDIFFERENT, "target", "current"))
        assertFalse(shouldSkipAfterDislike(LikeStatus.LIKE, "target", "current"))
    }

    @Test
    fun noCurrentTrackDoesNotSkip() = assertFalse(shouldSkipAfterDislike(LikeStatus.INDIFFERENT, "target", null))

    @Test
    fun dislikedTracksLeaveABatch() {
        val songs = listOf("a", "b", "c").map { com.fahadali.onemusic.engine.model.Song(videoId = it, title = it, artist = "x", thumbnailUrl = null) }
        val kept = withoutDisliked(songs) { if (it == "b") LikeStatus.DISLIKE else null }
        assertTrue(kept.map { it.videoId } == listOf("a", "c"))
    }
}
