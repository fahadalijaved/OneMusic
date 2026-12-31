package com.fahadali.onemusic.ui.oneui95

import android.app.Activity
import android.widget.ImageButton
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** What is pressed gives way as One UI's own does, and comes back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PressTest {

    private fun pressed(how: (ImageButton) -> Unit): Float {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val b = ImageButton(a).also { a.setContentView(it); how(it); Screens.settle(500) }
        b.isPressed = true
        Screens.settle(400)
        val down = b.scaleX
        assertEquals(down, b.scaleY, 0f)
        b.isPressed = false
        Screens.settle(600)
        assertEquals(1f, b.scaleX, 0.001f)
        return down
    }

    @Test
    fun buttonsCardsAndRowsGiveWayAndComeBack() {
        assertEquals(0.96f, pressed { Press.button(it) }, 0.001f)
        assertEquals(0.98f, pressed { Press.card(it) }, 0.001f)
        assertEquals(0.99f, pressed { Press.row(it) }, 0.001f)
    }
}
