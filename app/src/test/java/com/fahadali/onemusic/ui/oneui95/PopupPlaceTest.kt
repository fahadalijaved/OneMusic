package com.fahadali.onemusic.ui.oneui95

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A menu at the screen's side opens a little way off it, and stays there while the page behind it is laid out anew. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class PopupPlaceTest {

    @Test
    fun aMenuStaysOffTheSideWhenThePageMoves() {
        Screens.prepare()
        OnlineFakes.install()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(500)
                val page = a.findViewById<FrameLayout>(android.R.id.content)
                val more = View(a)
                page.addView(more, FrameLayout.LayoutParams(120, 120, Gravity.END or Gravity.CENTER_VERTICAL))
                Screens.settle(100)
                val menu = PopupMenu(a, more).apply { listOf("Add to playlist", "Share", "Details").forEach(menu::add) }
                menu.show()
                val popup = menu.seslGetPopupWindow()!!
                fun gap() = page.width - (popup.contentView.rootView.layoutParams as WindowManager.LayoutParams).x - popup.width
                val tenDp = (10 * a.resources.displayMetrics.density).toInt()
                assertEquals("as it opens", tenDp, gap())
                repeat(3) {
                    more.requestLayout()
                    Screens.settle(100)
                    assertEquals("after the page was laid out", tenDp, gap())
                }
                menu.dismiss()
                more.requestLayout()
                Screens.settle(100)
            }
        }
    }
}
