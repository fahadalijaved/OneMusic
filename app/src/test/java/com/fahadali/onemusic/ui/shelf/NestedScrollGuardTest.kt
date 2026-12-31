package com.fahadali.onemusic.ui.shelf

import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.viewpager2.widget.ViewPager2
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A carousel inside a vertical list inside the swipeable tabs: a sideways drag on the carousel scrolls the carousel and never turns
 * the tab; an up-and-down drag on it scrolls the list; a sideways drag past the carousel's last card turns the tab.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class NestedScrollGuardTest {

    private val context = ContextThemeWrapper(Screens.app(), R.style.Theme_OneMusic)
    private lateinit var pager: ViewPager2
    private lateinit var root: FrameLayout
    private val pages = ArrayList<RecyclerView>()
    private var carousel: RecyclerView? = null
    private val width = 1080
    private val height = 2000
    private val kit = ShelfKit()

    private val listener = object : PageListener {
        override fun onCard(card: ShelfCard, view: View) = Unit
    }

    private fun cards(n: Int) = (1..n).map {
        val song = Song("v%010d".format(it), "Song $it", "Artist $it", null)
        ShelfCard("card:${song.videoId}", CardKind.SQUARE, song.title, song.artist, null, CardTarget.Play(song))
    }

    /** A page: a vertical list of shelves (heading, carousel) long enough to scroll. */
    private fun page(): RecyclerView {
        val list = RecyclerView(context)
        list.layoutManager = LinearLayoutManager(context)
        list.itemAnimator = null
        val sizes = CardSizes.of(context, width)
        val adapter = ShelfPageAdapter(listener, kit, sizes)
        list.adapter = adapter
        adapter.submitList((1..6).flatMap { n ->
            listOf(PageItem.Header("s$n", "Shelf $n", false, ""), PageItem.Shelf("s$n", CardKind.SQUARE, cards(if (n == 1) 8 else 3)))
        })
        pages += list
        return list
    }

    @Before
    fun setUp() {
        pager = ViewPager2(context)
        pager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 3
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
                page().apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) },
            ) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        }
        root = FrameLayout(context)
        root.addView(pager, FrameLayout.LayoutParams(width, height))
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        activity.setTheme(R.style.Theme_OneMusic)
        activity.setContentView(root, ViewGroup.LayoutParams(width, height))
        pager.setCurrentItem(1, false)
        layout()
        assertTrue("the first page's shelves", Screens.settleUntil(5_000) {
            layout()
            carouselOnPage() != null && (carouselOnPage()?.adapter?.itemCount ?: 0) == 8
        })
        carousel = carouselOnPage()
        layout()
    }

    private fun layout() {
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        Screens.stepFrames(1)
    }

    private fun currentPage(): RecyclerView {
        val inner = pager.getChildAt(0) as RecyclerView
        return (inner.findViewHolderForAdapterPosition(pager.currentItem)!!.itemView) as RecyclerView
    }

    private fun carouselOnPage(): RecyclerView? = runCatching {
        val holder = currentPage().findViewHolderForAdapterPosition(1) as? CarouselRowHolder
        holder?.list
    }.getOrNull()

    /** A drag from ([x0], [y0]) by ([dx], [dy]) in [steps] moves, on the screen (the root dispatches it). */
    private fun drag(x0: Float, y0: Float, dx: Float, dy: Float, steps: Int = 12) {
        val down = SystemClock.uptimeMillis()
        var t = down
        fun send(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(down, t, action, x, y, 0)
            root.dispatchTouchEvent(e)
            e.recycle()
            t += 16
            Screens.stepFrames(1)
        }
        send(MotionEvent.ACTION_DOWN, x0, y0)
        for (i in 1..steps) send(MotionEvent.ACTION_MOVE, x0 + dx * i / steps, y0 + dy * i / steps)
        send(MotionEvent.ACTION_UP, x0 + dx, y0 + dy)
        Screens.settle(600)
        layout()
    }

    /** The middle of the carousel, on the screen. */
    private fun onCarousel(): Pair<Float, Float> {
        val c = carousel!!
        val at = IntArray(2).also { c.getLocationInWindow(it) }
        val rootAt = IntArray(2).also { root.getLocationInWindow(it) }
        return (at[0] - rootAt[0] + c.width / 2f) to (at[1] - rootAt[1] + c.height / 2f)
    }

    @Test
    fun aSidewaysDragOnACarouselScrollsItAndKeepsTheTab() {
        val (x, y) = onCarousel()
        val before = carousel!!.computeHorizontalScrollOffset()
        drag(x + 300, y, -500f, 0f)
        assertEquals("the tab stays", 1, pager.currentItem)
        assertTrue("the carousel scrolled", carousel!!.computeHorizontalScrollOffset() > before)

        drag(x - 300, y, 400f, 0f)
        assertEquals("back the other way, the tab still stays", 1, pager.currentItem)
    }

    @Test
    fun anUpAndDownDragOnACarouselScrollsThePage() {
        val (x, y) = onCarousel()
        val page = currentPage()
        val before = page.computeVerticalScrollOffset()
        drag(x, y + 300, 30f, -600f)
        assertEquals("the tab stays", 1, pager.currentItem)
        assertTrue("the page scrolled", page.computeVerticalScrollOffset() > before)
        assertEquals("the carousel did not", 0, carousel!!.computeHorizontalScrollOffset())
    }

    @Test
    fun pastTheCarouselsEndTheTabTurns() {
        val c = carousel!!
        c.scrollToPosition(c.adapter!!.itemCount - 1)
        layout()
        Screens.settle(100)
        layout()
        assertTrue("at the end", !c.canScrollHorizontally(1))
        val (x, y) = onCarousel()
        drag(x + 400, y, -800f, 0f, steps = 16)
        assertEquals("the next tab", 2, pager.currentItem)
    }

    @Test
    fun atTheCarouselsStartASwipeTheOtherWayTurnsBack() {
        val (x, y) = onCarousel()
        assertTrue("at the start", !carousel!!.canScrollHorizontally(-1))
        drag(x - 400, y, 800f, 0f, steps = 16)
        assertEquals("the previous tab", 0, pager.currentItem)
    }
}
