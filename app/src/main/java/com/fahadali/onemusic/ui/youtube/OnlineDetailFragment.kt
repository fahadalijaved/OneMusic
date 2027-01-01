package com.fahadali.onemusic.ui.youtube

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.widget.SearchView
import androidx.core.os.bundleOf
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.browse.BrowseKind
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.common.runToEdges
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.common.spinOver
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.library.AddToPlaylistActivity
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.DetailHeaderView
import com.fahadali.onemusic.ui.library.PlaylistNameDialog
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.PageAction
import com.fahadali.onemusic.ui.library.list.PageButton
import com.fahadali.onemusic.ui.library.list.SelectionState
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PinItem
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.openPage
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * An album, a playlist or an artist on YouTube Music (IA 4.12), opened from a card or a link: the card's title and picture at once in
 * the page's header ([DetailHeaderView]: over the list, sideways beside it; an artist's picture in a circle), then the page
 * ([OnlinePageItems]): its actions, its rows, its shelves. While it loads, a spinner; offline with nothing kept, or failed, it says so
 * (with Try again).
 *
 * The bar's menu: a playlist's Filter (the rows narrowed as words are typed, the words marked). A row's More options is the card
 * menu (with Remove from playlist on the account's own playlist); a tap plays the rows as shown from it.
 *
 * The page is opened with its kind, id and the card's title and picture as arguments ([page]); they are its saved state, so a page
 * made again after the process was gone loads the same page.
 */
class OnlineDetailFragment : OpenedPage(PageAddress.Kind.ONLINE), LibraryListAdapter.Listener, SelectionBar.Client {

    private val viewModel: OnlineDetailViewModel by viewModels { OnlineDetailViewModel.Factory }

    override val layout: Int get() = R.layout.activity_detail

    private var listView: LibraryListView by ofView()
    private var empty: EmptyStateView by ofView()
    private var loading: View by ofView()
    private var actions: CardActions by ofView()
    private var downloads: DownloadActions by ofView()
    private var selection: SelectionBar by ofView()
    private var shown: OnlineDetailUi.Ready? = null

    /** The actions in More options now, once the bar is there to have any. */
    private var pageActions: List<PageAction> = emptyList()
    private var menuReady = false

    /** The rows show their drag handles: Back takes those away first. */
    private var reordering = false

    override val holdsBack: Boolean get() = super.holdsBack || reordering

    override fun onBack() = if (reordering) setReordering(false) else super.onBack()

    override fun onPage(view: View, saved: Bundle?) {
        val activity = requireActivity()
        val owner = viewLifecycleOwner
        PlaylistNameDialog.listen(childFragmentManager, NAMES, owner) { viewModel.rename(it.name) }
        empty = view.findViewById(R.id.detail_empty)
        loading = view.findViewById(R.id.library_loading)
        val header = LayoutInflater.from(activity).inflate(R.layout.view_detail_header, null) as DetailHeaderView
        header.online = true
        if (viewModel.target.kind == BrowseType.PLAYLIST) header.coverGlyph = R.drawable.ic_playlist_outline
        header.onSubtitle = {
            shown?.info?.subtitleKey?.let { id -> open(activity, OnlineTarget(BrowseType.ARTIST, id, title = shown?.info?.subtitle)) }
        }
        val list = view.findViewById<RecyclerView>(R.id.library_list)
        frame.runToEdges()
        val listView = LibraryListView(list, index = null, listener = this)
        this.listView = listView
        val actions = CardActions(activity, viewModel.target.title.orEmpty())
        this.actions = actions
        listView.onSwipe = { row, next -> actions.queue(listOf(row.song), next) }
        listView.followDownloads(owner, activity.graph.downloadMarks)
        downloads = DownloadActions(activity) { list.takeIf { it.isAttachedToWindow } }
        chrome.attachHeader(header, saved)
        chrome.floatBar(list, setTopRoom = listView::setTopRoom)
        chrome.keepInView(empty, loading)
        selection = selectWith { on ->
            // The bar shows "N selected" and All: the header's picture and name make way.
            if (on) frame.setExpanded(false, true)
        }
        listView.onDragSelect = ::onToggle
        setUpMenu()
        listView.onDrop = { rows -> viewModel.reorder(rows.filterIsInstance<LibraryItem.SongRow>().map { OnlineDetailViewModel.entryKey(it.song) }) }

        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.ui.collect(::render) }
                launch {
                    activity.graph.playbackClient.snapshot.map { it.current?.videoId to it.playWhenReady }.distinctUntilChanged().collect { (id, on) -> listView.setPlaying(id, on) }
                }
                launch { viewModel.eventFlow.collect(::onEvent) }
                launch { viewModel.selection.flow.collect(::showSelection) }
            }
        }
    }

    override fun onBottomRoom(room: Int) = listView.setBottomRoom(room)

    override fun save(out: Bundle) = chrome.save(out)

    override fun playAll() = viewModel.playAll(shuffle = false)

    override fun onDestroyView() {
        super.onDestroyView()
        shown = null
        pageActions = emptyList()
        menuReady = false
        reordering = false
        shownItems = emptyList()
    }

    /** The words looked for are kept with the songs found; the field is there again with the page. */
    override fun onCovered() {
        super.onCovered()
        if (reordering) setReordering(false)
        if (!frame.isSearchMode) return
        covered = true
        frame.endSearchMode()
    }

    override fun onUncovered() {
        if (!covered) return
        covered = false
        startFilter(typing = false)
    }

    /** The field is away while another page lies over this one. */
    private var covered = false

    private fun setUpMenu() {
        val activity = requireActivity()
        onceBarIsSetUp {
            if (viewModel.target.kind == BrowseType.PLAYLIST) {
                frame.toolbar.menu.add(Menu.NONE, R.id.menu_filter, 0, R.string.page_filter).apply {
                    setIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_search)
                    setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                }
            }
            // Queued as they are listed; an artist has their radio for that.
            if (viewModel.target.kind != BrowseType.ARTIST) {
                frame.toolbar.menu.add(Menu.NONE, R.id.menu_play_next, 0, R.string.menu_play_next)
                frame.toolbar.menu.add(Menu.NONE, R.id.menu_add_to_queue, 0, R.string.menu_add_to_queue)
            }
            pinItem = PinItem.add(frame.toolbar.menu, 90, activity, viewModel.target.browseId)
            menuReady = true
            updateMenu()
            frame.toolbar.setOnMenuItemClickListener { item ->
                val action = pageActions.firstOrNull { MENU_ACTION + it.kind.ordinal == item.itemId }
                when {
                    item.itemId == R.id.menu_filter -> startFilter()
                    item.itemId == R.id.menu_pin -> pinItem?.toggle(item, ::pin)
                    item.itemId == R.id.menu_done -> setReordering(false)
                    item.itemId == R.id.menu_play_next -> actions.queue(viewModel.allSongs(), next = true)
                    item.itemId == R.id.menu_add_to_queue -> actions.queue(viewModel.allSongs(), next = false)
                    action != null -> onPageAction(action, frame.toolbar)
                    else -> return@setOnMenuItemClickListener false
                }
                true
            }
        }
        // A page made again with words in its filter opens with them, or has them once it shows.
        if (viewModel.query.value.isNotEmpty()) if (isHidden) covered = true else frame.post { if (view != null) startFilter() }
    }

    private var pinItem: PinItem? = null

    /** This page as a pin: with its name and picture as they are known now. */
    private fun pin(): Pin {
        val target = viewModel.target
        val page = shown?.page
        return Pin(
            target.browseId, page?.title ?: target.title.orEmpty(), page?.subtitle.orEmpty(), page?.thumbnailUrl ?: target.art,
            online = true, round = target.kind == BrowseType.ARTIST,
        )
    }

    /** More options has the page's actions that are not on the page itself (Edit, Add to playlist, Share). */
    private fun updateMenu() {
        val actions = shown?.model?.items?.firstNotNullOfOrNull { it as? LibraryItem.PageActions }?.actions.orEmpty().filterNot { it.inPage }
        if (!menuReady || actions == pageActions) return
        val menu = frame.toolbar.menu
        pageActions.forEach { menu.removeItem(MENU_ACTION + it.kind.ordinal) }
        pageActions = actions
        actions.forEachIndexed { i, action -> menu.add(Menu.NONE, MENU_ACTION + action.kind.ordinal, i + 1, action.label) }
    }

    /** The bar's search field filters the rows; Back (or clearing it) shows them all again. [typing]: with the keyboard. */
    private fun startFilter(typing: Boolean = true) {
        frame.startSearchMode(
            object : ToolbarLayout.SearchModeListener {
                override fun onSearchModeToggle(searchView: SearchView, isActive: Boolean) {
                    if (isActive) {
                        searchView.queryHint = getString(R.string.page_filter_hint)
                        frame.post { if (view != null && frame.isSearchMode) frame.setExpanded(false, true) }
                        val words = viewModel.query.value
                        if (words.isNotEmpty() && searchView.query.toString() != words) searchView.setQuery(words, false)
                        if (!typing) searchView.clearFocus()
                    } else if (!covered) {
                        viewModel.setQuery("")
                    }
                }

                override fun onQueryTextSubmit(query: String): Boolean = true

                override fun onQueryTextChange(newText: String): Boolean {
                    viewModel.setQuery(newText)
                    return true
                }
            },
            ToolbarLayout.SearchModeOnBackBehavior.CLEAR_DISMISS,
        )
        (activity as? MainActivity)?.playerTakesBack()
    }

    private fun render(ui: OnlineDetailUi) {
        val ready = ui as? OnlineDetailUi.Ready
        shown = ready
        callIt(ui.info.title)
        // A playlist's songs are counted under its name in the bar too, as on the phone's own.
        chrome.showHeader(ui.info, ui.info.line.takeIf { viewModel.target.kind == BrowseType.PLAYLIST })
        if (ready != null) {
            listView.adapter.highlight = viewModel.query.value.takeIf { it.isNotBlank() }
            listView.submit(ready.model)
            viewModel.selection.retain(ready.model.selectableIds)
            showSelection(viewModel.selection.value)
        }
        updateMenu()
        listView.list.isVisible = ready != null
        loading.spinOver(ui is OnlineDetailUi.Loading)
        empty.present(ui is OnlineDetailUi.Offline || ui is OnlineDetailUi.Failed || ui is OnlineDetailUi.Empty)
        playable = ready?.model?.songs?.isNotEmpty() == true
        when (ui) {
            is OnlineDetailUi.Offline -> {
                empty.bind(R.string.ytm_offline_title, R.string.online_page_offline_text)
                empty.setAction(R.string.ytm_try_again) { viewModel.retry() }
            }
            is OnlineDetailUi.Failed -> {
                empty.bind(R.string.online_page_error_title, R.string.ytm_error_text)
                empty.setAction(R.string.ytm_try_again) { viewModel.retry() }
            }
            is OnlineDetailUi.Empty -> {
                when {
                    ui.gone -> empty.bind(R.string.online_page_error_title, R.string.online_page_gone_text)
                    ui.playlist -> empty.bind(R.string.page_playlist_empty_title, R.string.online_page_empty_text)
                    else -> empty.bind(R.string.online_page_empty_title, R.string.online_page_empty_text)
                }
                empty.setAction(0)
            }
            else -> Unit
        }
    }

    private fun onEvent(event: OnlineDetailEvent) {
        val message = when (event) {
            OnlineDetailEvent.PLAY_FAILED -> R.string.ytm_play_failed
            OnlineDetailEvent.SAVE_FAILED -> if (offline()) R.string.ytm_offline_title else R.string.page_save_failed
            OnlineDetailEvent.SUBSCRIBE_FAILED -> R.string.page_subscribe_failed
            OnlineDetailEvent.RENAME_FAILED -> R.string.page_rename_failed
            OnlineDetailEvent.DELETE_FAILED -> R.string.page_delete_failed
            OnlineDetailEvent.REMOVE_FAILED -> R.string.page_remove_failed
            OnlineDetailEvent.REORDER_FAILED -> R.string.page_reorder_failed
            OnlineDetailEvent.NOT_CACHED -> R.string.ytm_not_available_offline
            OnlineDetailEvent.DELETED -> return pages.close(this)
            OnlineDetailEvent.SAVED_HERE -> {
                val id = viewModel.savedHereAs ?: return
                return say(R.string.page_saved_here, R.string.page_saved_view) { DetailFragment.open(requireActivity(), id) }
            }
            OnlineDetailEvent.UNSAVED_HERE -> return say(R.string.page_unsaved_here, R.string.queue_undo) { viewModel.undoRemoveHere() }
            OnlineDetailEvent.CHANGED_HERE -> return askRemoveHere()
        }
        listView.list.snack(message, Snackbar.LENGTH_LONG)
    }

    private fun offline() = requireActivity().application.graph.runtime.network.value == NetworkState.OFFLINE

    /** The playlist saved from this page is not as it was saved: it goes only if the listener says so. */
    private fun askRemoveHere() {
        val title = viewModel.changedHere ?: return
        OneDialog(requireActivity())
            .removes(getString(R.string.playlist_delete_title, title), getString(R.string.page_changed_here))
            .by(frame.toolbar)
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.delete_confirm) { _, _ -> viewModel.removeHere() }
            .show()
    }

    private fun say(text: Int, answer: Int, act: () -> Unit) {
        Snackbar.make(listView.list, text, Snackbar.LENGTH_LONG).setAction(answer) { act() }.aboveFloating(listView.list).show()
    }

    // Selection mode.

    override val editMenu: Int get() = R.menu.edit_online_songs

    private fun showSelection(selected: SelectionState.Selected) {
        if (selected.active) {
            // The page's rows are not here yet (made again after a fold): their numbers would say "1 of 0".
            val total = shown?.model?.selectableIds?.size ?: return
            if (!selection.isFor(this)) selection.start(this)
            selection.update(selected.count, total)
            listView.setSelection(true, selected.ids, reorder = false)
        } else if (selection.isFor(this)) {
            selection.end()
            listView.setSelection(false, emptySet(), reorder = false)
        }
    }

    /** Not while the page is filtered: the search field has the bar the selection needs. */
    override fun onLongPress(item: LibraryItem, view: View): Boolean {
        if (frame.isSearchMode || !LibraryItem.selectable(item)) return false
        viewModel.selection.start(item.id)
        listView.startDragSelect(item.id)
        return true
    }

    override fun onToggle(item: LibraryItem) = viewModel.selection.toggle(item.id)

    override fun onSelectAll(all: Boolean) = viewModel.selection.selectAll(shown?.model?.selectableIds.orEmpty(), all)

    override fun onSelectionEnded() {
        viewModel.selection.end()
        listView.setSelection(false, emptySet(), reorder = false)
    }

    override fun onEditAction(itemId: Int) {
        val songs = viewModel.selectedSongs()
        if (songs.isEmpty()) return
        when (itemId) {
            R.id.edit_play -> return viewModel.playSelected()
            R.id.edit_add_to_playlist -> AddToPlaylistActivity.open(requireActivity(), songs)
            R.id.edit_download -> downloads.download(songs.filter { it.isOnline() })
            R.id.edit_share -> actions.share(songs.filter { it.isOnline() }.joinToString("\n") { CardActions.linkOf(it) }, songs.first().title)
            else -> return
        }
        viewModel.selection.end()
    }

    override fun onSong(item: LibraryItem.SongRow) = viewModel.play(item.song, item.index)

    override fun onGroup(group: LibraryGroup, view: View) = DetailFragment.open(requireActivity(), group.key)

    override fun onMore(item: LibraryItem, anchor: View) {
        val row = item as? LibraryItem.SongRow ?: return
        val song = row.song
        val extras = if (shown?.owned == true && song.setVideoId != null && song.isOnline()) {
            listOf(CardActions.Extra(R.id.menu_remove_from_playlist, R.string.page_remove_song) { viewModel.remove(song) })
        } else {
            emptyList()
        }
        actions.show(ShelfCard("card:${song.videoId}", CardKind.SQUARE, song.title, song.artist, song.thumbnailUrl, CardTarget.Play(song)), anchor, extras)
    }

    override fun onSort(anchor: View) = Unit

    override fun onPlayAll(shuffle: Boolean) = viewModel.playAll(shuffle)

    override fun onPageButton(button: PageButton) {
        when (button) {
            PageButton.PLAY -> viewModel.playAll(shuffle = false)
            PageButton.SHUFFLE -> viewModel.playAll(shuffle = true)
            // The artist's radio from their first top song, as Start radio does (it goes on as it plays); their own mix without one.
            PageButton.RADIO -> viewModel.radioSeed()?.let { Radio.start(requireActivity(), it, listView.list) } ?: viewModel.playRadio()
        }
    }

    override fun onPageAction(action: PageAction, anchor: View) {
        when (action.kind) {
            PageAction.Kind.SAVE -> viewModel.toggleSaved()
            PageAction.Kind.SUBSCRIBE -> viewModel.toggleSubscribed()
            PageAction.Kind.EDIT -> edit(anchor)
            PageAction.Kind.RADIO -> onPageButton(PageButton.RADIO)
            PageAction.Kind.ADD_TO_PLAYLIST -> viewModel.allSongs().takeIf { it.isNotEmpty() }?.let {
                AddToPlaylistActivity.open(requireActivity(), it)
            }
            PageAction.Kind.SHARE -> actions.share(CardActions.linkOf(viewModel.target), shown?.info?.title.orEmpty())
            PageAction.Kind.DOWNLOAD -> download(action, anchor)
        }
    }

    /** Download: the page's songs together as the album or playlist; while they come in, Cancel; once here, Remove download. */
    private fun download(action: PageAction, anchor: View) {
        val id = action.collection ?: return
        val songs = viewModel.allSongs().filter { it.isOnline() }
        val port = requireContext().graph.downloadsPort
        val marks = DownloadMarks.of(port.snapshot.value, port.progress.value)
        val state = DownloadMarks.page(marks, id, action.songs)
        val info = shown?.info
        val collection = DownloadCollection(
            id = id,
            title = info?.title.orEmpty(),
            subtitle = info?.subtitle,
            thumbnailUrl = info?.arts?.firstOrNull(),
            kind = if (viewModel.target.kind == BrowseType.ALBUM) DownloadCollection.KIND_ALBUM else DownloadCollection.KIND_PLAYLIST,
        )
        downloads.page(state, collection, songs, anchor)
    }

    /** The account's own playlist: Rename, Delete playlist (confirmed). */
    private fun edit(anchor: View) {
        val popup = PopupMenu(requireActivity(), anchor, Gravity.END)
        popup.menu.add(Menu.NONE, R.id.menu_rename, 0, R.string.page_rename)
        popup.menu.add(Menu.NONE, R.id.menu_delete_playlist, 1, R.string.page_delete)
        // The order is changed by dragging the rows' handles (not while the rows are filtered: the page would not show them all).
        if (viewModel.query.value.isBlank()) popup.menu.add(Menu.NONE, R.id.menu_reorder, 2, R.string.page_reorder)
        popup.setOnMenuItemClickListener { item ->
            val title = shown?.info?.title.orEmpty()
            when (item.itemId) {
                R.id.menu_rename -> PlaylistNameDialog.rename(childFragmentManager, NAMES, null, title, by = anchor)
                R.id.menu_reorder -> setReordering(true)
                R.id.menu_delete_playlist -> OneDialog(requireActivity())
                    .removes(getString(R.string.page_delete_title, title), getString(R.string.page_delete_text))
                    .by(anchor)
                    .setNegativeButton(R.string.queue_cancel, null)
                    .setPositiveButton(R.string.page_delete) { _, _ -> viewModel.delete() }
                    .show()
            }
            true
        }
        popup.show()
    }

    /** Drag handles on the rows of the account's own playlist: the bar says so, and has Done; Back ends it too. */
    private fun setReordering(on: Boolean) {
        reordering = on
        listView.setSelection(on, emptySet(), reorder = on)
        if (on) frame.setExpanded(false, true)
        frame.setTitle(if (on) getString(R.string.page_reorder) else if (chrome.headerInPane) "" else shown?.info?.title.orEmpty())
        val menu = frame.toolbar.menu
        if (on) {
            shownItems = menu.children.filter { it.isVisible }.toList().onEach { it.isVisible = false }
            menu.add(Menu.NONE, R.id.menu_done, 0, R.string.page_reorder_done).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        } else {
            menu.removeItem(R.id.menu_done)
            shownItems.forEach { it.isVisible = true }
            shownItems = emptyList()
        }
    }

    /** The bar's items that made way for Done. */
    private var shownItems: List<MenuItem> = emptyList()

    override fun onStartDrag(holder: RecyclerView.ViewHolder) = listView.startDrag(holder)

    override fun onShelfMore(item: LibraryItem.ShelfTitle) {
        // An artist's Top songs: the playlist of all their songs.
        val id = shown?.page?.moreSongsBrowseId ?: return
        open(requireActivity(), OnlineTarget(BrowseType.PLAYLIST, id, title = shown?.info?.title))
    }

    override fun onCard(card: ShelfCard, view: View) {
        val activity = requireActivity()
        when (val target = card.target) {
            is CardTarget.Play -> viewModel.playOne(target.song)
            is CardTarget.Page -> open(activity, target.target)
            is CardTarget.Mood -> BrowsePageFragment.open(activity, BrowseKind.MOOD, target.title, target.browseId, target.params)
            is CardTarget.Local -> DetailFragment.open(activity, target.group.key)
            is CardTarget.Kept -> DetailFragment.open(activity, target.key)
            CardTarget.None -> Unit
        }
    }

    override fun onCardMore(card: ShelfCard, anchor: View) {
        actions.show(card, anchor)
    }

    companion object {
        /** The menu ids of the page's actions, one per kind after this. */
        private const val MENU_ACTION = 0x5100

        /** What this page is called where its name dialog answers. */
        private const val NAMES = "names"

        fun page(target: OnlineTarget) = PageAddress(
            PageAddress.Kind.ONLINE,
            bundleOf(
                OnlineDetailViewModel.KEY_KIND to target.kind.name,
                OnlineDetailViewModel.KEY_ID to target.browseId,
                OnlineDetailViewModel.KEY_PARAMS to target.params,
                OnlineDetailViewModel.KEY_TITLE to target.title,
                OnlineDetailViewModel.KEY_ART to target.art,
            ),
        )

        /** Opens [target]'s page. */
        fun open(activity: Activity, target: OnlineTarget) = activity.openPage(page(target))
    }
}
