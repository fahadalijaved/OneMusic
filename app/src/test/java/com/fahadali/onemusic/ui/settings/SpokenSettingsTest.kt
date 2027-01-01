package com.fahadali.onemusic.ui.settings

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.SeslSwitchBar
import androidx.core.view.descendants
import androidx.preference.PreferenceFragmentCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import dev.oneuiproject.oneui.preference.SeekBarPreferencePro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import dev.oneuiproject.oneui.design.R as OuiR

/** What TalkBack is told on the settings pages where the library's own rows leave it out. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SpokenSettingsTest {

    private fun page(page: SettingsActivity.Page, block: (SettingsActivity, PreferenceFragmentCompat) -> Unit) {
        Screens.prepare()
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), page)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(800)
                block(a, a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat)
            }
        }
    }

    @Test
    fun aSliderSaysWhatItSetsAndItsValueInThePagesOwnWords() {
        Screens.app().graph.settings[Keys.SOUND_BASS] = 3
        page(SettingsActivity.Page.SOUND) { a, f ->
            val bass = a.getString(R.string.sound_bass)
            val row = (f.listView as ViewGroup).descendants.first { it is TextView && it.id == android.R.id.title && it.text == bass }
                .let { title -> generateSequence(title) { it.parent as? View }.first { it.parent === f.listView } }
            val slider = row.findViewById<View>(OuiR.id.seekbar)
            fun said() = slider.createAccessibilityNodeInfo().let { "${it.contentDescription}: ${it.stateDescription}" }
            assertEquals("$bass: 3", said())
            assertEquals(a.getString(R.string.slider_more, bass), row.findViewById<View>(OuiR.id.add_button).contentDescription)
            assertEquals(a.getString(R.string.slider_less, bass), row.findViewById<View>(OuiR.id.delete_button).contentDescription)
            f.findPreference<SeekBarPreferencePro>("sound_bass")!!.value = 0
            Screens.settle(300)
            assertEquals("$bass: ${a.getString(R.string.sound_off)}", said())
        }
    }

    @Test
    fun aPagesMainSwitchSaysWhatItTurnsOn() = page(SettingsActivity.Page.SMART_DOWNLOADS) { a, f ->
        val bar = (f.listView as ViewGroup).descendants.first { it is SeslSwitchBar } as SeslSwitchBar
        val said = (sequenceOf<View>(bar) + bar.descendants).map { it.createAccessibilityNodeInfo() }.joinToString { "${it.contentDescription} ${it.text}" }
        assertTrue(said, a.getString(R.string.smart_downloads) in said)
    }
}
