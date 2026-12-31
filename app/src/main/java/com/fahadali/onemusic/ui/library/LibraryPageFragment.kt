package com.fahadali.onemusic.ui.library

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.ui.common.glideToTop
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.library.delete.SongDeletion
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.PlayAllPage
import com.fahadali.onemusic.ui.shell.TabPageFragment
import com.fahadali.onemusic.ui.shell.keepUnder
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.widget.AutoHideIndexScrollView
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A library tab of the main screen: Tracks, Albums, Artists, Folders, Genres, Composers, Favourites or Playlists ([tab]), laid out as One
 * UI 9.5's music lays out its lists. The line above the list has the sort (its menu: the tab's sorts, Reverse order where it applies, and
 * on Favourites "Only songs on this phone"), then Shuffle and Play. Albums are a grid, Artists and Folders a list, until the bar's More
 * options says otherwise ([LibraryPages.otherView]).
 *
 * A song row plays the list from it; an album, artist, folder or playlist opens its page. Every row has its More options; a long press
 * starts selection mode ([ListActions]). Playlists starts with the smart playlists' cards; New playlist is the plus in the bar.
 *
 * The phone's own tabs show the page's Allow state without the music permission; Favourites and Playlists show what they keep either
 * way (songs not on the phone greyed). Everything the list shows is built off the main thread ([LibraryListViewModel]).
 */
class LibraryPageFragment : TabPageFragment(), PlayAllPage, LibraryListAdapter.Listener {

    private val target: ListTarget get() = LibraryPages.targetOf(tab) ?: ListTarget.OfTab(ListTarget.Tab.TRACKS)

    private val viewModel: LibraryListViewModel by viewModels { LibraryPages.factory(target, tab) }

    override val layoutRes: Int get() = R.layout.fragment_library

    private var listView: LibraryListView? = null
    private var menus: LibraryMenus? = null
    private var actions: ListActions? = null
    private var access = Access.ALLOWED

    /** Under this name a folder's page opened from here says that it hid its folder: the tab offers Undo. */
    private val hiddenFolder: String get() = "hidden:${tab.id}"

    private val deletion = SongDeletion(this, { context }) { deleted, failed -> actions?.onDeleted(deleted, failed) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val list = view.findViewById<RecyclerView>(R.id.library_list)
        val index = view.findViewById<AutoHideIndexScrollView>(R.id.library_index)
        val listView = LibraryListView(list, index, this, host?.rowPool, artistGrid = tab == MainTab.ARTISTS, closesUpLater = tab != MainTab.PLAYLISTS)
        this.listView = listView
        menus = LibraryMenus(requireActivity(), viewModel)
        val actions = ListActions(requireActivity(), viewModel, listView, host?.selectionBar, deletion, viewLifecycleOwner)
        this.actions = actions
        listView.onDrop = viewModel::saveOrder
        listView.onDragSelect = { actions.onToggle(it) }
        // Beside the side menu the tabs do not take sideways swipes: the rows can.
        if (resources.configuration.smallestScreenWidthDp >= LARGE_SCREEN_DP) listView.onSwipe = { row, next -> viewModel.addToQueue(row.song, next) }
        listView.restoreScroll(host?.takeScroll(tab))
        followTop(list)
        listView.followDownloads(viewLifecycleOwner, requireContext().graph.downloadMarks)
        followRefresh(view)
        // Favourites and Playlists show what they keep without the music permission.
        if (!target.needsAccess) viewModel.setAccess(true)

        DetailFragment.onHiddenFolder(this, hiddenFolder, ::offerUndoHide)

        val client = requireContext().graph.playbackClient
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.ui.collect(::render) }
                launch {
                    client.snapshot.map { it.current?.videoId to it.playWhenReady }.distinctUntilChanged().collect { (id, on) -> listView.setPlaying(id, on) }
                }
                launch { viewModel.eventFlow.collect { actions.onEvent(it, menus) } }
                launch { actions.follow() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The listening history may have grown while the page was away.
        viewModel.refreshSmart()
        // Settings > Manage playlists opened this tab: it starts in selection mode (rename, reorder, delete).
        if (host?.takeSelectRequest(tab) == true) viewModel.startSelection()
    }

    /** The songs played most may be others by now. */
    override fun onUncovered() = viewModel.refreshSmart()

    override fun onDestroyView() {
        listView?.let { host?.rememberScroll(tab, it.scrollPosition()) }
        actions?.detach()
        super.onDestroyView()
        listView = null
        menus = null
        actions = null
    }

    override fun onAccess(access: Access) {
        this.access = access
        viewModel.setAccess(access == Access.ALLOWED)
        render(viewModel.ui.value)
    }

