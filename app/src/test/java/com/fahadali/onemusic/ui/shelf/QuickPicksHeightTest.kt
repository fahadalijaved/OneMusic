package com.fahadali.onemusic.ui.shelf

import android.app.Activity
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import org.robolectric.annotation.GraphicsMode

/**
 * A quick-picks shelf is as high as its rows: one to four, so a shelf of one song leaves no empty rows (a page-high gap) before the
 * next shelf. Each height is a view type of its own, so a row's holder never changes height as it is rebound, and the columns keep
 * their one size from the shared card pool.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class QuickPicksHeightTest {

    private val context = ContextThemeWrapper(Screens.app(), R.style.Theme_OneMusic)
    private val width = 1080
    private val sizes = CardSizes.of(context, width)

    private fun cards(n: Int) = (1..n).map {
        val song = Song("v%010d".format(it), "Song $it", "Artist $it", null)
        ShelfCard("card:${song.videoId}", CardKind.ROW, song.title, song.artist, null, CardTarget.Play(song))
    }

    private fun shelf(key: String, n: Int) = PageItem.Shelf(key, CardKind.ROW, cards(n))

    private fun adapter() = ShelfPageAdapter(object : PageListener {
        override fun onCard(card: ShelfCard, view: View) = Unit
    }, ShelfKit(), sizes)

    @Test
    fun rowsFollowTheSongCountUpToFour() {
        assertEquals(listOf(1, 2, 3, 4, 4, 4), listOf(1, 2, 3, 4, 5, 9).map { shelf("s", it).rows })
        assertEquals(0, PageItem.Shelf("s", CardKind.SQUARE, cards(2)).rows)
        assertEquals(sizes.rowHeight, sizes.quickPicksHeight(1))
        assertEquals(sizes.height(CardKind.ROW), sizes.quickPicksHeight(4))
        assertEquals(sizes.height(CardKind.ROW), sizes.quickPicksHeight(7))
    }

    @Test
    fun aShortShelfIsOnlyAsHighAsItsRows() {
        val list = RecyclerView(context)
        list.layoutManager = LinearLayoutManager(context)
        list.itemAnimator = null
        val adapter = adapter()
        list.adapter = adapter
        val root = FrameLayout(context)
        root.addView(list, FrameLayout.LayoutParams(width, 6000))
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.Theme_OneMusic)
        activity.setContentView(root, ViewGroup.LayoutParams(width, 6000))
        adapter.submitList(
            listOf(
                PageItem.Header("one", "Trending", false, ""), shelf("one", 1),
                PageItem.Header("two", "Two", false, ""), shelf("two", 2),
                PageItem.Header("full", "Quick picks", false, ""), shelf("full", 12),
            ),
        )
        Screens.settle(300)

        fun rowOf(key: String): QuickPicksRowHolder {
            val position = adapter.currentList.indexOfFirst { it is PageItem.Shelf && it.key == key }
            return list.findViewHolderForAdapterPosition(position) as QuickPicksRowHolder
        }
        val one = rowOf("one")
        val two = rowOf("two")
        val full = rowOf("full")
        assertEquals(1, one.rows)
        assertEquals(sizes.rowHeight, one.itemView.height)
        assertEquals(2 * sizes.rowHeight, two.itemView.height)
        assertEquals(sizes.height(CardKind.ROW), full.itemView.height)
        // Three heights, three view types: a holder is never rebound at another height.
        assertEquals(3, setOf(one.itemViewType, two.itemViewType, full.itemViewType).size)
        // The column in the short shelf keeps the pool's one size, its unused rows empty and cut off by the shelf.
        val column = one.list.getChildAt(0)
        assertEquals(sizes.height(CardKind.ROW), column.height)
        val rows = (one.list.getChildViewHolder(column) as QuickColumnHolder).rows
        assertEquals(View.VISIBLE, rows[0].visibility)
        assertTrue(rows.drop(1).all { it.visibility != View.VISIBLE })
    }

    /** A number for both would make an empty shelf of the line with Try again. */
    @Test
    fun aShelfOfOneSongAndTheLineOfAFailedNextPartAreMadeApart() {
        val adapter = adapter()
        adapter.submitList(listOf(shelf("one", 1), PageItem.MoreFailed))
        Screens.settle(300)
        val parent = FrameLayout(context)
        assertTrue(adapter.onCreateViewHolder(parent, adapter.getItemViewType(0)) is QuickPicksRowHolder)
        assertTrue(adapter.onCreateViewHolder(parent, adapter.getItemViewType(1)) is ShelfPageAdapter.MoreFailedHolder)
    }
}
