package com.fahadali.onemusic.ui.library

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.R
import com.fahadali.onemusic.AppGraph
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.youtube.LikeState
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import com.fahadali.onemusic.ui.library.list.PulledLibrary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.library.IcuLetters
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.BooleanKey
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ResourceText
import com.fahadali.onemusic.ui.library.list.SelectionState
import com.fahadali.onemusic.ui.library.list.SmartList
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.search.ResourceSearchText
import com.fahadali.onemusic.ui.search.SearchRecents
import kotlinx.coroutines.flow.map

/** How the library pages are made: which tab is which list, and their view models (built from the app's objects). */
object LibraryPages {

    /** The tabs that list the account's things among the phone's. */
    val ACCOUNT_TABS = setOf(ListTarget.Tab.FAVOURITES, ListTarget.Tab.PLAYLISTS, ListTarget.Tab.ALBUMS, ListTarget.Tab.ARTISTS)

    /** The list [tab] shows, if it is a library tab. */
    fun targetOf(tab: MainTab): ListTarget.OfTab? = when (tab) {
        MainTab.TRACKS -> ListTarget.OfTab(ListTarget.Tab.TRACKS)
        MainTab.ALBUMS -> ListTarget.OfTab(ListTarget.Tab.ALBUMS)
        MainTab.ARTISTS -> ListTarget.OfTab(ListTarget.Tab.ARTISTS)
        MainTab.FOLDERS -> ListTarget.OfTab(ListTarget.Tab.FOLDERS)
        MainTab.GENRES -> ListTarget.OfTab(ListTarget.Tab.GENRES)
        MainTab.COMPOSERS -> ListTarget.OfTab(ListTarget.Tab.COMPOSERS)
        MainTab.FAVORITES -> ListTarget.OfTab(ListTarget.Tab.FAVOURITES)
        MainTab.PLAYLISTS -> ListTarget.OfTab(ListTarget.Tab.PLAYLISTS)
        else -> null
    }

    /** The second way a tab can show its things: [key] says whether it does now, and the menu item that goes there and back. */
    class OtherView(val key: BooleanKey, @StringRes private val there: Int, @StringRes private val back: Int) {
        @StringRes
        fun label(now: Boolean): Int = if (now) back else there
    }

    /** The bar's "View as" for [tab]: Albums and Artists as a grid or a list, Folders as a tree or a list; null: it has one way only. */
    fun otherView(tab: MainTab?): OtherView? = when (tab) {
        MainTab.ALBUMS -> OtherView(Keys.ALBUMS_AS_GRID, R.string.view_as_grid, R.string.view_as_list)
        MainTab.ARTISTS -> OtherView(Keys.ARTISTS_AS_GRID, R.string.view_as_grid, R.string.view_as_list)
        MainTab.FOLDERS -> OtherView(Keys.FOLDERS_AS_TREE, R.string.view_as_tree, R.string.view_as_list)
        else -> null
    }

    /** The view model of a page listing [target]; songs played from a tab are named after [tab]'s label in the queue. */
    fun factory(target: ListTarget, tab: MainTab? = null): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!
            create(app, target, tab, SelectionState(createSavedStateHandle()))
        }
    }

    /** The account's likes and playlists as Favourites and Playlists show them (a like just taken off left out at once). */
    private fun pulledLibrary(graph: AppGraph): Flow<PulledLibrary> = combine(
        graph.onlineLibrary.state,
        graph.runtime.account.map { it is AccountState.SignedIn }.distinctUntilChanged(),
        graph.runtime.network.map { it != NetworkState.OFFLINE }.distinctUntilChanged(),
        LikeState.overrides.map { overrides -> overrides.filterValues { it == LikeStatus.INDIFFERENT || it == LikeStatus.DISLIKE }.keys }
            .distinctUntilChanged(),
    ) { library, signedIn, connected, unliked ->
        PulledLibrary.of(signedIn, connected, library.liked, library.playlists, library.fromCache, unliked, library.shelves)
    }

    private fun create(app: Application, target: ListTarget, tab: MainTab?, selection: SelectionState): LibraryListViewModel {
        val graph = app.graph
        val search = target == ListTarget.OfSearch
        // Songs played from the search page are named "Search" in the queue.
        val tabTitle = app.getString(if (search) R.string.action_search else tab?.labelRes ?: R.string.tab_tracks)
        return LibraryListViewModel(
            target = target,
            source = graph.librarySource,
            settings = graph.settings,
            // Made on the first build, off the main thread: the phone's alphabet index takes a moment to set up.
            lists = { LibraryLists(ResourceText(app.resources), IcuLetters()) },
            playback = graph.listPlayback,
            sourceTitle = { title -> title ?: tabTitle },
            userLists = graph.userLists,
            selection = selection,
            recents = if (search) SearchRecents.of(graph.searchHistory, graph.settings) else null,
            searchText = if (search) { { ResourceSearchText(app.resources) } } else null,
            onlineSearch = if (search) graph.onlineSongSearch else null,
            online = graph.runtime.network.map { it != NetworkState.OFFLINE },
            signedIn = graph.runtime.account.map { it is AccountState.SignedIn },
            pulled = if (target is ListTarget.OfTab && target.tab in ACCOUNT_TABS) {
                pulledLibrary(graph)
            } else {
                flowOf(PulledLibrary())
            },
            unlike = { song -> graph.likeSync.changed(song, favourite = false) },
            cached = { id -> graph.offlineReady.isReady(id) },
            syncPulled = graph::syncOnlineLibrary,
            downloaded = if (target == ListTarget.OfTab(ListTarget.Tab.PLAYLISTS) || target == ListTarget.OfSmart(SmartList.DOWNLOADED) || search) {
                graph.downloadsPort.snapshot.map { SmartList.downloaded(it) }
            } else {
                flowOf(emptyList())
            },
            // The songs that play offline and the albums and playlists downloaded whole: read only offline, by the pages that dim.
            offlineReady = kotlinx.coroutines.flow.combine(graph.offlineReady.readyIds, graph.downloadsPort.snapshot) { ids, snapshot ->
                val whole = snapshot.collections.values.filter { c -> c.songIds.isNotEmpty() && c.songIds.all(snapshot::isDownloaded) }
                if (whole.isEmpty()) ids else ids + whole.map { it.id.removePrefix("VL") } + whole.map { it.id }
            },
            alsoReady = if (target == ListTarget.OfSmart(SmartList.DOWNLOADED)) graph.offlineLists.alsoReady else flowOf(emptyList()),
            alsoText = com.fahadali.onemusic.ui.downloads.ResourceAlsoReadyText(app.resources),
        )
    }
}
