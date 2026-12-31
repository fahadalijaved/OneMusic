package com.fahadali.onemusic.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.now.StreamDetailsSheet
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertTrue

/**
 * Now Playing's stream status and frosted page on made-up YouTube songs: finding the stream, loading toward the start, streaming,
 * just saved, and Stream details over it; the frost under very light, very dark and saturated red covers and with none. The status
 * comes the way the service sends it (a session command on the app's connection).
 */
object StreamScreens {

    /** Cover colours (pictures only): very light, very dark, saturated red, and a colourful one. */
    private val covers = mapOf(
        "light" to (0xFFF7F3EA.toInt() to 0xFFE4E0D8.toInt()),
        "dark" to (0xFF0B0E14.toInt() to 0xFF1C2230.toInt()),
        "red" to (0xFFE0101E.toInt() to 0xFFFF5A7A.toInt()),
        "teal" to (0xFF0E6E73.toInt() to 0xFF6FD3C0.toInt()),
        "dusk" to (0xFFF39A4A.toInt() to 0xFF3B1F5C.toInt()),
    )

    private const val DURATION_MS = 212_000L

    private fun song(id: String, title: String, artist: String, cover: String?): Song {
        val dir = File(Screens.app().cacheDir, "test-covers").apply { mkdirs() }
        val art = cover?.let { coverFile(dir, it) }
        return Song(videoId = id, title = title, artist = artist, thumbnailUrl = art?.let { "file://${it.absolutePath}" }, durationText = "3:32")
    }

    private val songs = listOf(
        "streamLight" to ("Paper Lanterns" to "light"),
        "streamDark0" to ("Midnight Ferry" to "dark"),
        "streamRed00" to ("Red Signal" to "red"),
        "streamNone0" to ("Quiet Harbour" to null),
        "streamTeal0" to ("Tidewater" to "teal"),
        "streamDusk0" to ("Evening Walk" to "dusk"),
    )

    private fun coverFile(dir: File, name: String): File {
        val file = File(dir, "stream-$name.png")
        if (file.exists()) return file
        val (a, b) = covers.getValue(name)
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), a, b, Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        if (name == "dusk") {
            // Something like a photo: a dusk sky, a low sun, a dark hill and a figure on it (the frost should keep its shapes).
            paint.shader = LinearGradient(0f, 0f, 0f, size.toFloat(), a, b, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
            paint.shader = null
            paint.color = 0xFFFFE7A8.toInt()
            canvas.drawCircle(size * 0.3f, size * 0.42f, size * 0.12f, paint)
            paint.color = 0xFF14101C.toInt()
            canvas.drawOval(-size * 0.3f, size * 0.62f, size * 1.3f, size * 1.4f, paint)
            canvas.drawRoundRect(size * 0.62f, size * 0.36f, size * 0.74f, size * 0.72f, size * 0.05f, size * 0.05f, paint)
            paint.color = 0xFF2E7FD8.toInt()
            canvas.drawCircle(size * 0.86f, size * 0.16f, size * 0.07f, paint)
        } else {
            paint.color = b
            canvas.drawCircle(size * 0.68f, size * 0.38f, size * 0.2f, paint)
        }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    /** The connection the screens use: a still player, and the service's side of it to send the status on. */
    private class Link(override val player: Player) : SessionLink {
        override val sessionExtras: Bundle = Bundle()
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        override fun release() = Unit
    }

    private var service: SessionLink.Listener? = null

    /** The player on song [index], [playing] or loading ([buffering]) at [positionMs]. */
    private fun seed(index: Int, buffering: Boolean, positionMs: Long, playing: Boolean = true) {
        LibraryScreens.seedSongs()
        val items = songs.map { (id, v) -> song(id, v.first, if (index % 2 == 0) "Harbour Lights" else "Ada Ferreira", v.second).toMediaItem() }
        val player = LibraryScreens.StillPlayer(items, index, playing, buffering, positionMs, DURATION_MS)
        Screens.app().graph.playbackClient = PlaybackClient(
            SessionConnector { listener ->
                service = listener
                Futures.immediateFuture(Link(player))
            },
            MainScope(),
        )
    }

    private fun send(status: StreamStatus) {
        service!!.onCommand(SessionCommands.STREAM_STATUS, status.toBundle())
    }

    /** A minute of readings before [last], for Stream details' graph: the speed settling, the buffer growing then held. */
    private fun history(last: StreamStatus) {
        val history = Screens.app().graph.playbackClient.streamHistory
        val now = SystemClock.elapsedRealtime()
        for (i in 0 until 200) {
            val t = now - (200 - i) * 300L
            val x = i / 200.0
            val speed = (1_050_000 + 380_000 * kotlin.math.sin(i / 7.0) * (1 - x) + 60_000 * kotlin.math.sin(i / 2.3)).toLong()
            val ahead = minOf(i * 900L, 59_000L)
            history.add(last.copy(throughputBps = speed, aheadMs = ahead), t)
        }
    }

    private fun open(name: String, seed: () -> Unit, index: Int, status: StreamStatus, collapsed: Boolean = false, withHistory: Boolean = false, after: (MainActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                a.selectTab(MainTab.TRACKS)
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected && !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                if (withHistory) history(status.copy(mediaId = songs[index].first))
                send(status.copy(mediaId = songs[index].first))
                Screens.settle(1500)
                if (!collapsed) a.panel.expand(animate = false)
                Screens.settle(300)
                after(a)
                Screens.settle(1000)
                val texts = Screens.texts(a.window.decorView)
                println("SCREENS $name: $texts")
                assertTrue("$name shows the song: $texts", texts.any { it == songs[index].second.first })
                Screens.shot(a, name)
            }
        }
    }

