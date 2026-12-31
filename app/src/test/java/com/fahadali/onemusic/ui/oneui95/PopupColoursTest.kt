package com.fahadali.onemusic.ui.oneui95

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The colours of sheets and dialogs are One UI 9.5's. */
@RunWith(RobolectricTestRunner::class)
class PopupColoursTest {

    private val screen: Activity by lazy { Robolectric.buildActivity(SettingsActivity::class.java).setup().get() }

    @Test
    fun `a dialog's glass has the thin black layer`() {
        assertEquals(0x0D000000, screen.getColor(androidx.appcompat.R.color.sesl_dialog_blur_background_color))
    }

    @Test
    fun `sheets and dialogs have the grey of the pages`() {
        val grey = ThemeColors.textSecondary(screen)
        assertEquals("sheet", grey, ThemeColors.textSecondary(BottomSheetDialog(screen).context))
        assertEquals("dialog", grey, ThemeColors.textSecondary(AlertDialog.Builder(screen).create().context))
    }
}
