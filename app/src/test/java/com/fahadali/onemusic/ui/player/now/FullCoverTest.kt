package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.AudioManager
import android.os.Bundle
import android.view.View
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.QueueScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.util.Random
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The full cover on the real player: playing and paused, swiped, with the lyrics in its place, and on its way up from the mini player. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class FullCoverTest {
    private fun sea(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = Random(4)
        p.shader = LinearGradient(0f, 0f, 0f, s, intArrayOf(0xFF16264A.toInt(), 0xFF3B4C7E.toInt(), 0xFFC98A86.toInt(), 0xFF1C3A5C.toInt(), 0xFF071426.toInt()), floatArrayOf(0f, .28f, .46f, .5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s, p); p.shader = null
        repeat(140) { p.color = Color.argb(60 + r.nextInt(150), 255, 255, 255); c.drawCircle(r.nextFloat() * s, r.nextFloat() * s * .3f, 1f + r.nextFloat() * 1.6f, p) }
        p.shader = RadialGradient(s * .68f, s * .34f, s * .3f, intArrayOf(0x88FFE2C0.toInt(), 0x00FFE2C0), null, Shader.TileMode.CLAMP); c.drawCircle(s * .68f, s * .34f, s * .3f, p); p.shader = null
        p.color = 0xFFFFEBD2.toInt(); c.drawCircle(s * .68f, s * .34f, s * .075f, p)
        repeat(900) { val d = r.nextFloat(); val y = s * (.495f + .5f * d * d); val near = Math.abs(1); val x = r.nextFloat() * s
            val lit = Math.abs(x - s * .68f) < s * (.05f + .12f * d); p.color = if (lit) Color.argb(50 + r.nextInt(110), 255, 214, 178) else Color.argb(20 + r.nextInt(45), 150, 190, 230)
            p.strokeWidth = 1f + 3f * d; val w = (8 + 60 * d) * (0.4f + r.nextFloat()); c.drawLine(x - w / 2, y, x + w / 2, y, p) }
        p.color = 0xFF0A1322.toInt(); val b = Path(); b.moveTo(s * .2f, s * .60f); b.lineTo(s * .44f, s * .60f); b.quadTo(s * .41f, s * .645f, s * .37f, s * .645f); b.lineTo(s * .25f, s * .645f); b.quadTo(s * .215f, s * .64f, s * .2f, s * .60f); c.drawPath(b, p)
        p.color = 0xFFF3DCC8.toInt(); val m = Path(); m.moveTo(s * .32f, s * .36f); m.lineTo(s * .32f, s * .588f); m.lineTo(s * .225f, s * .588f); m.close(); c.drawPath(m, p)
        p.color = 0xFFD9A79A.toInt(); val m2 = Path(); m2.moveTo(s * .33f, s * .40f); m2.lineTo(s * .33f, s * .588f); m2.lineTo(s * .41f, s * .588f); m2.close(); c.drawPath(m2, p)
    }
    private fun day(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = Random(9)
        p.shader = LinearGradient(0f, 0f, 0f, s, intArrayOf(0xFFFFF3D6.toInt(), 0xFFFFD9A8.toInt(), 0xFFFFB59A.toInt()), null, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, s, s, p); p.shader = null
        p.color = 0xFFFF7A59.toInt(); c.drawCircle(s * .5f, s * .42f, s * .2f, p)
        for ((i, col) in intArrayOf(0xFFF2A7A0.toInt(), 0xFFE58B9B.toInt(), 0xFFB86F9A.toInt(), 0xFF7C5A94.toInt()).withIndex()) {
            val path = Path(); val y = s * (.56f + i * .1f); path.moveTo(0f, s); path.lineTo(0f, y + s * .05f); var x = 0f
            while (x < s) { val w = s * (.18f + r.nextFloat() * .14f); path.quadTo(x + w / 2, y - s * (.03f + r.nextFloat() * .08f), x + w, y + s * .05f * r.nextFloat()); x += w }
            path.lineTo(s, s); path.close(); p.color = col; c.drawPath(path, p) }
    }


    private fun cover(number: Int, draw: (Canvas, Float) -> Unit) {
        val cover = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
        draw(Canvas(cover), 1080f)
        File(Screens.app().cacheDir, "test-covers").apply { mkdirs() }.resolve("cover-$number.png").outputStream().use { cover.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun launch(bright: Boolean = false, playing: Boolean = true, set: () -> Unit = {}, player: (() -> Unit)? = null, test: (MainActivity) -> Unit) {
        Screens.prepare()
        val app = Screens.app()
        val audio = app.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 2 / 3, 0)
        cover(1, if (bright) ::day else ::sea)
        cover(2, if (bright) ::sea else ::day)
        app.graph.settings[Keys.PLAYER_FULL_COVER] = true
        set()
        LibraryScreens.seedSongs()
        val songs = LibraryScreens.songs().map { it.copy(playbackSource = "Tracks") }.toMutableList()
        // The one before has a cover of its own, the one after has none.
        songs[0] = songs[0].copy(thumbnailUrl = songs[1].thumbnailUrl!!.replace("cover-1.", "cover-2."))
        if (player != null) player() else LibraryScreens.usePlayer(LibraryScreens.StillPlayer(songs.map { it.toMediaItem() }, 1, playing, buffering = false, positionMs = 74_000, durationMs = 212_000, shuffle = false, repeatMode = 0))
        ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                a.selectTab(MainTab.TRACKS)
                Screens.settleUntil { app.graph.playbackClient.snapshot.value.connected && !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                Screens.settle(1200)
                test(a)
            }
        }
    }

    private fun open(a: MainActivity): PlayerPageLayout {
        a.panel.expand(animate = false)
        Screens.settle(900)
        return a.findViewById(R.id.np_column)
    }

    private fun shot(a: MainActivity, name: String) {
        if (System.getProperty("screens.out") != null) Screens.shot(a, "full-cover-$name")
    }

    /** The window as it is in this very frame: nothing goes on for it. */
    private fun now(a: MainActivity, name: String) {
        val out = System.getProperty("screens.out") ?: return
        val view = a.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File(out, "full-cover-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun MainActivity.part(id: Int) = panel.sheet.findViewById<View>(id)

    private fun look(name: String, bright: Boolean = false, queue: Boolean = true, set: () -> Unit = {}) = launch(bright, set = set) { a ->
        val page = open(a)
        if (!queue && page.large) {
            a.part(R.id.np_queue).performClick()
            Screens.settle(700)
        }
        assertEquals(1f, page.places!!.full, 0f)
        shot(a, name)
    }

    private fun fewer() {
        val s = Screens.app().graph.settings
        s[Keys.PLAYER_VOLUME] = false
        s[Keys.PLAYER_MODES] = false
        s[Keys.PLAYER_SHORTCUTS] = listOf("lyrics", "favourite", "output", "queue")
        s[Keys.PLAYER_ORDER] = listOf("title", "progress", "info", "playback", "actions", "volume")
    }

    @Test fun onAPhone() = look("phone")
    @Test fun onAPhoneWithFewerButtons() = look("phone-fewer", set = ::fewer)
    @Test fun brightOnAPhone() = look("phone-bright", bright = true)
    @Test @Config(qualifiers = Screens.UNFOLDED) fun unfolded() = look("unfolded", queue = false)
    @Test @Config(qualifiers = Screens.UNFOLDED) fun brightUnfolded() = look("unfolded-bright", bright = true, queue = false)
    @Test @Config(qualifiers = Screens.UNFOLDED) fun unfoldedWithTheQueue() = look("unfolded-queue")
    @Test @Config(qualifiers = "w701dp-h841dp-port-420dpi") fun unfoldedUpright() = look("unfolded-upright", queue = false)
    @Test @Config(qualifiers = "w960dp-h411dp-land-420dpi") fun aPhoneHeldSideways() = look("sideways")
    @Test @Config(qualifiers = "ar-rXB-ldrtl-w411dp-h960dp-port-420dpi") fun fromRightToLeft() = look("rtl")

    @Test
    fun pausedItKeepsStill() = launch(playing = false) { a ->
        val page = open(a)
        assertEquals(1f, a.part(R.id.np_art_box).scaleX, 0f)
        assertEquals(0f, a.part(R.id.np_art_box).translationY, 0.5f)
        assertEquals(0f, a.part(R.id.np_info).translationY, 0.5f)
        assertEquals(1f, page.places!!.full, 0f)
        shot(a, "paused")
    }

    @Test
    fun aSwipeBringsTheOtherOneInUnderTheSameFade() = launch { a ->
        val page = open(a)
        val box = a.part(R.id.np_art_box)
        val side = a.part(R.id.np_art_side)
        for ((way, name) in listOf(0.45f to "swipe-back", -0.45f to "swipe-no-cover")) {
            assertTrue(a.panel.page.onSwipeStart())
            a.panel.page.onSwipe(page.width * way)
            Screens.settle(600)
            assertEquals(View.VISIBLE, side.visibility)
            assertEquals("the icons have their veil", 1f, a.panel.page.artArea.swiped, 0f)
            assertEquals("one ends where the other begins", box.width.toFloat(), kotlin.math.abs(box.x - side.x), 1f)
            shot(a, name)
            a.panel.page.onSwipeEnd(0f, 0f, cancelled = true)
            Screens.settle(300)
            assertEquals(0f, box.translationX, 0.5f)
            assertEquals(0f, a.panel.page.artArea.swiped, 0f)
        }
    }

    @Test
    fun theLyricsPutItInItsCornerAndTheHeartGoesAlong() = launch { a ->
        val page = open(a)
        a.part(R.id.np_lyrics).performClick()
        Screens.settle(900)
        val places = page.places!!
        val box = a.part(R.id.np_art_box)
        assertEquals(places.corner!!.width, box.width * box.scaleX, 1f)
        val heart = a.part(R.id.np_favourite)
        assertEquals("level with the song's name", places.head.centerY, heart.y + heart.height / 2f, 1.5f)
        assertEquals(1f, heart.alpha, 0f)
        shot(a, "lyrics")
    }

    /** A video has the usual place, whole, and the song's side brings the full cover back. */
    @Test
    fun aMusicVideoHasTheUsualPlace() {
        lateinit var service: SessionLink.Listener
        val client = {
            val player = QueueScreens.LivePlayer(LibraryScreens.songs(), 1)
            Screens.app().graph.playbackClient = PlaybackClient(
                SessionConnector { listener ->
                    service = listener
                    Futures.immediateFuture(object : SessionLink {
                        override val player: Player = player
                        override val sessionExtras = Bundle()
                        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> = Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                        override fun release() = Unit
                    })
                },
                MainScope(),
            )
        }
        fun offer(video: Boolean) {
            val id = LibraryScreens.songs()[1].videoId
            service.onCommand(SessionCommands.VIDEO_OFFER, VideoOffer(id, true, if (video) VideoMode.VIDEO else VideoMode.SONG, drawn = video, width = 1920, height = 1080).toBundle())
            Screens.settle(900)
        }
        launch(player = client) { a ->
            val page = open(a)
            offer(video = true)
            assertEquals(0f, page.places!!.full, 0f)
            val box = a.part(R.id.np_art_box)
            assertTrue("all of it is on the page", box.x >= 0f && box.x + box.width <= page.width)
            shot(a, "video")
            offer(video = false)
            assertEquals(1f, page.places!!.full, 0f)
            shot(a, "video-back")
        }
    }

    @Test
    fun theVeilIsOnlyAsDeepAsTheIconsNeed() {
        fun veil(cover: Int, icons: Int) = CoverArea.veilFor(IntArray(100) { cover }, 10, icons)
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF101014.toInt()
        assertEquals("none on a dark cover", 0, veil(0xFF16264A.toInt(), white) ushr 24)
        assertEquals("nor under dark icons on a light one", 0, veil(0xFFFFF3D6.toInt(), black) ushr 24)
        for ((cover, icons) in listOf(0xFFFFEDCB.toInt() to white, 0xFF16264A.toInt() to black)) {
            val v = veil(cover, icons)
            val seen = ArtworkTint.blend(cover, v or 0xFF000000.toInt(), (v ushr 24) / 255f) or 0xFF000000.toInt()
            assertTrue(ArtworkTint.contrast(icons, seen) >= 2.9)
            val swiped = ArtworkTint.blend(cover, v or 0xFF000000.toInt(), CoverArea.SWIPE_VEIL) or 0xFF000000.toInt()
            assertTrue("$swiped", ArtworkTint.contrast(icons, swiped) >= 3.0)
        }
    }

    /** Held on its way up: whole in the mini player's small cover, and melting more the further it is. */
    @Test
    fun itGrowsOutOfTheMiniPlayersCover() = launch { a ->
        val pull = a.findViewById<MiniPlayerView>(R.id.mini_player).gestures.pull!!
        val sheet = a.panel.sheet
        val area = a.panel.page.artArea
        var last = 0f
        // Each a little further than the last.
        for ((i, way) in listOf(0.12f, 0.36f, 0.1f, 0.14f).withIndex()) {
            pull.drag(-sheet.height * 0.85f * way)
            Screens.stepFrames(1)
            now(a, "opening-${i + 1}")
            if (i == 0) assertEquals("whole", 0f, area.open, 0f) else assertTrue("more of it", area.open > last && area.open < 1f)
            last = area.open
        }
        pull.release(6000f * -1)
        Screens.settle(500)
        assertEquals(1f, area.open, 0f)
        assertEquals(1f, area.scaleX, 0f)
    }
}
