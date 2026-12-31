package com.fahadali.onemusic.engine.playback.stream

import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import org.junit.Assert.assertEquals
import org.junit.Test

/** The app tells the listener why a track was passed over only when the reason is one they can act on or should know. */
class UnplayableNoticeTest {

    @Test
    fun unplayableReasonsHaveTheirKinds() {
        assertEquals(UnplayableNotice.Kind.LIVE, UnplayableNotice.kindOf(StreamResolver.LIVE))
        assertEquals(UnplayableNotice.Kind.SIGN_IN, UnplayableNotice.kindOf(StreamResolver.AGE_RESTRICTED_SIGNED_OUT))
        assertEquals(UnplayableNotice.Kind.NO_STREAM, UnplayableNotice.kindOf(StreamResolver.NO_STREAM))
        assertEquals(UnplayableNotice.Kind.NOT_TRUSTED, UnplayableNotice.kindOf(StreamResolver.NOT_TRUSTED))
        assertEquals(UnplayableNotice.Kind.OTHER, UnplayableNotice.kindOf("This track is private"))
    }
}
