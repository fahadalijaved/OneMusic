package com.fahadali.onemusic.ui.player.motion

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Next and previous held down: a tap stays a tap, a hold winds in growing steps until it is let go, and is no tap then. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class HoldToWindTest {

    private val steps = ArrayList<Long>()
    private var taps = 0
    private var goesOn = true
    private val button: View = run {
        val activity = Robolectric.buildActivity(androidx.appcompat.app.AppCompatActivity::class.java).setup().get()
        View(ApplicationProvider.getApplicationContext()).also {
            it.setOnClickListener { taps++ }
            activity.setContentView(it)
            HoldToWind(it) { step ->
                steps += step
                goesOn
            }
        }
    }

    private fun hold(ms: Long) {
        val at = SystemClock.uptimeMillis()
        fun event(action: Int) = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, 5f, 5f, 0).also { button.dispatchTouchEvent(it); it.recycle() }
        button.layout(0, 0, 100, 100)
        event(MotionEvent.ACTION_DOWN)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        event(MotionEvent.ACTION_UP)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))
    }

    @Test
    fun aTapDoesNotWind() {
        hold(150)
        assertTrue(steps.isEmpty())
        assertEquals(1, taps)
    }

    @Test
    fun heldItWindsInLongerAndLongerStepsAndIsNoTap() {
        hold(2_050)
        assertEquals(listOf(2_000L, 2_000L, 3_000L, 3_000L, 4_000L), steps)
        assertEquals(0, taps)
    }

    @Test
    fun itStopsWhereThereIsNoFurther() {
        goesOn = false
        hold(2_000)
        assertEquals(1, steps.size)
    }

    @Test
    fun theStepsGrowToSixteenSeconds() {
        assertEquals(listOf(2L, 2, 3, 3, 4, 4, 8, 8, 16, 16, 16), (0..10).map { HoldToWind.stepAt(it) / 1_000 })
    }
}
