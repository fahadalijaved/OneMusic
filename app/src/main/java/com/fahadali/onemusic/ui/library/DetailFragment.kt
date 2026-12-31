package com.fahadali.onemusic.ui.library

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.widget.SearchView
import androidx.core.os.bundleOf
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.open.HomeShortcuts
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.common.runToEdges
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.downloads.AlsoReady
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.library.delete.SongDeletion
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.ListUi
import com.fahadali.onemusic.ui.library.smart.SmartPlaylistFragment
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shelf.PinItem
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.openPage
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The page of an album, an artist, a folder, a genre or a composer on this phone, of a playlist or of a smart playlist ([KEY]: a
 * library group key, a playlist id or a smart playlist's key; [ListTarget.of]).
 *
 * An album and a playlist of the user's open on their header ([DetailHeaderView]): the cover, the name, the artist (whose page it opens),
 * an album's year and length, how many songs a playlist has. Upright it is in the bar, which closes as the list scrolls and has the name then;
 * sideways it stands beside the list. An artist has two tabs under the bar ([ArtistTabs]). Every other page has only its name in the bar, a
 * smart playlist with how many songs it has under it.
 *
 * Then a line with Shuffle and Play, and the songs: an album's by disc and track number, with More by the artist after them; an artist's by
 * album. Most played has the artist and the album played most over them, as cards.
 *
 * The bar's menu: Add to playlist and Select; a playlist's Edit (selection with drag handles), Rename, Delete playlist and Remove
 * songs not on this phone (one that fills itself has Edit rules instead of Edit); a folder's Hide folder (the page closes and what it was opened from offers Undo, [onHiddenFolder]).
 * A long press starts selection mode ([ListActions]).
 *
 * The page follows the library and the playlists: a song added or removed shows at once, and if the page's subject is gone it says so.
 */
class DetailFragment : OpenedPage(PageAddress.Kind.LIBRARY), LibraryListAdapter.Listener {

    private val key: String get() = requireArguments().getString(KEY).orEmpty()

    private val target: ListTarget by lazy { ListTarget.of(key) }

    private val viewModel: LibraryListViewModel by viewModels { LibraryPages.factory(target) }

    private var listView: LibraryListView by ofView()
    private var menus: LibraryMenus by ofView()
    private var empty: EmptyStateView by ofView()
    private var actions: ListActions by ofView()

    /** The page's header; null where it has none ([hasHeader]). */
    private var header: DetailHeaderView? = null

    /** An artist's two tabs; null on every other page. */
    private var tabs: ArtistTabs? = null
    private var shown: ListUi.Ready? = null

    private val deletion = SongDeletion(this, { context }) { deleted, failed -> if (view != null) actions.onDeleted(deleted, failed) }

    private val isArtist: Boolean get() = target is ListTarget.OfGroup && LibraryGroups.kindOf(key) == GroupKind.ARTIST

    override val layout: Int get() = if (isArtist) R.layout.activity_artist else R.layout.activity_detail

    override fun onPage(view: View, saved: Bundle?) {
        val activity = requireActivity()
        val owner = viewLifecycleOwner
        shown = null
        goneItems = emptyList()
        empty = view.findViewById(R.id.detail_empty)
        header = if (!hasHeader(key)) null else (LayoutInflater.from(activity).inflate(R.layout.view_detail_header, null) as DetailHeaderView).also {
            it.onSubtitle = { shown?.page?.subtitleKey?.let { key -> open(activity, key) } }
            if (target is ListTarget.OfPlaylist) it.coverGlyph = R.drawable.ic_playlist_outline
        }
        val tabs = if (isArtist) ArtistTabs(this, frame, pages.miniPlayer, key, saved) else null
        this.tabs = tabs
        val list = tabs?.songs ?: view.findViewById(R.id.library_list)
        frame.runToEdges()
        listView = LibraryListView(list, index = null, listener = this)
        chrome.keepInView(empty)
        chrome.attachHeader(header, saved)
        if (tabs == null) {
            chrome.floatBar(list, setTopRoom = listView::setTopRoom)
        } else {
            val songs = listView
            chrome.floatBar(null, scrolled = tabs::scrolled) { room -> songs.setTopRoom(tabs.setTopRoom(room)) }
            tabs.on(chrome.floatingBar)
            listView.restoreScroll(saved?.getIntArray(KEY_SONGS_AT))
        }
        menus = LibraryMenus(activity, viewModel, pageKey = key)
        val selectionBar = selectWith { on ->
            // The bar shows "N selected" and All: the header's picture and name make way.
            if (on && header != null) frame.setExpanded(false, true)
            tabs?.lock(on)
        }
        actions = ListActions(activity, viewModel, listView, selectionBar, deletion, owner)
        tabs?.start(selectionBar, deletion)
        listView.onDrop = viewModel::saveOrder
        val actions = actions
        listView.onDragSelect = { actions.onToggle(it) }
        // Between tabs a sideways drag goes to the other one.
        if (tabs == null) listView.onSwipe = { row, next -> viewModel.addToQueue(row.song, next) }
        listView.followDownloads(owner, activity.graph.downloadMarks)
        onHiddenFolder(this, hiddenFolder, ::offerUndoHide)
        setupMenu()
        // Made again (folded, turned) with words in its filter: it opens with them, or has them once it shows.
        if (viewModel.filterNow.isNotEmpty()) if (isHidden) covered = true else frame.post { if (this.view === view) startFilter() }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.ui.collect(::render) }
                launch {
                    activity.graph.playbackClient.snapshot.map { it.current?.videoId to it.playWhenReady }.distinctUntilChanged().collect { (id, on) -> listView.setPlaying(id, on) }
                }
                launch { viewModel.eventFlow.collect(::onEvent) }
                launch { actions.follow() }
            }
        }
    }

    override fun onBottomRoom(room: Int) {
        listView.setBottomRoom(room)
        tabs?.setBottomRoom(room)
    }

    override fun save(out: Bundle) {
        chrome.save(out)
        tabs?.let {
            it.save(out)
            out.putIntArray(KEY_SONGS_AT, listView.scrollPosition())
        }
    }

    override fun playAll() {
        viewModel.playAll(shuffle = false)
    }

    override fun onStart() {
        super.onStart()
        // Not only once the page rests (onResume): it has its songs as it comes in.
        checkAccess()
        viewModel.refreshSmart()
        if (viewModel.fillsItself) requireContext().graph.smartPlaylists.soon()
    }

    override fun onResume() {
        super.onResume()
        checkAccess()
    }

    /** The permission may have been taken away in Android's settings meanwhile (pages of the phone's own music need it). */
    private fun checkAccess() {
        val allowed = Permissions.music(requireActivity(), requireContext().graph.device) == Access.ALLOWED
        viewModel.setAccess(allowed)
        tabs?.setAccess(allowed)
    }

    override fun onDestroyView() {
        // The selection itself is kept for the page made again.
        actions.detach()
        tabs?.detach()
        super.onDestroyView()
        header = null
        tabs = null
        shown = null
        goneItems = emptyList()
    }

    /** The words looked for are kept with the songs found; the field is there again with the page. */
    override fun onCovered() {
        super.onCovered()
        if (!frame.isSearchMode) return
        covered = true
        frame.endSearchMode()
    }

    override fun onUncovered() {
        viewModel.refreshSmart()
        if (!covered) return
        covered = false
        startFilter(typing = false)
    }

    /** The field is away while another page lies over this one. */
    private var covered = false

    private fun setupMenu() {
        val activity = requireActivity()
        onceBarIsSetUp {
            val toolbar = frame.toolbar
            val menu = toolbar.menu
            menu.add(Menu.NONE, R.id.menu_filter, 0, R.string.page_filter).apply {
                setIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_search)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            }
            if (viewModel.canSort) menu.add(Menu.NONE, R.id.menu_sort, 0, R.string.menu_sort)
            menu.add(Menu.NONE, R.id.menu_play_next, 1, R.string.menu_play_next)
            menu.add(Menu.NONE, R.id.menu_add_to_queue, 2, R.string.menu_add_to_queue)
            when (target) {
                is ListTarget.OfPlaylist -> {
                    menu.add(Menu.NONE, R.id.menu_edit, 3, R.string.menu_edit)
                    menu.add(Menu.NONE, R.id.menu_rules, 3, R.string.smart_edit).isVisible = false
                    menu.add(Menu.NONE, R.id.menu_rename, 4, R.string.menu_rename)
                    menu.add(Menu.NONE, R.id.menu_remove_missing, 5, R.string.menu_remove_missing).isVisible = false
                    menu.add(Menu.NONE, R.id.menu_delete_playlist, 7, R.string.menu_delete_playlist)
                }
                else -> {
                    menu.add(Menu.NONE, R.id.menu_add_to_playlist, 3, R.string.menu_add_to_playlist)
                    menu.add(Menu.NONE, R.id.menu_select, 4, R.string.menu_select)
                    if (isFolder(address)) menu.add(Menu.NONE, R.id.menu_hide_folder, 5, R.string.menu_hide_folder)
                }
            }
            if (HomeShortcuts.canPin(activity)) menu.add(Menu.NONE, R.id.menu_add_to_home, 6, R.string.menu_add_to_home)
            pinItem = PinItem.add(menu, 6, activity, key)
            shown?.let(::updateMenu)
            toolbar.setOnMenuItemClickListener(::onMenuItem)
        }
    }

    /** The bar's search field filters the page's songs; Back (or clearing it) shows them all again. [typing]: with the keyboard. */
    private fun startFilter(typing: Boolean = true) {
        tabs?.openSongs()
        frame.startSearchMode(
            object : ToolbarLayout.SearchModeListener {
                override fun onSearchModeToggle(searchView: SearchView, isActive: Boolean) {
                    tabs?.lock(isActive)
                    if (isActive) {
                        searchView.queryHint = getString(R.string.page_filter_hint)
                        if (header != null) frame.post { if (view != null && frame.isSearchMode) frame.setExpanded(false, true) }
                        val words = viewModel.filterNow
                        if (words.isNotEmpty() && searchView.query.toString() != words) searchView.setQuery(words, false)
                        if (!typing) searchView.clearFocus()
                    } else if (!covered) {
                        viewModel.setFilter("")
                    }
                }

                override fun onQueryTextSubmit(query: String): Boolean = true

                override fun onQueryTextChange(newText: String): Boolean {
                    viewModel.setFilter(newText)
                    return true
                }
            },
            ToolbarLayout.SearchModeOnBackBehavior.CLEAR_DISMISS,
        )
        (activity as? MainActivity)?.playerTakesBack()
    }

    private var pinItem: PinItem? = null

    private fun updateMenu(ready: ListUi.Ready) {
        val menu = frame.toolbar.menu
        menu.findItem(R.id.menu_remove_missing)?.isVisible = viewModel.hasMissing
        val hasRows = !ready.model.isEmpty
        menu.findItem(R.id.menu_edit)?.apply {
            isEnabled = hasRows
            isVisible = !viewModel.fillsItself
        }
        menu.findItem(R.id.menu_rules)?.isVisible = viewModel.fillsItself
        menu.findItem(R.id.menu_select)?.isEnabled = hasRows
        for (id in intArrayOf(R.id.menu_add_to_playlist, R.id.menu_play_next, R.id.menu_add_to_queue)) menu.findItem(id)?.isEnabled = ready.model.songs.isNotEmpty()
        menu.findItem(R.id.menu_filter)?.isVisible = hasRows || viewModel.filterNow.isNotEmpty()
    }

    private fun onMenuItem(item: MenuItem): Boolean {
        val ready = shown
        when (item.itemId) {
            R.id.menu_filter -> startFilter()
            R.id.menu_select, R.id.menu_edit -> tabs?.takeIf { it.onAlbums }?.startSelection() ?: viewModel.startSelection()
            R.id.menu_add_to_playlist -> ready?.model?.songs?.let { viewModel.addToPlaylist(it) }
            R.id.menu_sort -> menus.showSort(frame.toolbar.children.last())
            R.id.menu_play_next -> viewModel.addAllToQueue(next = true)
            R.id.menu_add_to_queue -> viewModel.addAllToQueue(next = false)
            R.id.menu_add_to_home -> ready?.page?.let { page -> requireActivity().let { on -> on.lifecycleScope.launch { HomeShortcuts.pin(on, key, page.title, page.arts.firstOrNull()) } } }
            R.id.menu_pin -> ready?.page?.let { page ->
                pinItem?.toggle(item) { Pin(key, page.title, page.subtitle.orEmpty(), page.arts.firstOrNull(), round = LibraryGroups.kindOf(key) == GroupKind.ARTIST) }
            }
            R.id.menu_rename -> ready?.playlist?.let { p -> PlaylistNameDialog.rename(requireActivity().supportFragmentManager, viewModel.nameKey, p.id, p.title, viewModel.playlistTitles, by = frame.toolbar) }
            R.id.menu_rules -> SettingsActivity.open(requireActivity(), SettingsActivity.Page.SMART_PLAYLIST) { putExtra(SmartPlaylistFragment.EXTRA_ID, key) }
            R.id.menu_remove_missing -> viewModel.removeMissing()
            R.id.menu_delete_playlist -> ready?.playlist?.let { p -> confirmDeletePlaylist(p.id, p.title) }
            R.id.menu_hide_folder -> ready?.group?.let { folder -> menus.confirmHide(folder) { viewModel.hideFolder(it) } }
            else -> return false
        }
        return true
    }

    /** Deleting the playlist from its own page asks first (the page closes, so there is no Undo to offer). */
    private fun confirmDeletePlaylist(id: String, title: String) {
        OneDialog(requireActivity())
            .removes(getString(R.string.playlist_delete_title, title), getString(R.string.playlist_delete_message))
            .by(frame.toolbar)
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.delete_confirm) { _, _ ->
                viewModel.deletePlaylists(listOf(id))
                pages.close(this)
            }
            .show()
    }

    /** The menu's items hidden while the page has nothing left. */
    private var goneItems: List<android.view.MenuItem> = emptyList()

    private fun render(ui: ListUi) {
        val ready = ui as? ListUi.Ready
        // With words to find, nothing found is said in the list; the page itself is not empty.
        val showList = ready != null && (!ready.model.isEmpty || viewModel.filterNow.isNotBlank())
        listView.adapter.highlight = viewModel.filterNow.takeIf { it.isNotBlank() }
        ready?.let { listView.submit(it.model) }
        tabs?.present(showList) ?: listView.list.present(showList)
        requireView().findViewById<View>(R.id.library_loading).isVisible = ui == ListUi.Loading
        val gone = ui == ListUi.Gone
        empty.present(gone || (ready != null && !showList))
        if (empty.isVisible) bindEmpty(gone)
        if (gone) {
            if (header != null) frame.setExpanded(false, false)
            header?.visibility = View.INVISIBLE
            // Nothing left here to look for or to do anything with.
            if (goneItems.isEmpty()) goneItems = frame.toolbar.menu.children.filter { it.isVisible }.toList().onEach { it.isVisible = false }
        } else if (goneItems.isNotEmpty()) {
            // Back (put back with Undo, found again on the phone).
            goneItems.forEach { it.isVisible = true }
            goneItems = emptyList()
        }
        playable = ready?.model?.songs?.isNotEmpty() == true
        ready ?: return
        updateMenu(ready)
        val before = shown
        shown = ready
        if (ready.page == before?.page && ready.group == before?.group) return
        val page = ready.page ?: return
        header?.visibility = View.VISIBLE
        callIt(page.title)
        // Only playlists say something under the name in the bar: how many songs they have.
        chrome.showHeader(page, page.line.takeIf { target is ListTarget.OfPlaylist || target is ListTarget.OfSmart })
        ready.group?.let { tabs?.show(it) }
    }

    private fun bindEmpty(gone: Boolean) {
        when {
            gone -> empty.bind(R.string.detail_gone_title, R.string.detail_gone_text)
            viewModel.fillsItself -> empty.bind(R.string.playlist_empty_title, R.string.smart_rules_empty)
            target is ListTarget.OfPlaylist -> empty.bind(R.string.playlist_empty_title, R.string.playlist_empty_text)
            target is ListTarget.OfSmart -> empty.bind(R.string.smart_empty_title, R.string.smart_empty_text)
            else -> empty.bind(R.string.detail_gone_title, R.string.detail_gone_text)
        }
    }

    override fun onSong(item: LibraryItem.SongRow) = viewModel.play(item)

    /** The Downloaded smart list's "Also ready offline": Download all. */
    override fun onSectionAction(item: LibraryItem.SectionAction) {
        if (item.id == AlsoReady.HEADING_ID) DownloadActions(requireActivity()) { view?.findViewById(R.id.library_list) }.download(viewModel.alsoReadySongs())
    }

    /** The Downloaded smart list's "Also ready offline": Show / Hide. */
    override fun onStatusAction(item: LibraryItem.Status) {
        if (item.id == AlsoReady.TOGGLE_ID) viewModel.toggleAlsoReady()
    }

    override fun onGroup(group: LibraryGroup, view: View) = open(requireActivity(), group.key, hiddenFolder)

    /** Back through the folders this page was opened by, or to a folder's page that was not among them. */
    override fun onPathPart(part: LibraryItem.PathBar.Part) {
        val folder = part.key ?: return (requireActivity() as MainActivity).showTab(MainTab.FOLDERS)
        if (!pages.backTo({ it == page(folder) }, passed = ::isFolder)) open(requireActivity(), folder)
    }

    /** Most played's cards: the page of the artist or album, found through the song of theirs played most. */
    override fun onTopCard(card: LibraryItem.TopCard, view: View) {
        val activity = requireActivity()
        activity.lifecycleScope.launch {
            val found = SongPages(card.song)
            val page = if (card.kind == GroupKind.ARTIST) found.artist(activity) else found.album(activity)
            page?.let(activity::openPage)
        }
    }

    override fun onMore(item: LibraryItem, anchor: View) = menus.showMore(item, anchor)

    override fun onSort(anchor: View) = Unit

    override fun onPlayAll(shuffle: Boolean) {
        viewModel.playAll(shuffle)
    }

    /** Not while the page is filtered: the search field has the bar the selection needs. */
    override fun onLongPress(item: LibraryItem, view: View): Boolean = !frame.isSearchMode && actions.onLongPress(item)

    override fun onToggle(item: LibraryItem) = actions.onToggle(item)

    override fun onStartDrag(holder: RecyclerView.ViewHolder) = actions.onStartDrag(holder)

    override fun onHeaderDownload(header: LibraryItem.Header, anchor: View) =
        actions.onHeaderDownload(header, anchor, shown?.playlist?.title ?: shown?.page?.title.orEmpty())

    private fun onEvent(event: LibraryListViewModel.Event) {
        if (event is LibraryListViewModel.Event.FolderHidden) {
            // A folder inside this one was hidden from its row: the list follows; this page's own folder: back to where it came from.
            if (event.path != shown?.group?.path) return offerUndoHide(event.path)
            requireArguments().getString(KEY_ANSWER)?.let { parentFragmentManager.setFragmentResult(it, bundleOf(KEY_ANSWER to event.path)) }
            pages.close(this)
            return
        }
        actions.onEvent(event, menus)
    }

    /** Under this name the page of a folder inside this one says that it hid its folder. */
    private val hiddenFolder: String get() = "hidden:$key"

    private fun offerUndoHide(path: String) {
        Snackbar.make(listView.list, R.string.folder_hidden, Snackbar.LENGTH_LONG)
            .setAction(R.string.queue_undo) { viewModel.showFolder(path) }
            .aboveFloating(listView.list)
            .show()
    }

    companion object {
        /** The page's subject: a library group key, a playlist id or a smart playlist's key. (The name is in shortcuts on home screens.) */
        const val KEY = "com.fahadali.onemusic.extra.GROUP_KEY"

        /** Under which name whoever opened the page of a folder wants to hear that it was hidden; and, with that name, its path. */
        private const val KEY_ANSWER = "detail:answer"

        /** Saved state: where the songs of an artist's page were scrolled to (a page of the pager does not keep it itself). */
        private const val KEY_SONGS_AT = "detail:songsAt"

        /** Whether the page of [key] opens on a header with a cover: an album's and a playlist of the user's. */
        fun hasHeader(key: String): Boolean = when (val target = ListTarget.of(key)) {
            is ListTarget.OfPlaylist -> true
            is ListTarget.OfGroup -> LibraryGroups.kindOf(target.key) == GroupKind.ALBUM
            else -> false
        }

        private fun isFolder(page: PageAddress): Boolean {
            val key = page.args.getString(KEY) ?: return false
            return page.kind == PageAddress.Kind.LIBRARY && ListTarget.of(key) is ListTarget.OfGroup && LibraryGroups.kindOf(key) == GroupKind.FOLDER
        }

        fun page(key: String, answer: String? = null) = PageAddress(PageAddress.Kind.LIBRARY, bundleOf(KEY to key, KEY_ANSWER to answer))

        /** Opens the page of [key]; if it is a folder's and hides its folder, [answer] is told ([onHiddenFolder]). */
        fun open(activity: Activity, key: String, answer: String? = null) = activity.openPage(page(key, answer))

        /** [hidden] gets the path of a folder that was hidden on its own page, opened from [on] with this [answer]. */
        fun onHiddenFolder(on: Fragment, answer: String, hidden: (String) -> Unit) =
            on.parentFragmentManager.setFragmentResultListener(answer, on.viewLifecycleOwner) { _, result -> result.getString(KEY_ANSWER)?.let(hidden) }
    }
}
