package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.lyrics.FakeLyrics
import com.fahadali.onemusic.ui.player.lyrics.LyricsHost
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The phone folded or unfolded while lines are being picked to share: the same ones stay picked, and Cancel still ends it. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class LyricsPickFoldTest {

    private val MainActivity.lyrics get() = panel.page.lyrics

    @Test
    fun pickedLinesStayPicked() {
        Screens.watchdog("lyrics-pick-fold")
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1, playing = false)
        FakeLyrics(Screens.app().graph).install().answers[LyricsSource.LRCLIB] = LyricsHost.madeUpLines(count = 28, everyMs = 4_000L)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(600)
                a.panel.expand(animate = false)
                Screens.settle(300)
                a.lyrics.toggle()
                Screens.settleUntil(5_000) { (a.lyrics.view?.list?.childCount ?: 0) > 0 }
                a.lyrics.startPicking()
                for (line in listOf(17, 18)) a.lyrics.view!!.listener!!.onLinePicked(line)
                Screens.settle(300)
                assertEquals(setOf(17, 18), a.lyrics.view!!.frame.picks)
                assertTrue(a.lyrics.controlsHidden)
            }
            for (qualifiers in listOf(Screens.UNFOLDED, Screens.FOLD_COVER)) {
                RuntimeEnvironment.setQualifiers(qualifiers)
                scenario.recreate()
                scenario.onActivity { a ->
                    Screens.systemBars(a)
                    Screens.settle(800)
                    assertTrue("still picking", a.lyrics.picking && a.lyrics.view!!.isPicking)
                    assertEquals(setOf(17, 18), a.lyrics.view!!.frame.picks)
                }
            }
            scenario.onActivity { a ->
                assertTrue("the bar has the controls' place", a.lyrics.controlsHidden)
                a.lyrics.view!!.listener!!.onPickCancel()
                Screens.settle(300)
                assertFalse(a.lyrics.picking || a.lyrics.view!!.isPicking || a.lyrics.controlsHidden)
            }
        }
    }
}
