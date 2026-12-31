package com.fahadali.onemusic.ui.shelf

import android.app.Activity
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.children
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * The page gets lower and high again, as the keyboard comes and goes for the search: a shelf that had no room meanwhile is back with its
 * cards. It gave them back as it left, while the page was being laid out, and Android forgets what asks for a layout then: the shelf came
 * back empty under its heading, until the page was refreshed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ShelfComesBackTest {

    private fun shelf(name: String, kind: CardKind) = PageItem.Shelf(name, kind, (1..8).map {
        val song = Song("$name%06d".format(it), "Song $it", "Artist $it", null)
        ShelfCard("$name:${song.videoId}", kind, song.title, song.artist, null, CardTarget.Play(song))
    })

    @Test
    fun aShelfThatHadNoRoomForAWhileIsBackWithItsCards() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.Theme_OneMusic)
        val context = ContextThemeWrapper(activity, R.style.Theme_OneMusic)
        val page = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            itemAnimator = null
        }
        val adapter = ShelfPageAdapter(object : PageListener {
            override fun onCard(card: ShelfCard, view: View) = Unit
        }, ShelfKit(), CardSizes.of(context, activity.resources.displayMetrics.widthPixels))
        page.adapter = adapter
        val root = FrameLayout(context)
        root.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        activity.setContentView(root)
        adapter.submitList(listOf("one", "two", "three", "four").flatMap { listOf(PageItem.Header(it, it, false, ""), shelf(it, if (it == "one") CardKind.ROW else CardKind.SQUARE)) })
        Screens.settle(300)
        fun shown() = page.children.map(page::getChildViewHolder).filterIsInstance<CarouselRowHolder>().toList()
        fun check(at: String) = shown().forEach { assertTrue("${it.key} has its cards $at", it.list.childCount > 0) }
        val whole = page.height
        val before = shown().size
        assertTrue("several shelves", before >= 2)
        check("at first")
        // Swiped to its third card, it is there again too.
        fun last() = shown().last()
        fun first(row: CarouselRowHolder) = (row.list.layoutManager as LinearLayoutManager).findFirstCompletelyVisibleItemPosition()
        (last().list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(2, 0)
        Screens.settle(100)
        val key = last().key
        val place = first(last())
        assertTrue("swiped", place >= 2)
        repeat(3) {
            page.updateLayoutParams { height = whole / 3 }
            Screens.settle(200)
            assertTrue("fewer", shown().size < before)
            page.updateLayoutParams { height = whole }
            Screens.settle(200)
            assertEquals(before, shown().size)
            check("after round ${it + 1}")
            assertEquals(key, last().key)
            assertEquals("where it was", place, first(last()))
        }
    }
}
