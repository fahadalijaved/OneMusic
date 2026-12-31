package com.fahadali.onemusic.ui.player.now

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * The player's drags with a list under the finger (the lyrics): a drag down scrolls the list back while it can, and closes the player
 * once the list is at its top; a sideways drag on the list is never the cover's.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PlayerGestureLayoutTest {

    private class Rig {
        val activity: AppCompatActivity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val layout = PlayerGestureLayout(activity)
        var listCanScrollBack = false
        var dismissDrags = 0
        var swipes = 0

        /** The list: the top half of the player. */
        fun inList(y: Float) = y < layout.height / 2f

        init {
            layout.addView(View(activity), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            layout.listener = object : PlayerGestureLayout.Listener {
                override fun canSwipe(x: Float, y: Float) = !inList(y)
                override fun onSwipeStart() = true.also { swipes++ }
                override fun onSwipe(total: Float) = Unit
                override fun onSwipeEnd(total: Float, velocity: Float, cancelled: Boolean) = Unit
                override fun onDismissDrag(offset: Float) {
                    dismissDrags++
                }
                override fun onDismissEnd(velocity: Float) = Unit
                override fun betweenEnds() = false
                override fun takesTouch(x: Float, y: Float) = true
                override fun onTapBetweenEnds() = Unit
                override fun claimsDownDrag(x: Float, y: Float) = inList(y) && listCanScrollBack
            }
            activity.setContentView(layout, ViewGroup.LayoutParams(1080, 2000))
            layout.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY))
            layout.layout(0, 0, 1080, 2000)
        }

        fun drag(x: Float, y: Float, dx: Float, dy: Float) {
            val t0 = SystemClock.uptimeMillis()
            fun ev(action: Int, t: Long, ex: Float, ey: Float) = MotionEvent.obtain(t0, t, action, ex, ey, 0).also { layout.dispatchTouchEvent(it); it.recycle() }
            ev(MotionEvent.ACTION_DOWN, t0, x, y)
            for (i in 1..10) ev(MotionEvent.ACTION_MOVE, t0 + i * 16L, x + dx * i / 10, y + dy * i / 10)
            ev(MotionEvent.ACTION_UP, t0 + 200, x + dx, y + dy)
        }
    }

    @Test
    fun aDragDownOnAListThatCanScrollBackScrollsIt() {
        val rig = Rig()
        rig.listCanScrollBack = true
        rig.drag(540f, 400f, 0f, 400f)
        assertEquals("the player did not follow", 0, rig.dismissDrags)
    }

    @Test
    fun atTheTopOfTheListADragDownClosesThePlayer() {
        val rig = Rig()
        rig.listCanScrollBack = false
        rig.drag(540f, 400f, 0f, 400f)
        assertTrue(rig.dismissDrags > 0)
    }

    @Test
    fun belowTheListADragDownClosesThePlayerWhateverTheList() {
        val rig = Rig()
        rig.listCanScrollBack = true
        rig.drag(540f, 1500f, 0f, 300f)
        assertTrue(rig.dismissDrags > 0)
    }

    @Test
    fun aSidewaysDragOnTheListIsNoSwipe() {
        val rig = Rig()
        rig.drag(300f, 400f, 400f, 0f)
        assertEquals(0, rig.swipes)
        rig.drag(300f, 1500f, 400f, 0f)
        assertEquals(1, rig.swipes)
        assertFalse(rig.listCanScrollBack)
    }
}
