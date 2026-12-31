package com.fahadali.onemusic.ui.oneui95

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.appcompat.widget.SeslSeekBar
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** A finger takes hold of a slider only once it has moved as far as anywhere else. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SliderTest {

    @Test
    fun aSmallSlipChangesNothingAndADragDoes() {
        val activity = Robolectric.buildActivity(Activity::class.java).apply { get().setTheme(R.style.Theme_OneMusic) }.setup().get()
        val slider = Slider(activity).apply { max = 100; progress = 50 }
        activity.setContentView(slider)
        slider.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        slider.layout(0, 0, 1000, 100)
        val told = mutableListOf<Int>()
        slider.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                told += progress
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeslSeekBar) = Unit
        })
        fun send(action: Int, x: Float) = MotionEvent.obtain(0L, 10L, action, x, 50f, 0).let { slider.onTouchEvent(it); it.recycle() }
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        send(MotionEvent.ACTION_DOWN, 200f)
        send(MotionEvent.ACTION_MOVE, 200f + slop * 0.8f)
        assertTrue("nothing yet: $told", told.isEmpty())
        send(MotionEvent.ACTION_MOVE, 1000f)
        assertEquals(100, slider.progress)
        send(MotionEvent.ACTION_CANCEL, 1000f)
    }
}
