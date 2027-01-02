package com.fahadali.onemusic.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Looper
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.settings.ChoicePreference
import com.google.android.material.oneui.dividerbuttonlayout.DividerButtonLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** A widget's settings page starts from the defaults, shows each change in its preview only, and gives them to that widget with Done. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class WidgetSettingsActivityTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun open(id: Int): WidgetSettingsActivity =
        Robolectric.buildActivity(WidgetSettingsActivity::class.java, WidgetSettingsActivity.intent(app, id)).setup().get().also { idle() }

    private val WidgetSettingsActivity.options get() = supportFragmentManager.findFragmentById(R.id.settings_page) as WidgetSettingsFragment

    /** Taps Cancel (0) or Done (1) in the pill. */
    private fun WidgetSettingsActivity.answer(which: Int) {
        val pill = findViewById<ViewGroup>(R.id.widget_stage).children.filterIsInstance<DividerButtonLayout>().single()
        val button = pill.children.filterIsInstance<DividerButtonLayout.DividerButton>().elementAt(which)
        if (!button.performClick()) button.getChildAt(0).performClick()
        idle()
    }

    @Test
    fun doneGivesTheChangesToThatWidget() {
        val id = shadowOf(AppWidgetManager.getInstance(app)).createWidget(WideMusicWidget::class.java, R.layout.widget_music_wide)
        val activity = open(id)
        val fragment = activity.options

        val colourful = fragment.findPreference<TwoStatePreference>("colourful")!!
        val cover = fragment.findPreference<TwoStatePreference>("cover")!!
        assertTrue(colourful.isChecked)
        assertTrue(cover.isChecked)
        assertFalse(fragment.changed)

        colourful.callChangeListener(false)
        cover.callChangeListener(false)
        fragment.findPreference<OpacityPreference>("opacity")!!.onOpacity(30)
        fragment.findPreference<ChoicePreference>("theme")!!.callChangeListener("DARK")
        // The shape is a 2x2's on One UI Home, and is kept with the rest.
        assertFalse(fragment.findPreference<Preference>("group_shape")!!.isVisible)
        fragment.findPreference<WidgetShapePreference>("shape")!!.onShape(WidgetShape.SPROUT_LEFT)
        idle()
        assertTrue(fragment.changed)
        assertEquals("not before Done", WidgetLook(), WidgetStore.look(app, id))

        activity.answer(1)
        val saved = WidgetStore.look(app, id)
        assertEquals(WidgetLook(WidgetLook.Theme.DARK, opacity = 30, colourful = false, showCover = false, shape = WidgetShape.SPROUT_LEFT), saved)
        assertTrue(activity.isFinishing)
        // Another widget keeps the defaults.
        assertEquals(WidgetLook(), WidgetStore.look(app, id + 1))

        assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
        assertEquals(id, shadowOf(activity).resultIntent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))

        // Removing the widget forgets its settings.
        WideMusicWidget().onDeleted(app, intArrayOf(id))
        assertEquals(WidgetLook(), WidgetStore.look(app, id))
    }

    @Test
    fun cancelKeepsTheWidgetAsItIsAndLeavingWithChangesAsks() {
        val id = shadowOf(AppWidgetManager.getInstance(app)).createWidget(WideMusicWidget::class.java, R.layout.widget_music_wide)
        val cancelled = open(id)
        cancelled.options.findPreference<TwoStatePreference>("background")!!.callChangeListener(false)
        assertFalse("nothing to see through", cancelled.options.findPreference<Preference>("opacity")!!.isEnabled)
        cancelled.answer(0)
        assertTrue(cancelled.isFinishing)
        assertEquals(WidgetLook(), WidgetStore.look(app, id))
        assertEquals("the widget is there all the same", Activity.RESULT_OK, shadowOf(cancelled).resultCode)

        val untouched = open(id)
        untouched.onBackPressedDispatcher.onBackPressed()
        assertTrue("nothing to ask", untouched.isFinishing)

        val left = open(id)
        left.options.findPreference<TwoStatePreference>("background")!!.callChangeListener(false)
        left.onBackPressedDispatcher.onBackPressed()
        idle()
        assertFalse(left.isFinishing)
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertTrue(left.isFinishing)
        assertFalse(WidgetStore.look(app, id).background)
    }

    @Test
    fun aFullCoverIsOfferedForA2x2() {
        val id = shadowOf(AppWidgetManager.getInstance(app)).createWidget(WideMusicWidget::class.java, R.layout.widget_music_wide)
        fun row(page: WidgetSettingsActivity, key: String) = page.options.findPreference<Preference>(key)!!
        WidgetStore.saveLook(app, id, WidgetLook(fullCover = true))
        val wide = open(id)
        assertFalse(row(wide, "full_cover").isVisible)
        assertTrue("its card is there", row(wide, "opacity").isEnabled && row(wide, "theme").isEnabled)
        WidgetStore.saveLook(app, id, WidgetLook())

        AppWidgetManager.getInstance(app).updateAppWidgetOptions(id, android.os.Bundle().apply {
            putInt("semWidgetSize", WidgetForm.ONE_UI_MEDIUM)
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(android.util.SizeF(166f, 176f)))
        })
        val small = open(id)
        assertTrue(row(small, "full_cover").isVisible)
        small.options.findPreference<TwoStatePreference>("full_cover")!!.callChangeListener(true)
        assertFalse("no wallpaper shows", row(small, "caption").isVisible)
        for (key in listOf("background", "opacity", "theme", "colourful")) assertTrue("for a song without a cover", row(small, key).isEnabled)
        small.options.findPreference<TwoStatePreference>("cover")!!.callChangeListener(false)
        assertFalse(row(small, "full_cover").isEnabled)
        assertTrue(row(small, "caption").isVisible)
        small.options.findPreference<TwoStatePreference>("cover")!!.callChangeListener(true)
        small.answer(1)
        assertEquals(WidgetLook(fullCover = true), WidgetStore.look(app, id))
    }

    @Test
    fun withoutAWidgetThePageCloses() {
        val activity = Robolectric.buildActivity(WidgetSettingsActivity::class.java).setup().get()
        assertTrue(activity.isFinishing)
    }
}
