package com.fahadali.onemusic.ui.common

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** What One UI 9.5's lists do at the header and at the floating bar ([MusicList], [GoToTop]). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MusicListTest {

    private lateinit var list: MusicList
    private val height = 1000

    private class Rows : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 100
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
            TextView(parent.context).apply { layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, 100) },
        ) {}
    }

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(Activity::class.java).apply { get().setTheme(R.style.Theme_OneMusic) }.setup().get()
        list = MusicList(activity)
        list.layoutManager = LinearLayoutManager(activity)
        list.adapter = Rows()
        activity.setContentView(FrameLayout(activity).apply { addView(list, FrameLayout.LayoutParams(600, height)) })
        list.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        list.layout(0, 0, 600, height)
    }

    private fun send(action: Int, x: Float, y: Float) = MotionEvent.obtain(0L, 10L, action, x, y, 0).let { list.dispatchTouchEvent(it); it.recycle() }

    @Test
    fun theDraggingFingerScrollsAtTheBarsOnlyOnceItHasBeenBetweenThem() {
        list.setRooms(top = 120, bottom = 200)
        assertEquals(120, list.seslGetHoverTopPadding())
        assertEquals(200, list.seslGetHoverBottomPadding())
        // Pressed long right over the bar: a move there is no scroll yet.
        send(MotionEvent.ACTION_DOWN, 300f, 790f)
        list.startPicking()
        send(MotionEvent.ACTION_MOVE, 300f, 795f)
        assertEquals(0, list.seslGetHoverBottomPadding())
        send(MotionEvent.ACTION_MOVE, 300f, 500f)
        assertEquals(200, list.seslGetHoverBottomPadding())
        // Mostly sideways: no scroll either.
        send(MotionEvent.ACTION_MOVE, 0f, 740f)
        assertEquals(0, list.seslGetHoverBottomPadding())
        send(MotionEvent.ACTION_UP, 0f, 740f)
        assertEquals(200, list.seslGetHoverBottomPadding())
    }

    @Test
    fun aDragTheSystemTakesAwayEndsLikeOneLetGo() {
        var ended = 0
        list.seslSetLongPressMultiSelectionListener(object : RecyclerView.SeslLongPressMultiSelectionListener {
            override fun onItemSelected(view: RecyclerView, child: View, position: Int, id: Long) = Unit
            override fun onLongPressMultiSelectionStarted(x: Int, y: Int) = Unit
            override fun onLongPressMultiSelectionEnded(x: Int, y: Int) {
                ended++
            }
        })
        send(MotionEvent.ACTION_DOWN, 300f, 500f)
        list.startPicking()
        send(MotionEvent.ACTION_MOVE, 300f, 560f)
        send(MotionEvent.ACTION_CANCEL, 300f, 560f)
        assertEquals(1, ended)
    }

    @Test
    fun theGoToTopButtonComesOnTheWayUpAndAtTheEnd() {
        GoToTop.on(list)
        // Its fade does not run here: whether it is to be there is what counts.
        val controller = RecyclerView::class.java.getDeclaredField("mGoToTopController").apply { isAccessible = true }.get(list)!!
        val button = { controller.javaClass.getMethod("getState").invoke(controller) != 0 }
        list.scrollBy(0, 3000)
        assertFalse("not on the way down", button())
        list.scrollBy(0, -2)
        assertFalse("a hair is no change of direction", button())
        list.scrollBy(0, -200)
        assertTrue("on the way up", button())
    }

    @Test
    fun backToTheTopFromFarAwayJumpsFirst() {
        list.scrollBy(0, 6000)
        assertTrue(list.computeVerticalScrollOffset() > 5000)
        list.glideToTop()
        list.layout(0, 0, 600, height)
        list.requestLayout()
        list.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        list.layout(0, 0, 600, height)
        assertTrue("a screen away at most", list.computeVerticalScrollOffset() <= height)
    }
}
