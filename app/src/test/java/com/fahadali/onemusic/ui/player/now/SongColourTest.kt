package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import android.os.Looper
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.BarTint
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.shell.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The song's colour in the real window: the mini player's pill takes it from Now Playing's frost and follows the song and the
 * setting; the sheet hands the pill back in the frame it folds, already in its colour and with its glass set up again (nothing of
 * the frost left over); and the living frost drifts only while the sheet is fully up and the screen started, with the phone's
 * animations on.
 *
 * Robolectric has no Samsung blur, so the pill's colour here is the solid one (the fallback).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SongColourTest {

    /** A player that only reports, whose current song a test can change. */
    private class SwitchPlayer(private val items: List<MediaItem>, var index: Int) : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(items.map { MediaItemData.Builder(it.mediaId).setMediaItem(it).setDurationUs(212_000_000).build() })
            .setCurrentMediaItemIndex(index)
            .setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(Player.STATE_READY)
            .setContentPositionMs(74_000)
            .build()

        fun goTo(i: Int) {
            index = i
            invalidateState()
        }

        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()
        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
    }

    private lateinit var player: SwitchPlayer

    private fun launch(animations: Boolean = false, test: (ActivityScenario<MainActivity>, MainActivity) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs()
        player = SwitchPlayer(LibraryScreens.songs().map { it.toMediaItem() }, 1)
        LibraryScreens.usePlayer(player)
        if (animations) animationScale(1f)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            lateinit var activity: MainActivity
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settleUntil { !a.mini().state.idle && a.panel.page.frostShown?.seed != null && a.mini().palette != null }
                Screens.settle(300)
                activity = a
            }
            // Robolectric runs the activity on this thread: the test drives it directly, and can move the scenario's state.
            test(sc, activity)
        }
    }

    private fun animationScale(scale: Float) {
        android.provider.Settings.Global.putFloat(Screens.app().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    private fun MainActivity.mini() = findViewById<MiniPlayerView>(R.id.mini_player)

    /** The bar's palette for the frost Now Playing shows now, as the main screen works it out. */
    private fun MainActivity.expected(): BarTint.Palette? {
        val text = ThemeColors.textPrimary(this)
        return BarTint.of(panel.page.frostShown!!, CanvasBlur.night(this), text, text)
    }

    @Test
    fun nowBarFollowsTheStyleAndColourSettingsIndependently() = checkNowBar()

    @Test
    @Config(qualifiers = "w411dp-h960dp-port-night-420dpi")
    fun nowBarOnCoverScreen() = checkNowBar()

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun nowBarUnfolded() = checkNowBar()

    private fun checkNowBar() = launch { _, a ->
        val bar = a.mini()
        val settings = a.graph.settings
        assertFalse(bar.nowBar)
        settings[Keys.MINI_NOW_BAR] = true
        Screens.settle(500)
        assertTrue(bar.nowBar)
        val wave = bar.findViewById<com.fahadali.onemusic.ui.player.NowBarWave>(R.id.mini_wave)
        assertEquals(a.expected()?.accent, wave.accent)
        assertTrue(wave.isShown)
        assertEquals(bar.height, wave.height)
        assertEquals(bar.findViewById<View>(R.id.mini_row).height, bar.height)
        assertEquals(a.resources.getDimensionPixelSize(R.dimen.mini_player_height), bar.height)
        assertEquals(a.resources.getDimensionPixelSize(R.dimen.now_bar_max_width), bar.width)
        if (System.getProperty("screens.out") != null) Screens.shot(a, "mini-now-bar")
        for (id in listOf(R.id.mini_previous, R.id.mini_play, R.id.mini_next)) {
            val button = bar.findViewById<View>(id)
            button.isPressed = true
            Screens.settle(180)
            // The background gets its bounds on first draw, even when screenshots are disabled.
            button.drawToBitmap().recycle()
            val disc = (button.background as android.graphics.drawable.LayerDrawable).getDrawable(0).bounds
            assertTrue(disc.width() > 0 && disc.width() < button.width)
            assertEquals(disc.width(), disc.height())
            assertEquals(button.width / 2f, disc.exactCenterX(), 1f)
            assertEquals(button.height / 2f, disc.exactCenterY(), 1f)
            if (id == R.id.mini_play && System.getProperty("screens.out") != null) Screens.shot(a, "mini-now-bar-pressed")
            button.isPressed = false
        }
        settings[Keys.BAR_MATCHES_SONG] = false
        Screens.settle(500)
        assertNull(bar.palette)
        assertNull(wave.accent)
        assertTrue(bar.nowBar)
        if (System.getProperty("screens.out") != null) Screens.shot(a, "mini-now-bar-neutral")
        settings[Keys.MINI_NOW_BAR] = false
        Screens.settle(300)
        assertFalse(bar.nowBar)
        assertFalse(wave.isShown)
        assertNull(bar.palette)
    }

    @Test
    fun thePillTakesTheSongsColourAndFollowsTheSongAndTheSetting() = launch { _, a ->
        val first = a.expected()
        assertNotNull(first)
        assertEquals(first, a.mini().palette)
        assertEquals("solid without the blur", first!!.fill, a.mini().tint.color)
        assertTrue("the pill is drawn in it", a.mini().background === a.mini().tint)

        player.goTo(0)
        Screens.settleUntil { a.panel.page.frostShown?.seed != null && a.mini().palette != first }
        Screens.settle(500)
        val second = a.expected()
        assertNotNull(second)
        assertNotEquals("another cover, another colour", first.fill, second!!.fill)
        assertEquals(second, a.mini().palette)
        assertEquals(second.fill, a.mini().tint.color)

        a.graph.settings[Keys.BAR_MATCHES_SONG] = false
        Screens.settle(500)
        assertNull("off: the neutral glass", a.mini().palette)
        assertEquals(0, a.mini().tint.color ushr 24)

        a.graph.settings[Keys.BAR_MATCHES_SONG] = true
        Screens.settle(500)
        assertEquals(second, a.mini().palette)

        // A song without a cover: neutral again.
        player.goTo(2)
        Screens.settleUntil { a.panel.page.frostShown?.seed == null }
        Screens.settle(500)
        assertNull(a.mini().palette)
        assertEquals(0, a.mini().tint.color ushr 24)
    }

    /**
     * Frame by frame with the phone's animations on: while the sheet is over the pill its glass is left alone, and in the frame the
     * sheet folds back the pill is already in its own colour, the sheet and its frost are gone, and the glass is set up again.
     */
    @Test
    fun theSheetHandsThePillBackInItsOwnColourInTheFrameItFolds() = launch(animations = true) { _, a ->
        val glass = a.floatingGlass
        val target = a.mini().tint.color
        assertEquals(a.expected()!!.fill, target)

        a.panel.expand()
        assertTrue("covered from the open's first frame", glass.covered)
        var frames = 0
        while (!a.panel.motion.expanded && frames < 120) {
            Screens.stepFrames(1)
            frames++
        }
        assertTrue(a.panel.motion.expanded)
        assertTrue(glass.covered)

        var folded: String? = null
        a.panel.onFolded = {
            folded = "sheet=${a.panel.sheet.visibility} covered=${glass.covered} refreshing=${glass.refreshing} " +
                "tint=${Integer.toHexString(a.mini().tint.color)} animating=${a.mini().tint.animating} lent=${a.mini().lent}"
        }
        a.panel.collapse()
        frames = 0
        while (!a.panel.motion.collapsed && frames < 120) {
            // All the way down the pill under the sheet is in its own colour: what shows as the frost fades is the bar at rest.
            assertEquals(target, a.mini().tint.color)
            Screens.stepFrames(1)
            frames++
        }
        assertEquals(
            "sheet=${View.INVISIBLE} covered=false refreshing=true tint=${Integer.toHexString(target)} animating=false lent=false",
            folded,
        )
    }

    @Test
    fun theFrostLivesOnlyWhileTheSheetIsUpOnScreenAndAnimationsAreOn() = launch(animations = true) { sc, a ->
        val backdrop = a.panel.page.backdrop
        assertTrue("the cover gives blobs", backdrop.livingShown)
        assertFalse("folded: still", backdrop.livingRunning)

        a.panel.expand()
        assertTrue("it moves", a.panel.motion.moving)
        assertFalse("moving: still", backdrop.livingRunning)
        Screens.settle(1200)
        assertTrue(a.panel.motion.expanded)
        assertTrue("fully up: drifting", backdrop.livingRunning)

        a.panel.collapse()
        assertTrue(a.panel.motion.moving)
        assertFalse("on its way down: still", backdrop.livingRunning)
        Screens.settle(1200)
        assertTrue(a.panel.motion.collapsed)
        assertFalse("folded: still", backdrop.livingRunning)

        a.panel.expand(animate = false)
        Screens.settle(100)
        assertTrue(backdrop.livingRunning)
        sc.moveToState(Lifecycle.State.CREATED)
        assertFalse("screen stopped: still", backdrop.livingRunning)
        sc.moveToState(Lifecycle.State.RESUMED)
        Screens.settle(100)
        assertTrue("back: drifting again", backdrop.livingRunning)

        // The phone's animations off: a still picture, blobs and all.
        animationScale(0f)
        Screens.settle(100)
        assertFalse(backdrop.livingRunning)
        assertTrue(backdrop.livingShown)
        animationScale(1f)

        // The setting off: no blobs at all.
        a.graph.settings[Keys.MOVING_BACKGROUND] = false
        Screens.settle(100)
        assertFalse(backdrop.livingShown)
        assertFalse(backdrop.livingRunning)
    }
}