    override fun onBottomRoom(room: Int) {
        listView?.setBottomRoom(room)
    }

    override fun onTopRoom(room: Int) {
        listView?.setTopRoom(room)
        val view = view ?: return
        view.findViewById<SwipeRefreshLayout>(R.id.library_refresh).keepUnder(room)
    }

    override fun scrollToTop(scroll: NestedScrollView) {
        val listView = listView
        if (listView != null && listView.isShown) listView.list.glideToTop() else super.scrollToTop(scroll)
    }

    override fun playAll(): Boolean = viewModel.playAll(shuffle = false)

    private fun render(ui: ListUi) {
        val view = view ?: return
        val listView = listView ?: return
        val allowed = access == Access.ALLOWED || !target.needsAccess
        val ready = ui as? ListUi.Ready
        // Playlists always has its smart playlists: the list shows even with no playlist of the user's.
        val playlists = tab == MainTab.PLAYLISTS
        val showList = allowed && ready != null && (!ready.model.isEmpty || (playlists && ready.model.items.isNotEmpty()))
        // The library is read in a moment: until then the page is blank, as One UI's tabs are, and says nothing of what is or is not there.
        val loading = allowed && ui == ListUi.Loading
        if (ready != null) listView.submit(ready.model)
        listView.list.isVisible = showList
        view.findViewById<View>(R.id.library_refresh).present(showList)
        view.findViewById<View>(R.id.page_scroll).present(!showList && !loading)
        host?.setTabPlayable(tab, showList && ready.model.songs.isNotEmpty())
    }

    /**
     * The tabs that list the account's things ([LibraryPages.ACCOUNT_TABS]): pulled down, the account's library is pulled again (signed in only); the spinner shows until the pull
     * is done.
     */
    private fun followRefresh(view: View) {
        val refresh = view.findViewById<SwipeRefreshLayout>(R.id.library_refresh)
        if (LibraryPages.targetOf(tab)?.tab !in LibraryPages.ACCOUNT_TABS) return
        val graph = requireContext().graph
        var pulling = false
        refresh.setOnRefreshListener {
            pulling = true
            viewModel.refreshOnline()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { graph.runtime.account.collect { refresh.isEnabled = it is AccountState.SignedIn } }
                launch {
                    graph.onlineLibrary.state.map { it.loading }.distinctUntilChanged().collect { loading ->
                        if (!loading && pulling) {
                            pulling = false
                            refresh.isRefreshing = false
                        }
                    }
                }
            }
        }
    }

    override fun onSong(item: LibraryItem.SongRow) = viewModel.play(item)

    override fun onGroup(group: LibraryGroup, view: View) {
        group.online?.let { return OnlineDetailFragment.open(requireActivity(), OnlineTarget.of(it, group.title, group.artUri)) }
        DetailFragment.open(requireActivity(), group.key, hiddenFolder)
    }

    override fun onPlaylist(row: LibraryItem.PlaylistRow) {
        // A playlist of the account's opens its YouTube Music page (offline: the kept copy, or the page says it is not there).
        val online = row.online
        if (online != null) {
            OnlineDetailFragment.open(requireActivity(), OnlineTarget.of(online, row.title, row.arts.firstOrNull()))
            return
        }
        DetailFragment.open(requireActivity(), row.key)
    }

    override fun onNewPlaylist() {
        actions?.newPlaylist()
    }

    override fun onMore(item: LibraryItem, anchor: View) {
        menus?.showMore(item, anchor)
    }

    override fun onSort(anchor: View) {
        menus?.showSort(anchor)
    }

    override fun onPlayAll(shuffle: Boolean) {
        viewModel.playAll(shuffle)
    }

    override fun onLongPress(item: LibraryItem, view: View): Boolean = actions?.onLongPress(item) ?: false

    override fun onToggle(item: LibraryItem) {
        actions?.onToggle(item)
    }

    override fun onStartDrag(holder: RecyclerView.ViewHolder) {
        actions?.onStartDrag(holder)
    }

    override fun onHeaderDownload(header: LibraryItem.Header, anchor: View) {
        actions?.onHeaderDownload(header, anchor, getString(R.string.tab_favorites))
    }

    private fun offerUndoHide(path: String) {
        val anchor = listView?.list ?: view ?: return
        Snackbar.make(anchor, R.string.folder_hidden, Snackbar.LENGTH_LONG)
            .setAction(R.string.queue_undo) { viewModel.showFolder(path) }
            .aboveFloating(anchor)
            .show()
    }

    companion object {
        private const val LARGE_SCREEN_DP = 600
        fun newInstance(tab: MainTab) = LibraryPageFragment().apply { arguments = bundleOf(ARG_TAB to tab.id) }
    }
}
