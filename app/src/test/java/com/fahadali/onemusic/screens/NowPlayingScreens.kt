package com.fahadali.onemusic.screens

import android.content.Intent
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import android.view.View
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastDevice
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.party.FakeSession
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.now.PlaySpeedSheet
import androidx.lifecycle.ViewModelProvider
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.ui.player.lyrics.FakeLyrics
import com.fahadali.onemusic.ui.player.lyrics.LyricsHost
import com.fahadali.onemusic.ui.player.lyrics.LyricsOffsetSheet
import com.fahadali.onemusic.ui.player.lyrics.LyricsSourceSheet
import com.fahadali.onemusic.ui.player.lyrics.LyricsViewModel
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder

/**
 * Now Playing on a still player, opened in the main screen's window: a song with a cover (the page takes its tint), paused (the
 * cover shrinks back), one without a cover (the theme's own page), and the play speed and output sheets over it.
 *
 * The sheet itself between the mini player and the full screen: folded (the Tracks tab with the mini player), open, and held by a
 * finger part of the way up (sheet-*).
 */
object NowPlayingScreens {

    /** The made-up songs, queued from the Tracks tab; [index] is current. */
    private fun seed(index: Int, playing: Boolean = true, shuffle: Boolean = false, repeat: Int = Player.REPEAT_MODE_OFF) {
        LibraryScreens.seedSongs()
        val songs = LibraryScreens.songs().map { it.copy(playbackSource = "Tracks") }
        LibraryScreens.usePlayer(
            LibraryScreens.StillPlayer(songs.map { it.toMediaItem() }, index, playing, buffering = false, positionMs = 74_000, durationMs = 212_000, shuffle = shuffle, repeatMode = repeat),
        )
    }

