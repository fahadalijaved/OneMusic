package com.fahadali.onemusic.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.now.video.FullVideoActivity
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertTrue

/**
 * Now Playing on a music video: the Song / Video switch at the top with "Playing from" folded under it, on Song (the cover) and on
 * Video while the picture is on its way (the cover cropped to the picture's 16:9 box with a spinner on it, and the status line saying
 * so) and once it is there (black here: no frame is decoded). The offer and the status come as the service sends them.
 */
object VideoScreens {

    const val ID = "videoScreen"
    private const val TITLE = "Paper Lanterns (Official Video)"

    private fun cover(): File {
        val dir = File(Screens.app().cacheDir, "test-covers").apply { mkdirs() }
        val file = File(dir, "video-cover.png")
        if (file.exists()) return file
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), 0xFF233A6B.toInt(), 0xFFE08A3C.toInt(), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        paint.color = 0xFFFFD27A.toInt()
        canvas.drawCircle(size * 0.5f, size * 0.52f, size * 0.16f, paint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    private class Link(override val player: Player) : SessionLink {
        override val sessionExtras: Bundle = Bundle()
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        override fun release() = Unit
    }

    private var service: SessionLink.Listener? = null

    private fun seed() {
        LibraryScreens.seedSongs()
        val song = Song(
            videoId = ID, title = TITLE, artist = "Harbour Lights", thumbnailUrl = "file://${cover().absolutePath}",
            durationText = "4:05", isVideo = true, albumName = "Night Market", playbackSource = "Evening Mix",
        )
        val player = LibraryScreens.StillPlayer(listOf(song.toMediaItem()), 0, playing = true, buffering = false, positionMs = 74_000, durationMs = 245_000)
        Screens.app().graph.playbackClient = PlaybackClient(
            SessionConnector { listener ->
                service = listener
                Futures.immediateFuture(Link(player))
            },
            MainScope(),
        )
    }

    val status = StreamStatus(
        codecMime = "audio/opus", containerMime = "audio/webm", kbps = 160, sampleRateHz = 48_000, channels = 2,
        phase = StreamPhase.STREAMING, throughputBps = 1_240_000, transferring = true, aheadMs = 59_000, mediaId = ID,
    )

    /** The service says [offer]. */
    fun say(offer: VideoOffer, settleMs: Long) {
        service!!.onCommand(SessionCommands.VIDEO_OFFER, offer.toBundle())
        Screens.settle(settleMs)
    }

    private fun say(offer: VideoOffer) = say(offer, 1_000)

    /** The service says how the song's stream does. */
    fun say(stream: StreamStatus) {
        service!!.onCommand(SessionCommands.STREAM_STATUS, stream.toBundle())
        Screens.settle(1_000)
    }

    /** Now Playing open on the video, before any offer of its picture; [check] gets the way to say one, as the service does. */
    fun page(check: (MainActivity, (VideoOffer) -> Unit) -> Unit) {
        Screens.prepare()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected && !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                service!!.onCommand(SessionCommands.STREAM_STATUS, status.toBundle())
                a.panel.expand(animate = false)
                Screens.settle(1300)
                check(a, ::say)
            }
        }
    }

    private fun open(name: String, video: Boolean, drawn: Boolean = false) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                a.selectTab(MainTab.TRACKS)
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected && !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                val offer = VideoOffer(
                    mediaId = ID, available = true, mode = if (video) VideoMode.VIDEO else VideoMode.SONG,
                    drawn = drawn, width = if (drawn) 1280 else 0, height = if (drawn) 720 else 0,
                )
                service!!.onCommand(SessionCommands.VIDEO_OFFER, offer.toBundle())
                service!!.onCommand(
                    SessionCommands.STREAM_STATUS,
                    (if (drawn) status.copy(videoWidth = 1280, videoHeight = 720, videoCodecMime = "video/x-vnd.on2.vp9") else status).toBundle(),
                )
                Screens.settle(1500)
                a.panel.expand(animate = false)
                Screens.settle(1300)
                val texts = Screens.texts(a.window.decorView)
                println("SCREENS $name: $texts")
                assertTrue("$name shows the song: $texts", texts.any { it == TITLE })
                Screens.shot(a, name)
            }
        }
    }

    /** The switch on Song: the square cover, as before. */
    fun song() = open("video-switch-song", video = false)

    /** Just switched to Video: the cover in the picture's shape under a spinner, "Loading video…" under the seek bar. */
    fun waiting() = open("video-switch-waiting", video = true)

    /** The switch on Video: the box narrowed to the picture's shape, the status naming the picture's resolution. */
    fun video() = open("video-switch-video", video = true, drawn = true)

    /** Over the whole screen, the song playing and its picture late: said under the play button. */
    fun fullWaiting() {
        Screens.watchdog("video-full-waiting-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<FullVideoActivity>(Intent(Screens.app(), FullVideoActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected }
                say(VideoOffer(mediaId = ID, available = true, mode = VideoMode.VIDEO), 1_500)
                Screens.shot(a, "video-full-waiting")
            }
        }
    }
}
