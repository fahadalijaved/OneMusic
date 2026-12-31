package com.fahadali.onemusic.playback

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.ChunkedDataSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Ranged reads: a whole track is fetched as bounded ranges, each re-opened where the last ended, and refusals are reported. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ChunkedDataSourceTest {

    private val content = Random(7).nextBytes(10_000)
    private val upstream = FakeStream(content)
    private val refusals = mutableListOf<Pair<String, Int>>()
    private val url = "https://rr1.example.test/videoplayback?c=WEB&clen=${content.size}"

    private fun source(chunk: Long = 4_000, perClient: Long = Long.MAX_VALUE) =
        ChunkedDataSource(upstream, chunk, rangeBytesFor = { perClient }, refused = { u, code -> refusals += u to code })

    @Test
    fun aWholeTrackIsReadAsBoundedRanges() {
        val bytes = readAll(source(), DataSpec(Uri.parse(url)))
        assertArrayEquals(content, bytes)
        assertEquals(listOf(0L to 4_000L, 4_000L to 4_000L, 8_000L to 2_000L), upstream.opened.map { it.position to it.length })
    }

    @Test
    fun theClientsOwnLimitNarrowsTheRanges() {
        readAll(source(chunk = 4_000, perClient = 2_500), DataSpec(Uri.parse(url)))
        assertTrue(upstream.opened.all { it.length <= 2_500 })
        assertEquals(4, upstream.opened.size)
    }

    @Test
    fun aBoundedRequestIsSplitToo() {
        val spec = DataSpec.Builder().setUri(url).setPosition(1_000).setLength(5_000).build()
        val bytes = readAll(source(chunk = 2_000), spec)
        assertArrayEquals(content.copyOfRange(1_000, 6_000), bytes)
        assertEquals(listOf(1_000L, 3_000L, 5_000L), upstream.opened.map { it.position })
    }

    @Test
    fun aTruncatedRangeIsPickedUpWhereItStopped() {
        upstream.shortNext = 500
        val bytes = readAll(source(), DataSpec(Uri.parse(url)))
        assertArrayEquals(content, bytes)
        assertEquals(listOf(0L, 3_500L, 7_500L), upstream.opened.map { it.position })
    }

    @Test
    fun aServerSendingNothingIsGivenUpOn() {
        upstream.empty = true
        val bytes = readAll(source(), DataSpec(Uri.parse(url)))
        assertEquals(0, bytes.size)
        assertTrue("gave up after ${upstream.opened.size} opens", upstream.opened.size <= ChunkedDataSource.MAX_EMPTY_RANGES + 1)
    }

    @Test
    fun aRefusedRangeGoesBackToWhoeverMintedTheUrl() {
        upstream.refuse = 403
        try {
            source().open(DataSpec(Uri.parse(url)))
            fail()
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            assertEquals(403, e.responseCode)
        }
        assertEquals(1, refusals.size)
        assertEquals(403, refusals.single().second)
        assertTrue(refusals.single().first.startsWith("https://rr1.example.test/videoplayback"))
    }

    @Test
    fun anAddressWithoutItsLengthIsForwardedAsItIs() {
        val plain = "https://example.test/a.m4a"
        val bytes = readAll(source(), DataSpec(Uri.parse(plain)))
        assertArrayEquals(content, bytes)
        assertEquals(1, upstream.opened.size)
    }
}
