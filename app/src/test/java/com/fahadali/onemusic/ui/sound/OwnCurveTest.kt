package com.fahadali.onemusic.ui.sound

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.sound.SoundPreset
import com.fahadali.onemusic.engine.sound.SoundSettings
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.settings.SettingsPageFragment
import dev.oneuiproject.oneui.preference.SeekBarPreferencePro
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The curve a finger draws on the Sound page is the one that is heard, and it stays when something else on the page is changed. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class OwnCurveTest {

    private val settings get() = ApplicationProvider.getApplicationContext<Context>().graph.settings

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))

    private fun open(): SettingsActivity {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        return Robolectric.buildActivity(SettingsActivity::class.java, SettingsActivity.intent(ctx, SettingsActivity.Page.SOUND)).setup().get().also { idle() }
    }

    /** A finger from the middle of [band] up to the top. */
    private fun View.lift(band: Int) {
        val d = resources.displayMetrics.density
        val left = paddingLeft + 28 * d
        val x = left + (width - paddingRight - 4 * d - left) * (band + 0.5f) / 10
        for ((action, y) in listOf(MotionEvent.ACTION_DOWN to height / 2f, MotionEvent.ACTION_MOVE to height / 3f, MotionEvent.ACTION_MOVE to 0f, MotionEvent.ACTION_UP to 0f)) {
            val event = MotionEvent.obtain(0, 0, action, x, y, 0)
            dispatchTouchEvent(event)
            event.recycle()
        }
        idle()
    }

    /** The curve as it is drawn. */
    private fun EqualizerView.drawn(): List<Float> = EqualizerView::class.java.getDeclaredField("shown").apply { isAccessible = true }.get(this).let { (it as FloatArray).toList() }

    @Test
    fun whatAFingerDrawsIsHeardAndStays() {
        val page = open()
        val view = page.findViewById<EqualizerView>(R.id.equalizer)
        assertTrue(view.width > 0)
        view.lift(1)
        view.lift(2)
        view.lift(7)
        val curve = listOf(0f, 10f, 10f, 0f, 0f, 0f, 0f, 10f, 0f, 0f)
        assertEquals(SoundPreset.CUSTOM.word, settings[Keys.SOUND_PRESET])
        assertEquals(curve, SoundSettings.read(settings).soundingBands)

        val fragment = page.supportFragmentManager.fragments.filterIsInstance<SettingsPageFragment>().single()
        fragment.findPreference<SeekBarPreferencePro>("sound_bass")!!.callChangeListener(6)
        idle()
        assertEquals("another slider leaves it alone", curve, view.drawn())
        page.finish()
        assertEquals("and so does the page opened again", curve, open().findViewById<EqualizerView>(R.id.equalizer).drawn())
    }
}
