package com.fahadali.onemusic.ui.settings

import android.app.job.JobScheduler
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.TwoStatePreference
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.downloads.DownloadHost
import com.fahadali.onemusic.engine.download.tag.LyricsRetag
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import dev.oneuiproject.oneui.preference.SeekBarPreferencePro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings > Lyrics: the Sources row names the sources asked and opens their page (a switch and a place per source, stored at once),
 * the blur, the default timing (-5 s to +5 s in tenths) and Save lyrics with downloads follow the settings store both ways, and Add
 * lyrics to downloaded songs schedules the background job and says how it went. The Lyrics row on the main settings page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class LyricsSettingsTest {

    private val settings get() = Screens.app().graph.settings

    private fun page(page: SettingsActivity.Page = SettingsActivity.Page.LYRICS, block: (SettingsActivity) -> Unit) {
        Screens.prepare()
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), page)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                block(a)
            }
        }
    }

    private fun SettingsActivity.prefs() = supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat

    private fun PreferenceFragmentCompat.row(key: String): Preference = findPreference(key)!!

    @Test
    fun flexLoadsFromTheApkWithoutAnImport() {
        val face = kotlinx.coroutines.runBlocking {
            com.fahadali.onemusic.ui.player.lyrics.LyricsFont.load(Screens.app())
        }
        assertNotNull(face)
    }

    @Test
    fun theRowsFollowTheSettings() = page { a ->
        val f = a.prefs()
        assertEquals("YouTube Music, LRCLIB", f.row("lyrics_sources").summary.toString())
        settings[Keys.LYRICS_SOURCES] = emptyList()
        Screens.settle(200)
        assertEquals("None", f.row("lyrics_sources").summary.toString())

        val emphasis = f.row("lyrics_current_word_only") as TwoStatePreference
        assertFalse(emphasis.isChecked)
        emphasis.performClick()
        assertTrue(settings[Keys.LYRICS_CURRENT_WORD_ONLY])
        emphasis.performClick()
        assertFalse(settings[Keys.LYRICS_CURRENT_WORD_ONLY])
        val font = f.row("lyrics_flex") as ChoicePreference
        assertEquals("System", font.summary.toString())
        assertTrue(font.callChangeListener("flex"))
        Screens.settle(200)
        assertEquals("One UI Sans Flex", font.summary.toString())
        assertTrue(settings[Keys.LYRICS_FLEX])
        assertTrue(font.callChangeListener("system"))
        assertFalse(settings[Keys.LYRICS_FLEX])
        val size = f.row("lyrics_size") as ChoicePreference
        assertEquals("Medium", size.summary.toString())
        assertTrue(size.callChangeListener("small"))
        Screens.settle(200)
        assertEquals("Small", size.summary.toString())
        assertEquals("small", settings[Keys.LYRICS_SIZE])

        val blur = f.row("lyrics_blur") as TwoStatePreference
        assertTrue(blur.isChecked)
        blur.performClick()
        assertFalse(settings[Keys.LYRICS_BLUR])

        val glow = f.row("lyrics_glow") as TwoStatePreference
        assertFalse("off as it comes", glow.isChecked)
        glow.performClick()
        assertTrue(settings[Keys.LYRICS_GLOW])

        val timing = f.row("lyrics_offset") as SeekBarPreferencePro
        assertEquals(50, timing.value)
        settings[Keys.LYRICS_OFFSET_MS] = -1_200
        Screens.settle(200)
        assertEquals(38, timing.value)

        val downloads = f.row("lyrics_in_downloads") as TwoStatePreference
        assertTrue(downloads.isChecked)
        downloads.performClick()
        assertFalse(settings[Keys.LYRICS_IN_DOWNLOADS])
    }

    /** As the popup does it: the row says the new choice at once, not the next time the page is opened. */
    @Test
    fun aChoiceShowsInItsRowAtOnce() = page { a ->
        val f = a.prefs()
        for ((key, choices) in mapOf(
            "lyrics_live" to listOf("controls" to "Media player", "off" to "Off", "controls" to "Media player"),
            "lyrics_hindi" to listOf("roman" to "Roman (tere bina)", "as_is" to "Original"),
        )) {
            val row = f.row(key) as ChoicePreference
            for ((word, name) in choices) {
                assertTrue("$key $word", row.callChangeListener(word))
                Screens.settle(200)
                assertEquals("$key $word", name, row.summary.toString())
                assertEquals("$key $word", word, row.value)
            }
        }
    }

    @Test
    fun theTimingStepsAreTenthsOfASecond() {
        assertEquals(0, LyricsSettingsFragment.stepOf(-5_000))
        assertEquals(50, LyricsSettingsFragment.stepOf(0))
        assertEquals(100, LyricsSettingsFragment.stepOf(5_000))
        assertEquals(53, LyricsSettingsFragment.stepOf(340))
        for (step in 0..100) assertEquals(step, LyricsSettingsFragment.stepOf(LyricsSettingsFragment.msOf(step)))
        assertEquals("0.0 s", com.fahadali.onemusic.ui.player.lyrics.LyricsOffsetSheet.format(Screens.app(), 0))
        assertEquals("+0.3 s", com.fahadali.onemusic.ui.player.lyrics.LyricsOffsetSheet.format(Screens.app(), 300))
        assertEquals("−1.2 s", com.fahadali.onemusic.ui.player.lyrics.LyricsOffsetSheet.format(Screens.app(), -1_200))
    }

    @Test
    fun addingLyricsToDownloadsSchedulesTheJobAndSaysHowItWent() = page { a ->
        val row = a.prefs().row("lyrics_retag")
        row.performClick()
        Screens.settle(200)
        val jobs = Screens.app().getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        assertNotNull("the job is scheduled", jobs.allPendingJobs.firstOrNull { it.id == DownloadHost.JOB_LYRICS_RETAG })
        assertEquals(a.getString(R.string.lyrics_settings_retag_queued), row.summary.toString())

        val ctx: Context = a
        assertEquals("Adding lyrics… 14 of 120", LyricsSettingsFragment.retagSummary(ctx, LyricsRetag.State.Running(14, 120)))
        assertEquals(
            "Added to 97 songs. 12 could not be changed.",
            LyricsSettingsFragment.retagSummary(ctx, LyricsRetag.State.Finished(LyricsRetag.Counts(seen = 120, added = 97, notOwned = 4, failed = 8))),
        )
        assertEquals("Added to 1 song.", LyricsSettingsFragment.retagSummary(ctx, LyricsRetag.State.Finished(LyricsRetag.Counts(seen = 3, added = 1))))
    }

    @Test
    fun aDragSavesTheFinalSourceOrderOnlyOnDrop() = page(SettingsActivity.Page.LYRICS_SOURCES) { a ->
        val list = a.findViewById<RecyclerView>(R.id.lyrics_sources_list)
        val first = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
        val handle = first.findViewById<View>(R.id.lyrics_sources_handle)
        val x = handle.x + handle.width / 2f
        val start = first.y + first.height / 2f
        val down = SystemClock.uptimeMillis()
        val original = settings[Keys.LYRICS_SOURCES]
        fun touch(action: Int, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            list.dispatchTouchEvent(event)
            event.recycle()
            Screens.stepFrames(2)
        }
        touch(MotionEvent.ACTION_DOWN, start)
        for (step in 1..22) touch(MotionEvent.ACTION_MOVE, start + first.height * step / 10f)
        assertTrue(list.getChildAdapterPosition(first) >= 1)
        assertEquals(original, settings[Keys.LYRICS_SOURCES])
        touch(MotionEvent.ACTION_UP, start + first.height * 2.2f)
        Screens.settle(350)
        assertEquals(original.reversed(), settings[Keys.LYRICS_SOURCES])
    }

    @Test
    fun anAccessibilityMoveSavesWithoutWaitingForADrag() = page(SettingsActivity.Page.LYRICS_SOURCES) { a ->
        val list = a.findViewById<RecyclerView>(R.id.lyrics_sources_list)
        val first = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
        val move = first.createAccessibilityNodeInfo().actionList.first { it.label == a.getString(R.string.manage_tabs_move_down) }
        val original = settings[Keys.LYRICS_SOURCES]
        assertTrue(first.performAccessibilityAction(move.id, null))
        assertEquals(original.reversed(), settings[Keys.LYRICS_SOURCES])
    }

    @Test
    fun theSourcesPageTurnsSourcesOnAndOffInPlace() = page(SettingsActivity.Page.LYRICS_SOURCES) { a ->
        val list = a.findViewById<RecyclerView>(R.id.lyrics_sources_list)
        assertEquals("sources and the caption", LyricsSource.offered.size + 1, list.adapter!!.itemCount)
        // Rows: YouTube Music, LRCLIB (on), lrc.red, KuGou, NetEase (off).
        list.findViewHolderForAdapterPosition(2)!!.itemView.performClick()
        assertEquals(listOf(LyricsSource.YOUTUBE_MUSIC.word, LyricsSource.LRCLIB.word, LyricsSource.LRC_RED.word), settings[Keys.LYRICS_SOURCES])
        list.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        assertEquals(listOf(LyricsSource.LRCLIB.word, LyricsSource.LRC_RED.word), settings[Keys.LYRICS_SOURCES])
        // Turned off, a source keeps its place while the page is open: turned on again it is first again.
        list.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        assertEquals(listOf(LyricsSource.YOUTUBE_MUSIC.word, LyricsSource.LRCLIB.word, LyricsSource.LRC_RED.word), settings[Keys.LYRICS_SOURCES])
    }

    @Test
    fun thePlayerSettingsPageHasALyricsRow() = page(SettingsActivity.Page.PLAYER) { a ->
        val row = a.prefs().row("lyrics")
        assertEquals(a.getString(R.string.settings_lyrics), row.title.toString())
        assertEquals("YouTube Music, LRCLIB", row.summary.toString())
    }
}
