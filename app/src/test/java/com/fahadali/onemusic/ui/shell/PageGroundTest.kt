package com.fahadali.onemusic.ui.shell

import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What lies under the first opened page moves to the measure of the page. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class PageGroundTest {

    private val stage by lazy {
        FrameLayout(Screens.app()).apply {
            addView(View(context).apply { id = R.id.main_column }, FrameLayout.LayoutParams(1000, 1000))
            addView(View(context).apply { id = R.id.floating_bottom }, FrameLayout.LayoutParams(1000, 100))
            layout(0, 0, 1000, 1000)
        }
    }
    private val tabs get() = stage.findViewById<View>(R.id.main_column)
    private val bar get() = stage.findViewById<View>(R.id.floating_bottom)
    private val ground by lazy { PageGround(stage, setOf(R.id.floating_bottom)) }

    @Test
    fun theFingerTakesThePageEvenlyToTheMiddleAndThenALittleFurther() {
        assertEquals(0f, PageGround.way(0f), 0f)
        assertEquals(0.25f, PageGround.way(0.25f), 0.001f)
        assertEquals(0.5f, PageGround.way(0.5f), 0.001f)
        assertEquals(0.55f, PageGround.way(0.75f), 0.001f)
        assertEquals(0.6f, PageGround.way(1f), 0.001f)
    }

    @Test
    fun itGoesAThirdToTheSideAndTheFloatingBarStays() {
        Screens.prepare()
        ground.go(moves = false)
        assertEquals(-330f, tabs.translationX, 0.5f)
        assertEquals(0f, tabs.alpha, 0f)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, tabs.importantForAccessibility)
        assertEquals(0f, bar.translationX, 0f)
        assertEquals(1f, bar.alpha, 0f)
        ground.comeBack(moves = false)
        assertEquals(0f, tabs.translationX, 0f)
        assertEquals(1f, tabs.alpha, 0f)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, tabs.importantForAccessibility)
    }

    @Test
    fun withTheFingerItComesBackAsFarAsThePageGoes() {
        Screens.prepare()
        ground.go(moves = false)
        ground.follow(0.5f)
        assertEquals(-165f, tabs.translationX, 0.5f)
        assertEquals("there to be seen after the first moment", 1f, tabs.alpha, 0f)
        ground.follow(0.1f)
        assertEquals("not quite yet", 0.267f, tabs.alpha, 0.01f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "ar-ldrtl-w393dp-h852dp-port-xxhdpi")
    fun mirroredWhereAPageIsReadFromTheRight() {
        Screens.prepare()
        stage.layoutDirection = View.LAYOUT_DIRECTION_RTL
        ground.go(moves = false)
        assertEquals(330f, tabs.translationX, 0.5f)
    }
}
