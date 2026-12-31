package com.fahadali.onemusic.ui.common

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What shows under a swiped row. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SwipeLookTest {

    @Test
    fun itsPicturesCanBeSeenAndStandFreeOfTheEdge() {
        val look = SwipeLook.of(
            Screens.app(),
            leftToRight = SwipeLook.Side("Play next", Color.BLUE, R.drawable.ic_play_next),
            rightToLeft = SwipeLook.Side("Remove", Color.RED, dev.oneuiproject.oneui.R.drawable.ic_oui_delete_outline),
        )
        for (picture in listOf(look.drawableLeftToRight!!, look.drawableRightToLeft!!)) assertTrue("${picture.bounds}", picture.bounds.width() > 0 && picture.bounds.height() > 0)
        assertEquals("Play next", look.textLeftToRight)
        assertEquals(Color.RED, look.colorRightToLeft)
        assertEquals(17, look.textSize)
        assertEquals((17 * Screens.app().resources.displayMetrics.density).toInt(), look.drawablePadding)
        assertEquals(0xFFFAFAFF.toInt(), look.textColor)
    }
}
