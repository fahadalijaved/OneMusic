package com.fahadali.onemusic.ui.settings

import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.preference.PreferenceFragmentCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.common.PageFrameLayout
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class PageInsetsTest {
    private fun checkPage(page: Page) {
        Screens.prepare()
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), page)).use { scenario ->
            Screens.settle(300)
            scenario.onActivity { activity ->
                val frame = activity.findViewById<PageFrameLayout>(R.id.settings_frame)
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.settings_page)
                val list = (fragment as? PreferenceFragmentCompat)?.listView ?: activity.findViewById<View>(R.id.lyrics_sources_list)
                fun dispatch(nav: Int, keyboard: Int, cutout: Int = 0) {
                    val insets = WindowInsetsCompat.Builder()
                        .setInsets(Type.statusBars(), Insets.of(0, 42, 0, 0))
                        .setInsets(Type.navigationBars(), Insets.of(0, 0, 12, nav))
                        .setInsets(Type.displayCutout(), Insets.of(29, 0, 0, cutout))
                        .setInsets(Type.ime(), Insets.of(0, 0, 0, keyboard))
                        .setVisible(Type.ime(), keyboard > 0)
                        .build()
                    ViewCompat.dispatchApplyWindowInsets(frame, insets)
                }
                dispatch(0, 0)
                val base = list.paddingBottom
                val side = list.paddingLeft
                dispatch(35, 0, 54)
                dispatch(35, 0, 54)
                assertEquals(29, frame.paddingLeft)
                assertEquals(42, frame.paddingTop)
                assertEquals(12, frame.paddingRight)
                assertEquals(side, list.paddingLeft)
                assertEquals(base + 54, list.paddingBottom)
                dispatch(35, 15)
                assertEquals(15, frame.paddingBottom)
                assertEquals(base + 20, list.paddingBottom)
                dispatch(35, 340)
                assertEquals(340, frame.paddingBottom)
                assertEquals(base, list.paddingBottom)
                dispatch(35, 0)
                assertEquals(0, frame.paddingBottom)
                assertEquals(base + 35, list.paddingBottom)
            }
        }
    }

    @Test fun preferencesKeepTheirSpacingAsTheKeyboardMoves() = checkPage(Page.PLAYER)

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun dragListsKeepTheirSpacingOnTheInnerScreen() = checkPage(Page.LYRICS_SOURCES)
}
