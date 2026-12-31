package com.fahadali.onemusic.ui.settings

import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.QueueOnTap
import com.fahadali.onemusic.engine.settings.ThemeModes
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The settings' own rows: dark mode as a menu, play speed and crossfade as sliders, what a tap does as radio rows, and the sleep timer's page. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SettingsRowsTest {

    private val settings get() = Screens.app().graph.settings

    private fun page(page: SettingsActivity.Page, before: () -> Unit = {}, block: (SettingsActivity, PreferenceFragmentCompat) -> Unit) {
        Screens.prepare()
        before()
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), page)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                block(a, a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat)
            }
        }
    }

    private inline fun <reified T : Preference> PreferenceFragmentCompat.row(key: String): T = findPreference<Preference>(key) as T

    @Test
    fun darkModeIsOneRowWithItsValue() = page(SettingsActivity.Page.SETTINGS) { a, f ->
        val row = f.row<ChoicePreference>("dark_mode")
        assertEquals(a.getString(R.string.settings_dark_mode_system), row.summary.toString())
        assertEquals(listOf(ThemeModes.SYSTEM, ThemeModes.DARK, ThemeModes.LIGHT), row.entryValues.map { it.toString() })
        settings[Keys.THEME_MODE] = ThemeModes.LIGHT
        Screens.settle(200)
        assertEquals(a.getString(R.string.settings_dark_mode_off), row.summary.toString())
    }

    @Test
    fun aSpeedHasItsStep() {
        assertEquals(0, SettingsFragment.speedStep(0.5f))
        assertEquals(5, SettingsFragment.speedStep(1f))
        assertEquals(SettingsFragment.SPEED_STEPS, SettingsFragment.speedStep(2f))
        for (step in 0..SettingsFragment.SPEED_STEPS) assertEquals(step, SettingsFragment.speedStep(SettingsFragment.speedAt(step)))
    }

    @Test
    fun whatATapDoesStandsInThePage() = page(SettingsActivity.Page.QUEUE) { _, f ->
        val group = f.row<PreferenceGroup>("on_tap")
        val rows = (0 until group.preferenceCount).map { group.getPreference(it) as RadioRowPreference }
        assertEquals(QueueOnTap.ALL.size, rows.size)
        rows[QueueOnTap.ALL.indexOf(QueueOnTap.ADD_TO_QUEUE)].performClick()
        Screens.settle(200)
        assertEquals(QueueOnTap.ADD_TO_QUEUE, settings[Keys.QUEUE_ON_TAP])
        assertEquals(1, rows.count { it.isChecked })
    }

    @Test
    fun aTapOnTheSleepTimerSetsItAndClosesThePage() = page(SettingsActivity.Page.SLEEP_TIMER) { a, f ->
        val timer = Screens.app().graph.sleepTimer
        assertTrue(f.row<RadioRowPreference>("sleep_off").isChecked)
        assertFalse("nothing to add minutes to", f.row<Preference>("sleep_more").isVisible)
        f.row<RadioRowPreference>("sleep_30").performClick()
        assertEquals(30, timer.minutes.value)
        assertTrue(a.isFinishing)
        timer.cancel()
    }

    @Test
    fun theRunningTimeIsSaidInItsRow() = page(SettingsActivity.Page.SLEEP_TIMER, before = { Screens.app().graph.sleepTimer.start(100) }) { _, f ->
        val timer = Screens.app().graph.sleepTimer
        val own = f.row<RadioRowPreference>("sleep_custom")
        assertTrue(own.isChecked)
        assertTrue(own.summary.toString(), own.summary.toString().startsWith("1 h 40 min. "))
        assertNull(f.row<RadioRowPreference>("sleep_60").summary)
        assertTrue(f.row<Preference>("sleep_more").isVisible)
        // More songs than one: the row counts them, and the timer with it.
        timer.startAfterTrack(3)
        Screens.settle(200)
        assertTrue(f.row<SongCountPreference>("sleep_after_songs").isChecked)
        assertEquals(3, f.row<SongCountPreference>("sleep_after_songs").count)
        assertNull(own.summary)
        timer.cancel()
    }
}
