package com.fahadali.onemusic.engine.youtube.potoken

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PoTokenGeneratorTest {

    private class FakePage : PoTokenMinter {
        var closed = false
        override val isExpired get() = false
        override val isDead get() = closed
        override suspend fun generatePoToken(identifier: String) = "pot:$identifier"
        override fun close() {
            closed = true
        }
    }

    private var made = 0
    private val pages = mutableListOf<FakePage>()

    private fun pageTaking(loadMs: Long): suspend () -> PoTokenMinter = {
        made++
        delay(loadMs)
        FakePage().also { pages += it }
    }

    @Test
    fun aQuickPageMintsAndIsKeptForTheNextAsk() = runTest {
        val generator = PoTokenGenerator(pageTaking(1_000), warmScope = backgroundScope)

        val first = generator.getWebClientPoToken("song1", "session")
        val second = generator.getWebClientPoToken("song2", "session")

        assertEquals("pot:session", first?.playerRequestPoToken)
        assertEquals("pot:song1", first?.streamingDataPoToken)
        assertEquals("pot:song2", second?.streamingDataPoToken)
        assertEquals(1, made)
    }

    @Test
    fun aSlowPageOutlivesTheAskThatGaveUpOnIt() = runTest {
        val generator = PoTokenGenerator(pageTaking(20_000), warmScope = backgroundScope)

        // The first ask waits its 8 s and goes on without a token...
        assertNull(generator.getWebClientPoToken("song1", "session"))
        // ...but the page is not thrown away: it is still loading, and a later ask finds it ready.
        advanceTimeBy(15_000)
        runCurrent()
        val later = generator.getWebClientPoToken("song2", "session")

        assertNotNull(later)
        assertEquals("pot:song2", later?.streamingDataPoToken)
        assertEquals(1, made)
        assertFalse(pages.single().closed)
    }

    @Test
    fun anAskWhileThePageLoadsWaitsOnItInsteadOfStartingAnother() = runTest {
        val generator = PoTokenGenerator(pageTaking(12_000), warmScope = backgroundScope)

        assertNull(generator.getWebClientPoToken("song1", "session"))
        // 8 s in, the page needs 4 s more: the next ask waits on the same load and gets its token.
        val next = generator.getWebClientPoToken("song2", "session")

        assertEquals("pot:song2", next?.streamingDataPoToken)
        assertEquals(1, made)
    }

    @Test
    fun closingStopsAPageStillLoadingAndClosesOneNeverPickedUp() = runTest {
        val generator = PoTokenGenerator(pageTaking(20_000), warmScope = backgroundScope)
        assertNull(generator.getWebClientPoToken("song1", "session"))
        generator.close()
        advanceTimeBy(30_000)
        runCurrent()
        assertTrue(pages.isEmpty())

        val again = PoTokenGenerator(pageTaking(10_000), warmScope = backgroundScope)
        assertNull(again.getWebClientPoToken("song1", "session"))
        advanceTimeBy(5_000)
        runCurrent()
        again.close()
        assertTrue(pages.single().closed)
    }
}
