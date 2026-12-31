package com.fahadali.onemusic.engine.youtube.stream

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A quality ceiling change forgets the remembered stream URLs, except those of tracks already partly in the song cache: their entry
 * holds one stream's bytes, and another stream picked under the new ceiling would be appended to them.
 */
class StreamResolverMemoTest {

    @After
    fun tearDown() = StreamResolver.forgetResolved()

    @Test
    fun aCeilingChangeKeepsTheStreamOfATrackPartlyCached() {
        StreamResolver.remember("playing0001", "https://example.googlevideo.com/a?itag=251")
        StreamResolver.remember("nextsong001", "https://example.googlevideo.com/b?itag=251")
        StreamResolver.remember("oldsong0001", "https://example.googlevideo.com/c?itag=251")
        StreamResolver.forgetResolved(keep = { it == "playing0001" || it == "nextsong001" })
        assertEquals(setOf("playing0001", "nextsong001"), StreamResolver.rememberedIds())
        StreamResolver.forgetResolved()
        assertEquals(emptySet<String>(), StreamResolver.rememberedIds())
    }
}
