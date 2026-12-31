package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Now Playing's volume bar on the media stream: it follows the volume keys (Android's broadcast) while the player is shown and not
 * after, a drag on it sets the stream (and claims the drag from the sheet), and TalkBack reads it as a range and moves it a step.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class NowPlayingVolumeTest {

    private fun launch(test: (MainActivity) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settleUntil { !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                Screens.settle(300)
                test(a)
            }
        }
    }

    @Test
    fun theVolumeBarFollowsTheVolumeKeysWhileShown() = launch { a ->
        val audio = a.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 4, 0)
        a.panel.expand()
        Screens.settle(300)
        val bar = a.findViewById<VolumeBarView>(R.id.np_volume)
        assertEquals(View.VISIBLE, bar.visibility)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), bar.max)
        assertEquals(4, bar.step)

        // The volume keys: Android changes the stream and says so.
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 9, 0)
        a.sendBroadcast(volumeChanged())
        Screens.settle(400)
        assertEquals(9, bar.step)
        assertEquals(VolumeSteps.fractionOf(9, bar.min, bar.max), bar.fraction, 1e-3f)

        // A drag to the bar's start sets the stream to its lowest step, with no panel of the system's.
        val at = IntArray(2).also { bar.getLocationInWindow(it) }
        val y = at[1] + bar.height / 2f
        val t0 = SystemClock.uptimeMillis()
        fun ev(action: Int, x: Float) = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, y, 0).also {
            a.window.decorView.dispatchTouchEvent(it)
            it.recycle()
        }
        ev(MotionEvent.ACTION_DOWN, at[0] + bar.width / 2f)
        ev(MotionEvent.ACTION_MOVE, at[0] + bar.width * 0.3f)
        ev(MotionEvent.ACTION_MOVE, at[0].toFloat())
        ev(MotionEvent.ACTION_UP, at[0].toFloat())
        Screens.settle(400)
        assertEquals(bar.min, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertEquals(bar.min, bar.step)
        assertTrue("the sheet stayed open: the bar claimed the drag", a.panel.motion.expanded)

        // Closed, the bar no longer follows.
        a.panel.collapse()
        Screens.settle(800)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 12, 0)
        a.sendBroadcast(volumeChanged())
        Screens.settle(300)
        assertNotEquals(12, bar.step)
    }

    @Test
    fun talkBackReadsAndMovesTheVolumeAsARange() = launch { a ->
        val audio = a.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 6, 0)
        a.panel.expand()
        Screens.settle(300)
        val bar = a.findViewById<VolumeBarView>(R.id.np_volume)
        val info = AccessibilityNodeInfo.obtain()
        bar.onInitializeAccessibilityNodeInfo(info)
        assertEquals("Volume", info.contentDescription.toString())
        assertEquals(6f, info.rangeInfo.current)
        assertEquals("android.widget.SeekBar", info.className.toString())
        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
        Screens.settle(300)
        assertEquals(7, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null))
        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null))
        Screens.settle(300)
        assertEquals(5, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertEquals(VolumeSteps.percent(5, bar.min, bar.max).toString() + "%", bar.stateDescription.toString())
    }

    private fun volumeChanged() = Intent(NowPlayingVolume.VOLUME_CHANGED)
        .setPackage(Screens.app().packageName)
        .putExtra(NowPlayingVolume.EXTRA_STREAM, AudioManager.STREAM_MUSIC)
}
