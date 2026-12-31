package com.fahadali.onemusic.ui.shelf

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A carousel's cards: stable ids from the cards' keys, a new list diffed off the main thread, the playing card lit by payload (only
 * the cards whose mark changes are bound again), taps off while a page shows its kept copy, and sizes fixed when a card is made.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class CardAdapterTest {

    private val context = ContextThemeWrapper(Screens.app(), R.style.Theme_OneMusic)
    private val taps = ArrayList<String>()
    private val listener = object : CardListener {
        override fun onCard(card: ShelfCard, view: View) {
            taps += card.key
        }
    }
    private lateinit var sizes: CardSizes
    private lateinit var adapter: CardAdapter
    private lateinit var list: RecyclerView
    private val changes = ArrayList<Pair<IntRange, Any?>>()

    private fun card(n: Int, kind: CardKind = CardKind.SQUARE) =
        ShelfCard("card:v$n", kind, "Song $n", "Artist $n", null, CardTarget.Play(song(n)))

    private fun song(n: Int) = Song("v%010d".format(n), "Song $n", "Artist $n", null)

    @Before
    fun setUp() {
        sizes = CardSizes.of(context, 1080)
        adapter = CardAdapter(listener, sizes)
        list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            itemAnimator = null
            adapter = this@CardAdapterTest.adapter
        }
        val frame = FrameLayout(context)
        frame.addView(list, FrameLayout.LayoutParams(1080, sizes.height(CardKind.SQUARE)))
        frame.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, 1080, 1000)
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                changes += (positionStart until positionStart + itemCount) to payload
            }
        })
    }

    private fun submit(cards: List<ShelfCard>) {
        var done = false
        adapter.submitList(cards) { done = true }
        assertTrue("the diff finished", Screens.settleUntil(5_000) { done })
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(sizes.height(CardKind.SQUARE), View.MeasureSpec.EXACTLY))
        list.layout(0, 0, 1080, sizes.height(CardKind.SQUARE))
    }

    @Test
    fun idsAreStableHashesOfTheKeys() {
        val cards = (1..6).map { card(it) }
        submit(cards)
        assertTrue(adapter.hasStableIds())
        cards.forEachIndexed { i, c -> assertEquals(ShelfIds.of(c.key), adapter.getItemId(i)) }
        assertEquals("all different", cards.size, cards.map { it.id }.toSet().size)
        assertEquals("the same key, the same id", ShelfIds.of("card:v1"), card(1).id)
        assertTrue("ids are not negative (RecyclerView.NO_ID is -1)", cards.all { it.id >= 0 })
    }

    @Test
    fun cardKindsHaveTheirOwnViewTypesApartFromOtherLists() {
        submit(listOf(card(1), card(2, CardKind.CIRCLE), card(3, CardKind.WIDE)))
        assertEquals(CardAdapter.TYPE_SQUARE, adapter.getItemViewType(0))
        assertEquals(CardAdapter.TYPE_CIRCLE, adapter.getItemViewType(1))
        assertEquals(CardAdapter.TYPE_WIDE, adapter.getItemViewType(2))
        assertTrue(CardAdapter.TYPES.all { it > 1000 })
    }

    @Test
    fun aChangedListOnlyChangesWhatChanged() {
        submit((1..5).map { card(it) })
        changes.clear()
        val next = (1..5).map { if (it == 3) card(3).copy(title = "Renamed") else card(it) }
        submit(next)
        assertEquals("only the renamed card", listOf(2..2), changes.map { it.first })
        assertEquals("Renamed", adapter.currentList[2].title)
    }

    @Test
    fun thePlayingCardIsLitByPayloadAndOnlyTheCardsThatChange() {
        submit((1..5).map { card(it) })
        changes.clear()
        adapter.setPlaying(song(2), running = true)
        assertEquals(1, adapter.playingPosition)
        assertEquals(listOf(1..1 to CardAdapter.STATE), changes)

        changes.clear()
        adapter.setPlaying(song(4), running = true)
        assertEquals(3, adapter.playingPosition)
        assertEquals("the card it left and the one it reached", setOf(1..1, 3..3), changes.map { it.first }.toSet())
        assertTrue(changes.all { it.second === CardAdapter.STATE })

        changes.clear()
        adapter.setPlaying(song(4), running = true)
        assertTrue("the same again changes nothing", changes.isEmpty())

        adapter.setPlaying(null, running = false)
        assertEquals(RecyclerView.NO_POSITION, adapter.playingPosition)
    }

    @Test
    fun thePlayingCardFollowsANewList() {
        submit((1..5).map { card(it) })
        adapter.setPlaying(song(5), running = true)
        submit(listOf(card(5)) + (1..4).map { card(it) })
        assertEquals(0, adapter.playingPosition)
    }

    @Test
    fun cardsTakeNoTapsWhileNotInteractive() {
        submit((1..3).map { card(it) })
        list.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        assertEquals(listOf("card:v1"), taps)

        adapter.interactive = false
        Screens.settle(50)
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(sizes.height(CardKind.SQUARE), View.MeasureSpec.EXACTLY))
        list.layout(0, 0, 1080, sizes.height(CardKind.SQUARE))
        val view = list.findViewHolderForAdapterPosition(1)!!.itemView
        assertFalse(view.isEnabled)
        view.performClick()
        assertEquals("no tap while not interactive", listOf("card:v1"), taps)
    }

    @Test
    fun aCardsSizeIsFixedWhenItIsMade() {
        submit((1..3).map { card(it) } + card(4, CardKind.CIRCLE) + card(5, CardKind.WIDE))
        val square = list.findViewHolderForAdapterPosition(0)!!.itemView
        assertEquals(sizes.square, square.layoutParams.width)
        assertEquals(sizes.square + sizes.textBlockPx, square.layoutParams.height)
        assertEquals(sizes.square, square.width)
    }

    @Test
    fun cardsKeepOneSizeAndAWiderScreenShowsMoreOfThem() {
        val density = context.resources.displayMetrics.density
        val phone = CardSizes.of(context, (393 * density).toInt())
        fun dp(px: Int) = Math.round(px / density)
        assertEquals("the first card, up to 480dp", 20, dp(phone.startInset))
        assertEquals(12, dp(phone.gap))
        assertEquals(148, dp(phone.square))
        assertEquals(96, dp(phone.circle))
        assertEquals("a grid's rows", 30, dp(phone.rowGap))

        val unfolded = CardSizes.of(context, (841 * density).toInt())
        val shown = (unfolded.viewportPx - unfolded.startInset).toFloat() / (unfolded.square + unfolded.gap)
        assertTrue("about five cards on w841 ($shown)", shown in 4.4f..5.6f)
        assertEquals("no more room at the sides than a list's rows have", 24, dp(unfolded.startInset))
        assertEquals(16, dp(unfolded.gap))
        assertEquals(phone.square, unfolded.square)
    }
}
