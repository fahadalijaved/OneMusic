package com.fahadali.onemusic.ui.shelf

import android.app.Activity
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** A page whose first shelf comes last (Explore: the chart, then the new releases over it) opens at its top; read further, it stays put. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ShelfListTopTest {

    private fun rows(vararg names: String) = names.flatMap { name ->
        val cards = (1..8).map {
            val song = Song("$name%06d".format(it), "Song $it", "Artist $it", null)
            ShelfCard("$name:${song.videoId}", CardKind.SQUARE, song.title, song.artist, null, CardTarget.Play(song))
        }
        listOf(PageItem.Header(name, name, false, ""), PageItem.Shelf(name, CardKind.SQUARE, cards))
    }

    @Test
    fun rowsOverTheFirstOneShowWhileThePageIsAtItsTop() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.Theme_OneMusic)
        val context = ContextThemeWrapper(activity, R.style.Theme_OneMusic)
        val list = RecyclerView(context)
        activity.setContentView(FrameLayout(context).apply { addView(list, FrameLayout.LayoutParams(-1, -1)) })
        Screens.settle(100)
        val page = ShelfList(list, object : PageListener { override fun onCard(card: ShelfCard, view: View) = Unit }, ShelfKit())
        val place = { (list.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition() to list.getChildAt(0).top }
        page.submit(rows("chart", "videos", "moods", "more"))
        Screens.settle(300)
        page.submit(rows("releases", "chart", "videos", "moods", "more"))
        Screens.settle(300)
        assertEquals(0 to list.paddingTop, place())
        // Scrolled to the third shelf: what comes in above moves nothing.
        list.scrollBy(0, list.getChildAt(4).top - list.paddingTop)
        Screens.settle(100)
        val (at, top) = place()
        page.submit(rows("first", "releases", "chart", "videos", "moods", "more"))
        Screens.settle(300)
        assertEquals(at + 2 to top, place())
    }

    @Test
    fun aRowAtItsStartShowsWhatCameInBeforeItsFirstCard() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.Theme_OneMusic)
        val context = ContextThemeWrapper(activity, R.style.Theme_OneMusic)
        val list = RecyclerView(context)
        activity.setContentView(FrameLayout(context).apply { addView(list, FrameLayout.LayoutParams(-1, -1)) })
        Screens.settle(100)
        val page = ShelfList(list, object : PageListener { override fun onCard(card: ShelfCard, view: View) = Unit }, ShelfKit())
        val cards = (rows("releases")[1] as PageItem.Shelf).cards
        fun show(cards: List<ShelfCard>) {
            page.submit(listOf(PageItem.Header("releases", "releases", false, ""), PageItem.Shelf("releases", CardKind.SQUARE, cards)))
            Screens.settle(300)
        }
        fun first() = (list.findViewHolderForAdapterPosition(1) as CarouselRowHolder).let { row ->
            (row.list.layoutManager as LinearLayoutManager).findFirstCompletelyVisibleItemPosition() to row
        }
        show(cards.drop(2))
        assertEquals(0, first().first)
        show(cards.drop(1))
        assertEquals("the new first card", 0, first().first)
        // Swiped on, the row stays with the cards it shows.
        (first().second.list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(2, 0)
        Screens.settle(100)
        val at = first().first
        show(cards)
        assertEquals(at + 1, first().first)
    }
}
