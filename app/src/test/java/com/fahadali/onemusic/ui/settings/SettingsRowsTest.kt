package com.fahadali.onemusic.ui.settings

import android.graphics.drawable.LayerDrawable
import androidx.core.view.descendants
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.QueueOnTap
import com.fahadali.onemusic.engine.settings.ThemeModes
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import dev.oneuiproject.oneui.widget.CardItemView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The settings' own rows: dark mode as a menu, play speed and crossfade as sliders, what a tap does as radio rows, and the sleep timer's page. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SettingsRowsTest {

    private val settings get() = Screens.app().graph.settings

    private fun page(page: Page, before: () -> Unit = {}, block: (SettingsActivity, PreferenceFragmentCompat) -> Unit) {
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
    fun settingsShowsContainedIconsAndOpensEachPage() = page(Page.SETTINGS) { a, f ->
        val destinations = mapOf(
            "account_youtube" to Page.YOUTUBE_ACCOUNT,
            "spotify" to Page.SPOTIFY,
            "scrobbling" to Page.SCROBBLING,
            "group_playback" to Page.PLAYBACK,
            "group_audio" to Page.AUDIO,
            "group_player" to Page.PLAYER,
            "lyrics" to Page.LYRICS,
            "group_playlists" to Page.PLAYLISTS,
            "downloads" to Page.DOWNLOADS,
            "storage" to Page.STORAGE,
            "group_look" to Page.DISPLAY,
            "group_general" to Page.NOTIFICATIONS_UPDATES,
            "report" to Page.REPORT,
            "about" to Page.ABOUT,
        )
        if (System.getProperty("screens.out") != null) Screens.shot(a, "settings-categories")
        val cards = f.listView.descendants.filterIsInstance<CardItemView>().toList()
        assertTrue(cards.isNotEmpty())
        for (card in cards) assertEquals(2, (card.icon as LayerDrawable).numberOfLayers)
        assertNull(f.findPreference<Preference>("dark_mode"))
        assertNull(f.findPreference<Preference>("crossfade"))
        for ((key, target) in destinations) {
            val row = f.row<Preference>(key)
            assertEquals(a.getString(target.titleRes), row.title)
            row.performClick()
            assertEquals(target.name, shadowOf(a).nextStartedActivity?.getStringExtra(SettingsActivity.EXTRA_PAGE))
        }
    }

    @Test
    fun dailyBriefFollowsNotificationSettings() = page(Page.NOTIFICATIONS_UPDATES) { _, f ->
        val brief = f.row<TwoStatePreference>("daily_brief")
        assertTrue(brief.isVisible)
        assertFalse(brief.isChecked)
        settings[Keys.DAILY_BRIEF] = true
        Screens.settle(200)
        assertTrue(brief.isChecked)
        brief.performClick()
        assertFalse(settings[Keys.DAILY_BRIEF])
    }

    @Test
    fun categoriesOpenTheirExistingSubpages() {
        fun opens(category: Page, key: String, target: Page) = page(category) { a, f ->
            f.row<Preference>(key).performClick()
            assertEquals(target.name, shadowOf(a).nextStartedActivity?.getStringExtra(SettingsActivity.EXTRA_PAGE))
        }
        opens(Page.AUDIO, "sound", Page.SOUND)
        opens(Page.PLAYBACK, "sleep_timer", Page.SLEEP_TIMER)
        opens(Page.NOTIFICATIONS_UPDATES, "app_update", Page.UPDATE)
    }

    @Test
    fun autoMixPausesManualCrossfadeWithoutLosingItsDuration() = page(Page.AUDIO, before = {
        settings[Keys.CROSSFADE_SECONDS] = 6
    }) { a, f ->
        val autoMix = f.row<TwoStatePreference>("auto_mix")
        val crossfade = f.row<SliderRowPreference>("crossfade")
        assertFalse(autoMix.isChecked)
        assertTrue(crossfade.isEnabled)
        autoMix.performClick()
        Screens.settle(200)
        if (System.getProperty("screens.out") != null) Screens.shot(a, "settings-automix")
        assertTrue(settings[Keys.AUTO_MIX])
        assertFalse(crossfade.isEnabled)
        assertEquals(6, settings[Keys.CROSSFADE_SECONDS])
        settings[Keys.AUTO_MIX] = false
        Screens.settle(200)
        assertFalse(autoMix.isChecked)
        assertTrue(crossfade.isEnabled)
        assertEquals(6, settings[Keys.CROSSFADE_SECONDS])
    }

    @Test
    fun theFadeIsOffOrHasALength() = page(Page.AUDIO, before = { settings[Keys.PAUSE_FADE] = true }) { a, f ->
        val row = f.row<ChoicePreference>("pause_fade")
        assertEquals("who had it on keeps what they had", a.getString(R.string.settings_pause_fade_short), row.summary.toString())
        row.callChangeListener("2000")
        Screens.settle(200)
        assertEquals(2000, settings[Keys.PAUSE_FADE_MS])
        assertEquals(a.getString(R.string.settings_pause_fade_long), row.summary.toString())
        row.callChangeListener("off")
        Screens.settle(200)
        assertFalse(settings[Keys.PAUSE_FADE])
        assertEquals(a.getString(R.string.settings_pause_fade_off), row.summary.toString())
        row.callChangeListener("1000")
        assertTrue(settings[Keys.PAUSE_FADE])
        assertEquals(1000, settings[Keys.PAUSE_FADE_MS])
    }

    @Test
    fun theLibrarysFiltersAreWithItsTabs() = page(Page.DISPLAY, before = { settings[Keys.HIDDEN_FOLDERS] = listOf("/storage/emulated/0/Music/Rock") }) { a, f ->
        val group = requireNotNull(f.findPreference<Preference>("manage_tabs")?.parent)
        assertEquals(listOf("manage_tabs", "hide_short", "hidden_folders"), (0 until group.preferenceCount).map { group.getPreference(it).key })
        val short = f.row<TwoStatePreference>("hide_short")
        val was = settings[Keys.FILTER_SHORT_AUDIO]
        short.performClick()
        assertEquals(!was, settings[Keys.FILTER_SHORT_AUDIO])
        val folders = f.row<Preference>("hidden_folders")
        assertEquals(a.resources.getQuantityString(R.plurals.storage_hidden_count, 1, 1), folders.summary.toString())
        folders.performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertEquals("/Music/Rock", dialog.listView.adapter.getItem(0).toString())
        // Its row ticks itself as it is drawn.
        dialog.listView.setItemChecked(0, true)
        dialog.listView.performItemClick(null, 0, 0)
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        Screens.settle(200)
        assertTrue(settings[Keys.HIDDEN_FOLDERS].isEmpty())
        assertEquals(a.getString(R.string.storage_hidden_none), folders.summary.toString())
    }

    @Test
    fun darkModeIsOneRowWithItsValue() = page(Page.DISPLAY) { a, f ->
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
    fun whatATapDoesStandsInThePage() = page(Page.QUEUE) { _, f ->
        val group = f.row<PreferenceGroup>("on_tap")
        val rows = (0 until group.preferenceCount).map { group.getPreference(it) as RadioRowPreference }
        assertEquals(QueueOnTap.ALL.size, rows.size)
        rows[QueueOnTap.ALL.indexOf(QueueOnTap.ADD_TO_QUEUE)].performClick()
        Screens.settle(200)
        assertEquals(QueueOnTap.ADD_TO_QUEUE, settings[Keys.QUEUE_ON_TAP])
        assertEquals(1, rows.count { it.isChecked })
    }

    @Test
    fun aTapOnTheSleepTimerSetsItAndClosesThePage() = page(Page.SLEEP_TIMER) { a, f ->
        val timer = Screens.app().graph.sleepTimer
        assertTrue(f.row<RadioRowPreference>("sleep_off").isChecked)
        assertFalse("nothing to add minutes to", f.row<Preference>("sleep_more").isVisible)
        f.row<RadioRowPreference>("sleep_30").performClick()
        assertEquals(30, timer.minutes.value)
        assertTrue(a.isFinishing)
        timer.cancel()
    }

    @Test
    fun theRunningTimeIsSaidInItsRow() = page(Page.SLEEP_TIMER, before = { Screens.app().graph.sleepTimer.start(100) }) { _, f ->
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
