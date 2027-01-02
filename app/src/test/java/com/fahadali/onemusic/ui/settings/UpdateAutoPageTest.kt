package com.fahadali.onemusic.ui.settings

import androidx.preference.PreferenceFragmentCompat
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** App update > Automatic updates: the switch for test builds is there for testers only. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class UpdateAutoPageTest {
    private val device get() = Screens.app().graph.device

    private fun page(tester: Boolean, block: (TwoStatePreference) -> Unit) {
        Screens.prepare()
        device[DeviceKeys.UPDATE_TESTER] = tester
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.UPDATE_AUTO)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                block((a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat).findPreference("update_tests")!!)
            }
        }
    }

    @Test
    fun nobodyElseComesAcrossTestBuilds() = page(tester = false) { assertFalse(it.isVisible) }

    @Test
    fun aTesterGetsThemUntilTheySayNo() = page(tester = true) { row ->
        assertTrue(row.isVisible)
        assertEquals("Test builds", row.title.toString())
        assertTrue(row.isChecked)
        row.performClick()
        assertFalse(device[DeviceKeys.UPDATE_TESTS])
    }
}