    private val opus = StreamStatus(
        codecMime = "audio/opus", containerMime = "audio/webm", kbps = 160, sampleRateHz = 48_000, channels = 2,
        sizeBytes = 3_620_000, client = "ANDROID_VR", itag = 251, resolveMs = 1_840, askMs = 1_560, checkMs = 410, extractMs = 0,
    )

    /** Finding the stream (asking YouTube), on the red cover. */
    fun finding() = open("stream-finding", { seed(2, buffering = true, positionMs = 0) }, 2,
        StreamStatus(phase = StreamPhase.FINDING, step = ResolveStep.ASKING, findingMs = 1_200))

    /** Loading toward the start: speed, how much is in, when it starts; on the very dark cover. */
    fun buffering() = open("stream-buffering", { seed(1, buffering = true, positionMs = 0) }, 1,
        opus.copy(phase = StreamPhase.BUFFERING, throughputBps = 840_000, transferring = true, aheadMs = 220, startAtMs = 500, startsInMs = 1_400, downloadedBytes = 96_000))

    /** Playing while the rest downloads; on the very light cover. */
    fun streaming() = open("stream-streaming", { seed(0, buffering = false, positionMs = 74_000) }, 0,
        opus.copy(phase = StreamPhase.STREAMING, throughputBps = 1_240_000, transferring = true, aheadMs = 59_000, downloadedBytes = 2_210_000, cachedBytes = 2_210_000))

    /** The song just finished saving for offline; no cover. */
    fun saved() = open("stream-saved", { seed(3, buffering = false, positionMs = 96_000) }, 3,
        opus.copy(phase = StreamPhase.SAVED, aheadMs = 116_000, loadedToEnd = true, downloadedBytes = 3_620_000, cachedBytes = 3_620_000, justSaved = true))

    /** Playing from the song cache; on the colourful cover. */
    fun fromCache() = open("stream-from-cache", { seed(4, buffering = false, positionMs = 30_000) }, 4,
        opus.copy(phase = StreamPhase.FROM_CACHE, aheadMs = 40_000, cachedBytes = 3_620_000, remembered = true, resolveMs = -1))

    /** Stream details over the red cover while streaming. */
    fun details() = open("stream-details", { seed(2, buffering = false, positionMs = 40_000) }, 2,
        opus.copy(phase = StreamPhase.STREAMING, throughputBps = 1_080_000, transferring = true, aheadMs = 59_000, downloadedBytes = 2_400_000, cachedBytes = 2_400_000),
        withHistory = true) { a ->
        StreamDetailsSheet.show(a.supportFragmentManager, 0xFFE0101E.toInt())
    }

    /** Stream details for a song saved on the phone (nothing downloaded this run, the stream not looked up), over a photo-like cover. */
    fun detailsSaved() = open("stream-details-saved", { seed(5, buffering = false, positionMs = 14_000) }, 5,
        opus.copy(phase = StreamPhase.SAVED, kbps = 140, kbpsEstimated = true, sizeBytes = 3_300_000, cachedBytes = 3_300_000,
            loadedToEnd = true, aheadMs = 120_000, client = null, itag = 0, resolveMs = -1, askMs = 0, checkMs = 0),
        withHistory = false) { a ->
        StreamDetailsSheet.show(a.supportFragmentManager, 0xFFF39A4A.toInt())
    }

    /** Now Playing over the photo-like cover, from the song cache. */
    fun dusk() = open("stream-dusk", { seed(5, buffering = false, positionMs = 30_000) }, 5,
        opus.copy(phase = StreamPhase.SAVED, cachedBytes = 3_620_000, loadedToEnd = true))

    /** The mini player while a song is slow to start: the status over the artist. */
    fun miniBuffering() = open("stream-mini-buffering", { seed(1, buffering = true, positionMs = 0) }, 1,
        opus.copy(phase = StreamPhase.BUFFERING, throughputBps = 840_000, transferring = true, aheadMs = 220, startAtMs = 500, startsInMs = 1_400),
        collapsed = true)
}
