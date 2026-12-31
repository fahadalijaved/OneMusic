package com.fahadali.onemusic.ui.search

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.search.SearchTarget
import com.fahadali.onemusic.engine.search.target
import com.fahadali.onemusic.engine.search.toSong
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.browse.BrowseKind
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.RowDividers
import com.fahadali.onemusic.ui.common.glideToTop
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.LibraryPages
import com.fahadali.onemusic.ui.library.ListActions
import com.fahadali.onemusic.ui.library.delete.SongDeletion
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.shelf.CardAdapter
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shelf.ShelfKit
import com.fahadali.onemusic.ui.shell.TabHost
import com.fahadali.onemusic.ui.youtube.CardActions
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import com.fahadali.onemusic.ui.shell.TabPillStrip
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The search page: shown over the main screen's tabs while its toolbar is in search mode ([SearchHost] passes on what is typed).
 *
 * - Nothing typed: the recent searches (tap one to search again, play it or open its page; remove one, or Clear all), and the Browse
 *   group (Charts, Moods & genres, New releases).
 * - Typing: the phone's best 3 matches, then YouTube Music's suggestions (a tap searches, the arrow puts the words in the field).
 * - Searched for (the keyboard's search key, a suggestion, a recent search; or straight away offline): sub-tabs under the field
 *   (All · On this phone · Songs · Videos · Albums · Artists · Playlists · Folders · Your library), the last one chosen kept. All shows
 *   the top result and a few of each kind, with an arrow to the rest; a YouTube Music tab pages on as its end comes into view. Offline the tabs that
 *   need YouTube Music are greyed and a caption says only the phone is searched.
 *
 * A song, page or result tapped, or the words searched for, go into the recent searches. Rows play, open and have their More options
 * as on the tabs ([LibraryMenus], [CardActions] for YouTube Music's albums, artists and playlists). Everything is built off the main
 * thread ([LibraryListViewModel] with [ListTarget.OfSearch]).
 */
class SearchFragment : Fragment(R.layout.fragment_search), LibraryListAdapter.Listener {

    /** The screen that holds the search page: its search field. */
    interface SearchHost {
        /** Puts [text] in the search field (a recent search or a suggestion tapped), as if typed. */
        fun showQuery(text: String)
    }

    private val viewModel: LibraryListViewModel by viewModels { LibraryPages.factory(ListTarget.OfSearch) }

    private val host: TabHost? get() = activity as? TabHost

    private var listView: LibraryListView? = null
    private var menus: LibraryMenus? = null
    private var actions: ListActions? = null
    private var cardActions: CardActions? = null
    private var filters: TabPillStrip? = null
    private var shownFilters: List<SearchFilter> = emptyList()
    private var empty: EmptyStateView? = null

    /** The one line in the middle of the page when there is nothing: no results, no recent searches. */
    private var line: TextView? = null
    /** What the results on screen are for; kept with the search, so a fold does not take them back to the top. */
    private var shownKey: Triple<String, Boolean, SearchFilter>?
        get() = viewModel.shownKey
        set(value) {
            viewModel.shownKey = value
        }

    /** The arrow over a kind of the phone's results was tapped: its heading comes to the top once every result shows. */
    private var headingDue: String? = null

    private val deletion = SongDeletion(this, { context }) { deleted, failed -> actions?.onDeleted(deleted, failed) }

    /** The words being searched for now. */
    val query: String get() = viewModel.search.value.query

    /** The words typed changed (they are searched for once submitted). */
    fun setQuery(text: String) {
        if (text == viewModel.search.value.query) return
        viewModel.setQuery(text)
    }

    /** The keyboard's search key: the words are searched for, and go into the recent searches. */
    fun submitQuery(text: String) {
        setQuery(text)
        viewModel.submit()
        listView?.list?.scrollToPosition(0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // After the process was ended in the background: the words come back with the page (the field gets them from here).
        savedInstanceState?.getString(KEY_QUERY)?.let {
            if (viewModel.search.value.query.isEmpty()) {
                viewModel.setQuery(it)
                if (savedInstanceState.getBoolean(KEY_SUBMITTED)) viewModel.submit()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_QUERY, viewModel.search.value.query)
        outState.putBoolean(KEY_SUBMITTED, viewModel.search.value.submitted)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val list = view.findViewById<RecyclerView>(R.id.library_list)
        val listView = LibraryListView(list, null, this, host?.rowPool, still = true)
        // The shelves of All (albums, artists, playlists) share the screen's cards.
        listView.adapter.shelfKit = ShelfKit(host?.cardPool ?: CardAdapter.newPool())
        this.listView = listView
        listView.onSwipe = { row, next -> viewModel.addToQueue(row.song, next) }
        listView.followDownloads(viewLifecycleOwner, requireContext().graph.downloadMarks)
        menus = LibraryMenus(requireActivity(), viewModel)
        actions = ListActions(requireActivity(), viewModel, listView, null, deletion, viewLifecycleOwner)
        cardActions = CardActions(requireActivity(), getString(R.string.action_search))
        empty = view.findViewById(R.id.search_empty)
        line = view.findViewById<TextView>(R.id.search_line).also { line ->
            (line.parent as View).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeLine() }
        }
        // A suggestion is words alone: the line under it starts where they do.
        list.addItemDecoration(
            RowDividers(requireContext(), listView.adapter::wordsDividerBelow).apply {
                setDividerInsetStart(resources.getDimensionPixelSize(R.dimen.track_row_padding_start))
                setDividerInsetEnd(resources.getDimensionPixelSize(R.dimen.search_divider_end))
            },
        )
        filters = view.findViewById<TabPillStrip>(R.id.search_filters).apply {
            onReselect = { listView.list.glideToTop() }
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                // One UI: the keyboard goes down when the results are scrolled.
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) hideKeyboard()
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0) askForMoreIfNear()
            }
        })

        val client = requireContext().graph.playbackClient
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.ui.collect(::render) }
                launch { client.snapshot.map { it.current?.videoId to it.playWhenReady }.distinctUntilChanged().collect { (id, on) -> listView.setPlaying(id, on) } }
                launch { viewModel.eventFlow.collect { event -> actions?.onEvent(event, menus) } }
                launch {
                    // Keep recent searches and their remove buttons out of the floating controls' touch area.
                    val gap = resources.getDimensionPixelSize(R.dimen.page_bottom_room)
                    listView.setBottomRoom(gap)
                    host?.pageBottomRoom?.collect { room ->
                        view.updatePadding(bottom = room)
                    }
                }
                launch { host?.musicAccess?.collect { render(viewModel.ui.value) } }
            }
        }
    }

    override fun onDestroyView() {
        actions?.detach()
        super.onDestroyView()
        listView = null
        menus = null
        actions = null
        cardActions = null
        filters = null
        empty = null
        line = null
        shownFilters = emptyList()
        headingDue = null
    }

    private fun chooseFilter(filter: SearchFilter) {
        if (viewModel.search.value.filter == filter) return
        viewModel.setFilter(filter)
        listView?.list?.scrollToPosition(0)
    }


    private fun render(ui: ListUi) {
        val listView = listView ?: return
        val ready = ui as? ListUi.Ready ?: return
        val summary = ready.search ?: return
        listView.adapter.highlight = summary.query.takeIf { it.isNotBlank() }
        // New words, a tab or the step from typing to results start at the top; so do rows coming in above the first one shown
        // while the list is at its top (the list would otherwise keep that row on screen and open part way down).
        val key = Triple(summary.query, summary.typing, summary.shown)
        val layout = listView.list.layoutManager as? LinearLayoutManager
        val toTop = key != shownKey || layout?.findFirstCompletelyVisibleItemPosition()?.let { it <= 0 } == true
        shownKey = key
        // A short first page shows its spinner without any scrolling: the next page is asked for once it is on screen.
        listView.submit(ready.model) {
            val heading = headingDue?.let { due -> ready.model.items.indexOfFirst { it is LibraryItem.Section && it.label == due } } ?: -1
            if (heading >= 0 && summary.shown == SearchFilter.PHONE) {
                headingDue = null
                layout?.scrollToPositionWithOffset(heading, 0)
            } else if (toTop) {
                listView.list.scrollToPosition(0)
            }
            askForMoreIfNear()
        }
        val typed = summary.query.isNotBlank()
        val found = typed && summary.hasResults
        // No recent searches and nothing else to show either.
        val hint = (ready.model.items.singleOrNull() as? LibraryItem.Caption)?.takeIf { it.alone && !typed }
        // Nothing moves here while words are typed, as in One UI 9.5: what is found is there, and what is not is gone.
        listView.list.isVisible = if (typed) found else hint == null
        showFilters(if (typed && !summary.typing) summary.filters else emptyList(), summary.disabled, summary.shown)
        val noAccess = host?.musicAccess?.value != Access.ALLOWED
        val nothing = typed && !found
        line?.let {
            val said = if (nothing) getString(R.string.search_no_results).takeIf { !noAccess } else hint?.text
            if (said != null) it.text = said
            it.isVisible = said != null
            placeLine()
        }
        val empty = empty ?: return
        empty.present(nothing && noAccess)
        if (nothing && noAccess) {
            empty.bind(R.string.search_no_results, R.string.search_no_access)
            empty.setAction(R.string.action_allow) { host?.requestMusicAccess() }
        }
    }

    /** The line a little over the middle of what shows between the page's top and the floating bars, over at most three quarters of its width. */
    private fun placeLine() {
        val line = line ?: return
        val page = line.parent as View
        if (page.width == 0) return
        val widest = (page.width * LINE_WIDTH).toInt()
        if (line.maxWidth != widest) line.maxWidth = widest
        val free = page.height - line.height
        line.translationY = (free * LINE_BIAS).coerceAtLeast(0f)
    }

    /** The tab strip: [wanted] as tabs, [shown] open; none while typing or with nothing typed, nor offline, where only the phone answers. */
    private fun showFilters(wanted: List<SearchFilter>, disabled: Set<SearchFilter>, shown: SearchFilter) {
        val strip = filters ?: return
        val open = wanted.filter { it !in disabled }
        strip.isVisible = open.size > 1
        val index = open.indexOf(shown).coerceAtLeast(0)
        if (open != shownFilters) {
            shownFilters = open
            strip.setTabs(open.map { getString(ResourceSearchText.labelRes(it)) }, index) { chooseFilter(shownFilters[it]) }
        } else if (open.isNotEmpty()) {
            strip.choose(index)
        }
    }

    /** The next page of a YouTube Music tab, once its last rows (the spinner at its end) come into view. */
    private fun askForMoreIfNear() {
        val listView = listView ?: return
        val items = listView.adapter.items
        if (items.none { it.id == SearchLists.MORE_SPINNER_ID }) return
        val layout = listView.list.layoutManager as? LinearLayoutManager ?: return
        val last = layout.findLastVisibleItemPosition()
        if (last != RecyclerView.NO_POSITION && last >= items.size - MORE_WHEN_LEFT) viewModel.loadMoreOnline()
    }

    private fun hideKeyboard() {
        val window = activity?.window ?: return
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
    }

    /** [text] into the field and searched for (a suggestion or a recent search). */
    private fun search(text: String) {
        (activity as? SearchHost)?.showQuery(text)
        setQuery(text)
        viewModel.submit()
        hideKeyboard()
        listView?.list?.scrollToPosition(0)
    }

    private fun open(target: OnlineTarget) {
        val activity = activity ?: return
        OnlineDetailFragment.open(activity, target)
    }

    // The list's rows.

    override fun onSong(item: LibraryItem.SongRow) {
        viewModel.recordResult(item)
        viewModel.play(item)
    }

    override fun onGroup(group: LibraryGroup, view: View) {
        val row = viewModel.model?.items?.firstOrNull { it is LibraryItem.GroupRow && it.group.key == group.key }
        row?.let(viewModel::recordResult)
        DetailFragment.open(requireActivity(), group.key)
    }

    override fun onPlaylist(row: LibraryItem.PlaylistRow) {
        viewModel.recordResult(row)
        DetailFragment.open(requireActivity(), row.key)
    }

    override fun onOnline(row: LibraryItem.OnlineRow) {
        viewModel.recordResult(row)
        open(OnlineTarget.of(row.page.browseId, row.page.title, row.art))
    }

    override fun onTopResult(item: LibraryItem.TopResult, play: Boolean) {
        viewModel.recordResult(item)
        val song = item.song
        if (song != null) viewModel.playOne(song) else item.page?.let { open(OnlineTarget.of(it.browseId, it.title, item.art)) }
    }

    override fun onCard(card: ShelfCard, view: View) {
        when (val target = card.target) {
            is CardTarget.Page -> {
                viewModel.recordPage(target.target.browseId, card.title, card.subtitle, card.art)
                open(target.target)
            }
            is CardTarget.Play -> viewModel.playOne(target.song)
            else -> Unit
        }
    }

    override fun onCardMore(card: ShelfCard, anchor: View) {
        cardActions?.show(card, anchor)
    }

    override fun onMore(item: LibraryItem, anchor: View) {
        if (item is LibraryItem.OnlineRow) {
            val page = item.page
            val kind = if (page.type == com.fahadali.onemusic.engine.youtube.model.BrowseType.ARTIST) CardKind.CIRCLE else CardKind.SQUARE
            cardActions?.show(ShelfCard("card:${page.browseId}", kind, page.title, item.subtitle, item.art, CardTarget.Page(OnlineTarget.of(page.browseId, page.title, item.art))), anchor)
            return
        }
        menus?.showMore(item, anchor)
    }

    override fun onSuggestion(item: LibraryItem.Suggestion, fill: Boolean) {
        if (fill) (activity as? SearchHost)?.showQuery(item.text) else search(item.text)
    }

    override fun onLink(item: LibraryItem.Link) {
        val activity = activity ?: return
        val kind = when (SearchLink.valueOf(item.target)) {
            SearchLink.CHARTS -> BrowseKind.CHARTS
            SearchLink.MOODS -> BrowseKind.MOODS
            SearchLink.NEW_RELEASES -> BrowseKind.NEW_RELEASES
        }
        BrowsePageFragment.open(activity, kind, item.title)
    }

    override fun onRecent(item: LibraryItem.Recent) {
        when (val target = item.entry.target()) {
            is SearchTarget.Query -> search(target.text)
            is SearchTarget.Song -> {
                // A YouTube Music song cannot play offline unless it is kept on the phone: say so rather than fail.
                val song = item.entry.toSong()
                if (song != null && !online() && !requireContext().graph.offlineReady.isReady(song.videoId)) {
                    requireView().snack(R.string.ytm_not_available_offline)
                    return
                }
                viewModel.playRecent(item.entry)
            }
            is SearchTarget.Page -> {
                viewModel.recordResult(item)
                DetailFragment.open(requireActivity(), target.key)
            }
            is SearchTarget.Playlist -> {
                viewModel.recordResult(item)
                DetailFragment.open(requireActivity(), target.id)
            }
            is SearchTarget.Online -> {
                viewModel.recordResult(item)
                open(OnlineTarget.of(target.browseId, item.entry.title, item.entry.art))
            }
        }
    }

    private fun online(): Boolean = requireContext().graph.runtime.network.value != NetworkState.OFFLINE

    override fun onRemoveRecent(item: LibraryItem.Recent) = viewModel.removeRecent(item.entry)

    override fun onSectionAction(item: LibraryItem.SectionAction) {
        val filter = item.filter ?: return viewModel.clearRecents()
        // One kind of the phone's results: there they all are, with this one's heading at the top.
        headingDue = item.label.takeIf { filter == SearchFilter.PHONE && it != getString(R.string.search_on_phone) }
        chooseFilter(filter)
    }

    override fun onStatusAction(item: LibraryItem.Status) = viewModel.retryOnline(more = item.id == SearchLists.MORE_STATUS_ID)

    // No sort, header or selection on the search page.
    override fun onSort(anchor: View) = Unit
    override fun onPlayAll(shuffle: Boolean) = Unit

    companion object {

        const val TAG = "search"

        /** How far down the free room the page's one line stands, and how wide it gets. */
        private const val LINE_BIAS = 0.47f
        private const val LINE_WIDTH = 0.75f
        private const val KEY_QUERY = "search:query"
        private const val KEY_SUBMITTED = "search:submitted"

        /** The next page is asked for when this many rows or fewer are left below the last one on screen. */
        private const val MORE_WHEN_LEFT = 4
    }
}