    /** The main screen on the Tracks tab with [seed]'s song; [pose] puts Now Playing where the picture wants it. */
    private fun open(name: String, seed: () -> Unit, song: Int = 1, pose: (MainActivity) -> Unit = { it.panel.expand(animate = false) }, after: (MainActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                a.selectTab(MainTab.TRACKS)
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected && !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                Screens.settle(1500)
                pose(a)
                Screens.settle(300)
                after(a)
                Screens.settle(800)
                val texts = Screens.texts(a.window.decorView)
                println("SCREENS $name: progress=${a.panel.motion.progress} $texts")
                assertTrue("$name shows the song: $texts", texts.any { it == LibraryScreens.songs()[song].title })
                Screens.shot(a, name)
            }
        }
    }

    fun playing() = open("now-playing", { seed(1, shuffle = true, repeat = Player.REPEAT_MODE_ALL) })

    /** The seek bar dragged with the finger lifted well above it: the bubble says how slowly it seeks, the time stands over the finger. */
    fun seekingSlowly() = open("now-playing-seek-slow", { seed(1) }) { a -> dragSeek(a, liftDp = 90f) }

    /** Held on the bar for a while: how to go slower. */
    fun seekingHint() = open("now-playing-seek-hint", { seed(1) }) { a ->
        dragSeek(a, liftDp = 0f)
        Screens.settle(1_200)
    }

    private fun dragSeek(a: MainActivity, liftDp: Float) {
        val seek = a.findViewById<android.view.View>(R.id.np_seek)
        val down = android.os.SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float, y: Float) {
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
            seek.dispatchTouchEvent(event)
            event.recycle()
        }
        val middle = seek.height / 2f
        touch(android.view.MotionEvent.ACTION_DOWN, seek.width * 0.35f, middle)
        touch(android.view.MotionEvent.ACTION_MOVE, seek.width * 0.45f, middle)
        if (liftDp > 0f) {
            val up = -liftDp * a.resources.displayMetrics.density
            touch(android.view.MotionEvent.ACTION_MOVE, seek.width * 0.45f, up)
            touch(android.view.MotionEvent.ACTION_MOVE, seek.width * 0.65f, up)
        }
    }

    /** Playing with animations on: the seek bar's wave is up. */
    fun wave() = open("now-playing-wave", { seed(1) }) { a ->
        runCatching { android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, 1f) }
        val seek = a.findViewById<com.fahadali.onemusic.ui.player.now.WaveSeekBar>(R.id.np_seek)
        seek.running = false
        seek.running = true
        Screens.settle(900)
    }

    /** Where the music plays: this phone, and earbuds connected and playing. */
    fun output() = open("now-playing-output", { seed(1) }) { a ->
        connectBuds("Sam's Buds4 Pro")
        com.fahadali.onemusic.ui.player.now.OutputSheet.show(a)
    }

    /** The TVs and speakers on the same Wi-Fi among them: found, being connected to, and playing. */
    fun outputFound() = open("now-playing-output-found", { seed(1); tvs(CastState.Phone, listOf(TV, SPEAKER, LONG)) }) { a ->
        connectBuds()
        com.fahadali.onemusic.ui.player.now.OutputSheet.show(a)
    }
    fun outputSearching() = open("now-playing-output-searching", { seed(1); tvs(CastState.Phone, emptyList()) }) { a ->
        connectBuds()
        com.fahadali.onemusic.ui.player.now.OutputSheet.show(a)
    }
    fun outputNoneFound() = open("now-playing-output-none-found", { seed(1); tvs(CastState.Phone, emptyList()) }) { a ->
        connectBuds()
        com.fahadali.onemusic.ui.player.now.OutputSheet.show(a)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6))
    }
    fun outputConnecting() = open("now-playing-output-connecting", { seed(1); tvs(CastState.Connecting(TV)) }) { a ->
        connectBuds()
        com.fahadali.onemusic.ui.player.now.OutputSheet.show(a)
    }
    fun outputTv() = open("now-playing-output-tv", { seed(1); tvs(CastState.There(TV, waiting = false)) }) { a ->
        connectBuds()
        com.fahadali.onemusic.ui.player.now.OutputSheet.show(a)
    }

    /** On a TV: which one, under the times, and on the output button. */
    fun onTv() = open("now-playing-on-tv", { seed(1); tvs(CastState.There(TV, waiting = false)) })
    fun waitingForTv() = open("now-playing-waiting-for-tv", { seed(1); tvs(CastState.There(LONG, waiting = true)) })
    fun connectingToTv() = open("now-playing-connecting-to-tv", { seed(1); tvs(CastState.Connecting(TV)) })

    fun tvs(state: CastState, found: List<CastDevice> = listOf(TV, SPEAKER)) {
        Screens.app().graph.cast = CastSession { flowOf(found) }.apply {
            show(state)
            if (state is CastState.There) showVolume(0.4f)
        }
    }

    val TV = CastDevice("tv", "Living room TV", java.net.InetAddress.getLoopbackAddress(), 8009, tv = true)
    private val LONG = CastDevice("long", "The Frame 65 in the upstairs living room", java.net.InetAddress.getLoopbackAddress(), 8009, tv = true)
    private val SPEAKER = CastDevice("speaker", "Kitchen speaker", java.net.InetAddress.getLoopbackAddress(), 8009, tv = false)

    private fun connectBuds(name: String = "Galaxy Buds4 Pro") {
        val audio = shadowOf(Screens.app().getSystemService(android.media.AudioManager::class.java))
        fun device(type: Int, name: String) = AudioDeviceInfoBuilder.newBuilder().setType(type).build().also {
            val port = org.robolectric.util.ReflectionHelpers.getField<Any>(it, "mPort")
            org.robolectric.util.ReflectionHelpers.setField(port, "mName", name)
        }
        audio.setOutputDevices(
            listOf(device(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone"), device(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name)),
        )
    }

    /** The player's More options. */
    fun menu() = open("now-playing-menu", { seed(1) }) { a -> a.findViewById<View>(R.id.np_more).performClick() }

    /** Listening together: who else listens, by Close; Repeat rests, and the menu says how many there are. */
    fun together() = open("now-playing-together", { seed(1); inSession() })
    fun togetherMenu() = open("now-playing-together-menu", { seed(1); inSession() }) { a -> a.findViewById<View>(R.id.np_more).performClick() }

    private fun inSession() {
        FakeSession.of("Sara", "Omar", "Lina")
    }

    fun paused() = open("now-playing-paused", { seed(1, playing = false) })

    fun noCover() = open("now-playing-no-cover", { seed(2) }, song = 2)

    fun playSpeed() = open("now-playing-speed", { seed(1) }) { a ->
        a.graph.settings[com.fahadali.onemusic.engine.settings.Keys.PLAY_SPEED] = 1.5f
        PlaySpeedSheet().show(a.supportFragmentManager, PlaySpeedSheet.TAG)
    }

    /** Folded into the mini player: the main screen as it is with a song playing. */
    fun sheetCollapsed() = open("sheet-collapsed", { seed(1) }, pose = { a -> assertTrue(a.panel.motion.collapsed) })

    /** Open, at rest. */
    fun sheetExpanded() = open("sheet-expanded", { seed(1) })

    /** Folded, the mini player in the colour of song [song]'s cover (Mini player matches the song). */
    fun barTinted(song: Int) = open("bar-tint-song$song", { seed(song) }, song = song, pose = { a -> assertTrue(a.panel.motion.collapsed) })

    /** Open, the living frost held where it is [seconds] along its paths (a still picture of the moving background). */
    fun living(seconds: Int) = open("now-playing-living-${seconds}s", { seed(1) }) { a ->
        a.panel.page.backdrop.livingAt(seconds.toDouble())
    }

        /** Pulled up on the mini player by a finger that holds it [fraction] of the way. */
    fun sheetHeld(fraction: Float = 0.4f) = open("sheet-${(fraction * 100).toInt()}", { seed(1) }, pose = { a ->
        val mini = a.findViewById<MiniPlayerView>(R.id.mini_player)
        val m = IntArray(2).also { mini.getLocationInWindow(it) }
        val s = IntArray(2).also { a.panel.sheet.getLocationInWindow(it) }
        val status = androidx.core.view.ViewCompat.getRootWindowInsets(a.panel.sheet)!!
            .getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top
        mini.gestures.pull!!.drag(-(m[1] - s[1] - status - a.panel.page.barHeight) * fraction)
        assertEquals(fraction, a.panel.motion.way, 0.01f)
    })

    // Lyrics in the real page: made-up lines from a fake source (no network), the song paused at 74 s (a playing song's lyrics ask
    // for every frame, and the picture would never hold still).

    /** The queue in the cover's place. */
    fun queueShown() = open("now-playing-queue", { seed(1) }) { a ->
        a.findViewById<View>(R.id.np_queue).performClick()
        Screens.settle(800)
    }

    private fun withLyrics(seed: () -> Unit): () -> Unit = {
        seed()
        FakeLyrics(Screens.app().graph).install().answers[LyricsSource.LRCLIB] = LyricsHost.madeUpLines(count = 28, everyMs = 4_000L)
    }

    private fun lyricsOn(a: MainActivity) {
        a.panel.page.lyrics.toggle()
        Screens.settleUntil(5_000) { a.panel.page.lyrics.view?.list?.childCount ?: 0 > 0 }
        Screens.settle(600)
    }

    /** Lyrics in the cover's place, cut at the controls. */
    fun lyricsSynced() = open("now-playing-lyrics", withLyrics { seed(1, playing = false) }) { a -> lyricsOn(a) }

    /** Reading on: the controls slid away, the lyrics fill the page. */
    fun lyricsFull() = open("now-playing-lyrics-full", withLyrics { seed(1, playing = false) }) { a ->
        lyricsOn(a)
        a.panel.page.lyrics.view!!.listener!!.onControlsWanted(false)
        Screens.settle(600)
    }

    /** Lyrics timing over the lyrics, this song 0.3 s later. */
    fun lyricsOffsetSheet() = open("lyrics-offset-sheet", withLyrics { seed(1, playing = false) }) { a ->
        lyricsOn(a)
        ViewModelProvider(a, LyricsViewModel.Factory)[LyricsViewModel::class.java].setSongOffset(300)
        LyricsOffsetSheet().show(a.supportFragmentManager, LyricsOffsetSheet.TAG)
    }

    /** Lyrics source over the lyrics: Automatic chosen, how each source fared. */
    fun lyricsSourceSheet() = open("lyrics-source-sheet", withLyrics { seed(1, playing = false) }) { a ->
        lyricsOn(a)
        LyricsSourceSheet().show(a.supportFragmentManager, LyricsSourceSheet.TAG)
    }

    /** Lyrics on while the search is still going: the spinner and "Finding lyrics" in the cover's place. */
    fun lyricsLoading() = open("now-playing-lyrics-loading", withLyrics { seed(1, playing = false) }) { a ->
        lyricsOn(a)
        a.panel.page.lyrics.view!!.show(com.fahadali.onemusic.ui.player.lyrics.LyricsContent.Loading)
        Screens.settle(1_000)
    }

    /** Share lyrics over the lyrics: three picked lines as a Cover card, the looks and the name switch, the actions. */
    fun lyricsShareSheet() = open("lyrics-share-sheet", withLyrics { seed(1, playing = false) }) { a ->
        lyricsOn(a)
        val model = ViewModelProvider(a, LyricsViewModel.Factory)[LyricsViewModel::class.java]
        val lines = (model.ui.value.content as com.fahadali.onemusic.ui.player.lyrics.LyricsContent.Lines).lines
        val picker = com.fahadali.onemusic.share.LyricsPicker().apply { begin(); listOf(17, 18, 20).forEach { toggle(lines, it) } }
        val song = a.graph.playbackClient.snapshot.value.current!!
        model.shareRequest = picker.request(song, song.thumbnailUrl, lines, null, synced = true)
        com.fahadali.onemusic.share.LyricsShareSheet().show(a.supportFragmentManager, com.fahadali.onemusic.share.LyricsShareSheet.TAG)
        Screens.settleUntil(10_000) {
            (a.supportFragmentManager.findFragmentByTag(com.fahadali.onemusic.share.LyricsShareSheet.TAG) as? com.fahadali.onemusic.share.LyricsShareSheet)?.renders ?: 0 > 0
        }
    }

    /** Picking lines in the page: the controls make way for the pick bar, two lines picked. */
    fun lyricsPickInPage() = open("now-playing-lyrics-pick", withLyrics { seed(1, playing = false) }) { a ->
        lyricsOn(a)
        val lyrics = a.panel.page.lyrics
        lyrics.startPicking()
        lyrics.view!!.listener!!.onLinePicked(17)
        lyrics.view!!.listener!!.onLinePicked(18)
        Screens.settle(800)
        assertTrue(lyrics.picking)
    }
}
