package com.fahadali.onemusic.playback.status

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.playback.stream.status.StreamTraffic
import com.fahadali.onemusic.engine.playback.stream.status.TrafficReading
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the HTTP reads and the stream searches say about each song: bytes, time spent reading, and the search's figures. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class StreamTrafficTest {

    private var now = 10_000L
    private val traffic = StreamTraffic { now }
    private val reading = TrafficReading()

    private fun spec(id: String?) = DataSpec.Builder().setUri(Uri.parse("https://example.invalid/a")).setCustomData(id?.let { StreamTraffic.Tag(it) }).build()

    @Test
    fun onlyTaggedReadsCount() {
        traffic.onTransferStart(FakeSource, spec(null), true)
        traffic.onBytesTransferred(FakeSource, spec(null), true, 5_000)
        traffic.read("a", reading)
        assertEquals(0, reading.bytes)
        val a = spec("a")
        traffic.onTransferStart(FakeSource, a, true)
        traffic.onBytesTransferred(FakeSource, a, true, 4_000)
        traffic.read("a", reading)
        assertEquals(4_000, reading.bytes)
        assertTrue(reading.transferring)
    }

    @Test
    fun timeCountsOnlyWhileAReadIsOpen() {
        val a = spec("a")
        traffic.onTransferStart(FakeSource, a, true)
        now += 300
        traffic.onTransferEnd(FakeSource, a, true)
        now += 5_000
        traffic.read("a", reading)
        assertEquals(300, reading.activeMs)
        assertFalse(reading.transferring)
        traffic.onTransferStart(FakeSource, a, true)
        traffic.onTransferStart(FakeSource, a, true)
        now += 200
        traffic.onTransferEnd(FakeSource, a, true)
        traffic.read("a", reading)
        assertEquals("two overlapping reads count once", 500, reading.activeMs)
    }

    @Test
    fun aSearchIsTimedWithItsSteps() {
        traffic.resolveStarted("a")
        traffic.stepStarted("a", ResolveStep.ASKING)
        traffic.read("a", reading)
        assertTrue(reading.resolving)
        assertEquals(ResolveStep.ASKING, reading.step)
        now += 1_500
        traffic.stepFinished("a", ResolveStep.ASKING, 1_500)
        traffic.resolveFinished("a", "https://x.invalid/videoplayback?itag=251&clen=3620000&c=ANDROID_VR&mime=audio%2Fwebm")
        traffic.read("a", reading)
        assertFalse(reading.resolving)
        assertEquals(1_500, reading.resolveMs)
        assertEquals(1_500, reading.askMs)
        assertFalse(reading.remembered)
        assertEquals(251, reading.itag)
        assertEquals(3_620_000, reading.sizeBytes)
        assertEquals("ANDROID_VR", reading.client)
        assertEquals("audio/webm", reading.mime)
    }

    @Test
    fun aRememberedAddressKeepsTheRealSearchsFigures() {
        traffic.resolveStarted("b")
        now += 5
        traffic.resolveFinished("b", null)
        traffic.read("b", reading)
        assertTrue(reading.remembered)
        assertEquals(5, reading.resolveMs)

        traffic.resolveStarted("a")
        traffic.stepStarted("a", ResolveStep.EXTRACTING)
        now += 900
        traffic.stepFinished("a", ResolveStep.EXTRACTING, 900)
        traffic.resolveFinished("a", null)
        traffic.resolveStarted("a")
        now += 3
        traffic.resolveFinished("a", null)
        traffic.read("a", reading)
        assertEquals(900, reading.resolveMs)
        assertFalse(reading.remembered)
    }

    @Test
    fun queryParametersAreFoundExactly() {
        val url = "https://h.invalid/p?xitag=1&itag=140&mime=audio%2Fmp4&empty="
        assertEquals("140", StreamTraffic.queryParam(url, "itag"))
        assertEquals("audio/mp4", StreamTraffic.queryParam(url, "mime"))
        assertEquals("", StreamTraffic.queryParam(url, "empty"))
        assertNull(StreamTraffic.queryParam(url, "clen"))
        assertNull(StreamTraffic.queryParam("https://h.invalid/p", "itag"))
    }

    private object FakeSource : androidx.media3.datasource.BaseDataSource(true) {
        override fun open(dataSpec: DataSpec): Long = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }
}
