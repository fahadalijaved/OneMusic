package com.fahadali.onemusic.ui.settings

import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.StreamQuality
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings > Playback > Audio quality: the Wi-Fi and mobile data choices (Low, Normal, High with what each costs; High with Premium
 * says so), loading the next song early on mobile data, no Downloads row, and the Audio quality row on the main settings page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class AudioQualityPageTest {

    private fun page(page: SettingsActivity.Page = SettingsActivity.Page.AUDIO_QUALITY, block: (PreferenceFragmentCompat) -> Unit) {
        Screens.prepare()
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), page)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                block(a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat)
            }
        }
    }

    private fun PreferenceFragmentCompat.row(key: String): Preference = findPreference(key)!!

    private val settings get() = Screens.app().graph.settings

    /** The three rows of a choice, as they stand in the page. */
    private fun PreferenceFragmentCompat.rows(group: String): List<RadioRowPreference> =
        findPreference<PreferenceGroup>(group)!!.let { g -> (0 until g.preferenceCount).map { g.getPreference(it) as RadioRowPreference } }

    private fun List<RadioRowPreference>.chosen() = single { it.isChecked }.title.toString()

    @Test
    fun theChoicesStandInThePageWithTheirDataCost() = page { f ->
        val mobile = f.rows("quality_mobile")
        assertEquals(
            listOf(
                "Low" to "About 64 kbps, about 30 MB an hour",
                "Normal" to "About 128 kbps, about 60 MB an hour",
                "High" to "Best available, about 75 MB an hour",
            ),
            mobile.map { it.title.toString() to it.summary.toString() },
        )
        assertEquals("High", mobile.chosen())
        assertEquals("High", f.rows("quality_wifi").chosen())
        mobile[0].performClick()
        Screens.settle(200)
        assertEquals(StreamQuality.LOW, settings[Keys.STREAM_QUALITY_MOBILE])
        assertEquals("only one is on", "Low", mobile.chosen())
        assertEquals("Wi-Fi untouched", StreamQuality.HIGH, settings[Keys.STREAM_QUALITY_WIFI])
        mobile[0].performClick()
        Screens.settle(200)
        assertEquals("a second tap changes nothing", "Low", mobile.chosen())
    }

    @Test
    fun premiumChangesWhatHighSays() = page { f ->
        settings[Keys.PREMIUM_AUDIO] = true
        Screens.settle(200)
        val wifi = f.rows("quality_wifi")
        assertEquals("Up to 256 kbps, about 115 MB an hour", wifi[2].summary.toString())
        assertEquals("Normal is the same with Premium", "About 128 kbps, about 60 MB an hour", wifi[1].summary.toString())
        wifi[1].performClick()
        Screens.settle(200)
        assertEquals(StreamQuality.NORMAL, settings[Keys.STREAM_QUALITY_WIFI])
        assertEquals("Normal", wifi.chosen())
    }

    @Test
    fun loadingAheadOnMobileDataIsASwitch() = page { f ->
        val prefetch = f.row("prefetch_mobile") as TwoStatePreference
        assertTrue(prefetch.isChecked)
        prefetch.performClick()
        assertFalse(settings[Keys.PREFETCH_ON_MOBILE])
        settings[Keys.PREFETCH_ON_MOBILE] = true
        Screens.settle(200)
        assertTrue("follows the store", prefetch.isChecked)
        assertNull("downloads come later", f.findPreference<Preference>("quality_downloads"))
        assertTrue(f.findPreference<Preference>("premium_footer")!!.title.toString().contains("My account has Premium"))
    }

    @Test
    fun theSettingsRowNamesBothChoicesAndOpensThePage() = page(SettingsActivity.Page.SETTINGS) { f ->
        val row = f.row("audio_quality")
        assertEquals("High on Wi-Fi, high on mobile data", row.summary.toString())
        settings[Keys.STREAM_QUALITY_MOBILE] = StreamQuality.NORMAL
        Screens.settle(200)
        assertEquals("High on Wi-Fi, normal on mobile data", row.summary.toString())
        row.performClick()
        val opened = shadowOf(f.requireActivity()).nextStartedActivity
        assertEquals(SettingsActivity.Page.AUDIO_QUALITY.name, opened?.getStringExtra(SettingsActivity.EXTRA_PAGE))
    }
}
