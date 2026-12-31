package com.fahadali.onemusic.ui.library

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.glideToTop
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.common.standBetween
import com.fahadali.onemusic.ui.detail.FloatingPageBar
import com.fahadali.onemusic.ui.library.delete.SongDeletion
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import com.fahadali.onemusic.ui.shell.PageTop
import com.fahadali.onemusic.ui.shell.TabPillStrip
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The two tabs of an artist's page on this phone, as One UI 9.5 has them (layout activity_artist): their songs by album, and their albums as
 * a grid, swiped between. The names stand in a row under the bar, each with how much there is.
 *
 * The row goes up with the list, unchanged. Once it has reached the bar it is gone, and in the same frame the two names stand in the bar on a
 * pill of glass, in place of the artist's ([FloatingPageBar.tabs]); on the way down it is the other way round. Between the pages the row is
 * as far as each of the two lists says.
 *
 * The songs' list ([songs]) is the page's own ([DetailFragment], [page]); the albums' is all here, with its view model, menus and selection.
 * [floor]: the mini player, down to which the page can be seen.
 */
class ArtistTabs(
    private val page: Fragment,
    private val frame: ToolbarLayout,
    floor: View,
    private val key: String,
    saved: Bundle?,
) {
    private val activity = page.requireActivity()
    private val pager: ViewPager2 = frame.findViewById(R.id.artist_pager)
    private val row: TabPillStrip = frame.findViewById(R.id.artist_tabs)
    private val inBar = TabPillStrip(activity)
    private val held = FrameLayout(activity)
    val songs: RecyclerView = list(R.id.library_list)
    private val albums: RecyclerView = list(R.id.artist_albums)
    private val lists = listOf(songs, albums)
    private val noAlbums = EmptyStateView(activity).apply {
        bind(R.string.empty_albums_title, R.string.empty_albums_text)
        isVisible = false
    }
    private val pages = Pages(
        listOf(
            songs,
            FrameLayout(activity).apply {
                addView(albums)
                addView(noAlbums, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            },
        ),
    )

    private val model: LibraryListViewModel =
        ViewModelProvider(page, LibraryPages.factory(ListTarget.OfArtistAlbums(key)))["albums", LibraryListViewModel::class.java]
    private val menus = LibraryMenus(activity, model, pageKey = key)
    private val albumView = LibraryListView(albums, index = null, listener = Albums())
    private lateinit var actions: ListActions

    private var name = ""
    private var counts = listOf(0, 0)
    private var barRoom = 0
    private var at = 0
    private var toNext = 0f
    private var up = false
    private var locked = false

    init {
        pager.adapter = pages
        // Both are laid out: a swipe never waits, and the row knows where each of them stands.
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                at = position
                toNext = positionOffset
            }
        })
        val names = listOf(R.string.tab_tracks, R.string.tab_albums)
        row.setupWithPager(pager) { i -> activity.getString(R.string.page_tab_count, activity.getString(names[i]), counts[i]) }
        row.shares = true
        inBar.setupWithPager(pager) { i -> activity.getString(names[i]) }
        for (strip in listOf(row, inBar)) strip.onReselect = { i -> lists[i].glideToTop() }
        noAlbums.standBetween(row, floor) {}
        val res = activity.resources
        val inner = res.getDimensionPixelSize(R.dimen.header_bar_inner)
        held.updatePaddingRelative(start = inner, end = inner)
        held.addView(inBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        held.isVisible = false
        frame.toolbar.addView(
            held,
            Toolbar.LayoutParams(Toolbar.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.header_bar_height), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = res.getDimensionPixelSize(R.dimen.header_side)
                marginEnd = res.getDimensionPixelSize(R.dimen.header_side)
            },
        )
        albumView.restoreScroll(saved?.getIntArray(KEY_ALBUMS_AT))
        row.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private val look = ViewTreeObserver.OnPreDrawListener { place() }
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnPreDrawListener(look)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnPreDrawListener(look)
        })
    }

    private fun list(id: Int): RecyclerView =
        (activity.layoutInflater.inflate(R.layout.page_artist_list, pager, false) as RecyclerView).also { it.id = id }

    /** Whether the albums are the tab that is open. */
    val onAlbums: Boolean get() = pager.currentItem == ALBUMS

    /** The albums' selection has the page's own bar and dialog ([bar], [deletion]). */
    fun start(bar: SelectionBar, deletion: SongDeletion) {
        val owner = page.viewLifecycleOwner
        actions = ListActions(activity, model, albumView, bar, deletion, owner)
        albumView.onDragSelect = { actions.onToggle(it) }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.ui.collect { ui ->
                        val ready = ui as? ListUi.Ready ?: return@collect
                        albumView.submit(ready.model)
                        noAlbums.isVisible = ready.model.isEmpty
                    }
                }
                launch { model.eventFlow.collect { actions.onEvent(it, menus) } }
                launch { actions.follow() }
            }
        }
    }

    fun detach() {
        if (::actions.isInitialized) actions.detach()
    }

    fun save(out: Bundle) = out.putIntArray(KEY_ALBUMS_AT, albumView.scrollPosition())

    fun setAccess(allowed: Boolean) = model.setAccess(allowed)

    /** The page's [artist]: their name for the bar, and how much each tab has. */
    fun show(artist: LibraryGroup) {
        name = artist.title
        if (up) frame.setTitle("")
        val now = listOf(artist.songCount, artist.albumCount)
        if (now == counts) return
        counts = now
        // The rows of names hear it and write theirs again; the pages stay as they are.
        pages.notifyItemRangeChanged(0, pages.itemCount, COUNTED)
    }

    /** The lists show, or something stands in their place (the spinner, an artist no longer there). */
    fun present(on: Boolean) {
        pager.present(on)
        place()
    }

    /** While songs are looked for or something is selected: no other tab, and the names out of the bar, which has that to say. */
    fun lock(on: Boolean) {
        locked = on
        pager.isUserInputEnabled = !on
        for (strip in listOf(row, inBar)) strip.setTabsEnabled(!on)
    }

    /** The songs are looked through ([DetailFragment]'s Filter), so theirs is the tab. */
    fun openSongs() = pager.setCurrentItem(SONGS, true)

    fun startSelection() = model.startSelection()

    /** The bar takes [room] at the top of the screen, and the row of names the rest over the lists. Returns the room of the lists. */
    fun setTopRoom(room: Int): Int {
        barRoom = room
        val whole = room + activity.resources.getDimensionPixelSize(R.dimen.header_tab_row)
        albumView.setTopRoom(whole)
        return whole
    }

    fun setBottomRoom(room: Int) = albumView.setBottomRoom(room)

    /** The names stand in the bar's glass once they are there. */
    fun on(bar: FloatingPageBar?) {
        bar?.tabs = held
    }

    /** How far the lists are from their top, up to [range]. */
    fun scrolled(range: Int): Int {
        val whole = range.coerceAtLeast(travel())
        val here = PageTop.offsetOf(lists[at], whole)
        val next = if (toNext > 0f && at < lists.lastIndex) PageTop.offsetOf(lists[at + 1], whole) else here
        return (here + (next - here) * toNext).roundToInt().coerceAtMost(range)
    }

    private val here = IntArray(2)

    /** How far the row goes until its words are level with the bar's buttons. */
    private fun travel(): Int {
        if (row.height == 0) return 0
        val toolbar = frame.toolbar
        toolbar.getLocationInWindow(here)
        val line = here[1] + toolbar.height / 2
        row.getLocationInWindow(here)
        val rest = here[1] - row.translationY.roundToInt() + barRoom + row.height / 2
        return (rest - line).coerceAtLeast(1)
    }

    /** Puts the row where the lists are, or its names into the bar. False: the bar was laid out anew for that, and is drawn after. */
    private fun place(): Boolean {
        if (row.height == 0 || barRoom == 0) return true
        val travel = travel()
        val gone = scrolled(travel)
        val level = gone >= travel
        val shows = pager.isVisible && !level
        if (row.isVisible != shows) row.visibility = if (shows) View.VISIBLE else View.INVISIBLE
        val y = (barRoom - gone).toFloat()
        if (row.translationY != y) row.translationY = y
        val now = level && pager.isVisible && !locked
        if (now == up) return true
        up = now
        held.isVisible = now
        frame.setTitle(if (now) "" else name)
        return false
    }

    /** The two pages of the pager: made once, and never made again. */
    private class Pages(private val pages: List<View>) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = pages.size
        override fun getItemViewType(position: Int) = position
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val page = pages[viewType]
            (page.parent as? ViewGroup)?.removeView(page)
            page.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.MATCH_PARENT)
            return object : RecyclerView.ViewHolder(page) {}
        }
    }

    /** What the albums do. */
    private inner class Albums : LibraryListAdapter.Listener {
        override fun onSong(item: LibraryItem.SongRow) = Unit
        override fun onGroup(group: LibraryGroup, view: View) = DetailFragment.open(activity, group.key)
        override fun onMore(item: LibraryItem, anchor: View) = menus.showMore(item, anchor)
        override fun onSort(anchor: View) = menus.showSort(anchor)
        override fun onPlayAll(shuffle: Boolean) = Unit
        override fun onLongPress(item: LibraryItem, view: View): Boolean = !frame.isSearchMode && actions.onLongPress(item)
        override fun onToggle(item: LibraryItem) = actions.onToggle(item)
    }

    private companion object {
        const val SONGS = 0
        const val ALBUMS = 1
        const val KEY_ALBUMS_AT = "artist:albumsAt"
        val COUNTED = Any()
    }
}
