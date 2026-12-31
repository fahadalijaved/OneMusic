package com.fahadali.onemusic.ui.shell

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The playback notification's tap ([MainActivity.EXTRA_OPEN_PLAYER]): the main screen opens Now Playing (its panel, in the same window)
 * once, when a song is loaded. No other screen is started for it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class OpenPlayerExtraTest {

    private fun launch(extra: Boolean, nowPlaying: Int?, test: (MainActivity) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = nowPlaying)
        val intent = Intent(Screens.app(), MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PLAYER, extra)
        ActivityScenario.launch<MainActivity>(intent).use { sc -> sc.onActivity { a -> test(a) } }
    }

    /** What the system does for a new intent to a screen on top (onNewIntent is not reachable from here). */
    private fun MainActivity.deliver(intent: Intent) {
        android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }.invoke(this, intent)
    }

    private fun MainActivity.startedNames(): List<String> {
        val names = ArrayList<String>()
        while (true) names += shadowOf(this).nextStartedActivity?.component?.className ?: break
        return names
    }

    @Test
    fun theNotificationsTapOpensNowPlaying() = launch(extra = true, nowPlaying = 1) { a ->
        Screens.settle(1500)
        assertTrue(a.panel.isOpen)
        assertEquals(emptyList<String>(), a.startedNames())
        // Used once: closed, a new intent without the extra opens nothing more.
        a.panel.collapse(animate = false)
        a.deliver(Intent(a, MainActivity::class.java))
        Screens.settle(500)
        assertFalse(a.panel.isOpen)
    }

    @Test
    fun aNewIntentWithTheExtraOpensItOverARunningScreen() = launch(extra = false, nowPlaying = 1) { a ->
        Screens.settle(1500)
        assertFalse(a.panel.isOpen)
        a.deliver(Intent(a, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true))
        Screens.settle(500)
        assertTrue(a.panel.isOpen)
        assertEquals(emptyList<String>(), a.startedNames())
    }

    @Test
    fun withNothingLoadedNothingOpens() = launch(extra = true, nowPlaying = null) { a ->
        Screens.settle(1500)
        assertFalse(a.panel.isOpen)
        assertNull(shadowOf(a).nextStartedActivity)
    }
}
