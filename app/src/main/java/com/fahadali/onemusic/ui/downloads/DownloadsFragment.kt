package com.fahadali.onemusic.ui.downloads

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.glideToTop
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadRelink
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.DownloadSorts
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.youtube.CardActions
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Downloads page ([DownloadsPage] says what it lists): a ring's tap pauses or resumes a download, a long press (or a tap on the
 * row) opens Cancel and Retry; a downloaded song plays the downloads from it, an album or playlist opens its page. Selection mode
 * (a long press on a downloaded song, or Select) removes or plays the songs selected. The toolbar's More: Pause all, Resume all,
 * Retry failed, Select, Download settings.
 *
 * Hosted by [DownloadsPageFragment] ([Host]: its bar, the selection's floating actions and the room the floating bar takes).
 */
class DownloadsFragment : Fragment(R.layout.fragment_downloads), LibraryListAdapter.Listener, SelectionBar.Client {

    /** What the page needs of where it is shown. */
    interface Host {
        /** The bar the page's More items go in; null where the page shares another page's bar (the main screen's tab). */
        val frame: ToolbarLayout?
        val selectionBar: SelectionBar?

        /** The room the floating bar takes at the bottom now. */
        val bottomRoom: Int

        /** The room the page leaves at its top (the main screen's header over it); none on a page of its own. */
        val topRoom: Int get() = 0

        /** The page's list is there (the main screen's header follows its scrolling). */
        fun onListMade(list: RecyclerView) = Unit

        /** Where the list was as its page went away, kept for the page made in its place (folding). */
        fun rememberScroll(position: IntArray?) = Unit
        fun takeScroll(): IntArray? = null

        /** The line under the title: "86 songs · 1.4 GB" (null: none). */
        fun onSummary(summary: String?)

        /** Whether the page has downloaded songs to play from the top (the idle mini player's Play). */
        fun onPlayable(playable: Boolean) = Unit
    }

    private val viewModel: DownloadsViewModel by viewModels { DownloadsViewModel.Factory }
    private val host: Host? get() = (parentFragment as? Host) ?: (activity as? Host)

    private var listView: LibraryListView? = null
    private var empty: EmptyStateView? = null
    private var loading: View? = null
    private val actions by lazy { DownloadActions(requireActivity()) { listView?.list } }

    /** Android's prompt for access to music, from the "Find earlier downloads" row; allowed, the downloads are found again. */
    private val askMusic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val activity = activity ?: return@registerForActivityResult
        val device = activity.graph.device
        Permissions.afterAnswer(activity, device, Permissions.musicPermission, DeviceKeys.MUSIC_ACCESS, granted)
        if (granted) relink()
    }
    private val handler = Handler(Looper.getMainLooper())
    private var topRoom = 0
    private var bottomRoom = 0

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val list = view.findViewById<RecyclerView>(R.id.library_list)
        val listView = LibraryListView(list, index = null, listener = this)
        this.listView = listView
        listView.onDragSelect = { viewModel.selection.toggle(it.id) }
        bottomRoom = host?.bottomRoom ?: bottomRoom
        listView.setBottomRoom(bottomRoom)
        empty = view.findViewById(R.id.downloads_empty)
        loading = view.findViewById(R.id.downloads_loading)
        // Their size is known once they are laid out, and again when their words change.
        for (message in listOf(view, empty, loading)) message?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeMessages() }
        setTopRoom(host?.topRoom ?: 0)
        listView.restoreScroll(host?.takeScroll())
        host?.onListMade(list)
        setUpMenu()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.page.collect(::render) }
                launch { combine(viewModel.selection.flow, viewModel.page) { selected, _ -> selected }.collect { showSelection(it.active, it.ids) } }
                launch {
                    requireContext().graph.playbackClient.snapshot.collect { listView.setPlaying(it.current?.videoId, it.playWhenReady) }
                }
                launch { viewModel.eventFlow.collect(::onEvent) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.setNotificationsOff(!NotificationManagerCompat.from(requireContext()).areNotificationsEnabled())
        viewModel.refreshUsage()
        requireContext().graph.downloads.markBatchSeen()
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            // Nothing here, no access to music, and a OneMusic folder in Music: earlier downloads can be found again.
            val offered = !Permissions.hasMusic(app) && withContext(Dispatchers.IO) { DownloadRelink.Phone.folderExists() }
            viewModel.setRelinkOffered(offered)
        }
    }

    /** Finds the downloads made before a reinstall, and says how many came back. */
    private fun relink() {
        val graph = requireContext().graph
        viewModel.setRelinkOffered(false)
        viewLifecycleOwner.lifecycleScope.launch {
            val found = runCatching { graph.relinkDownloads() }.getOrDefault(0)
            val anchor = listView?.list ?: return@launch
            val text = if (found > 0) resources.getQuantityString(R.plurals.downloads_relinked, found, found) else getString(R.string.downloads_relink_none)
            anchor.snack(text)
        }
    }

    /** "Allow access to music": Android's prompt, or its app page when the prompt no longer shows. */
    private fun allowMusic() {
        val activity = requireActivity()
        val device = activity.graph.device
        when (Permissions.music(activity, device)) {
            Access.ALLOWED -> relink()
            Access.ASK -> {
                Permissions.beforeAsking(activity, device, Permissions.musicPermission, DeviceKeys.MUSIC_ACCESS)
                askMusic.launch(Permissions.musicPermission)
            }
            Access.OPEN_SETTINGS -> Permissions.openAppSettings(activity)
        }
    }

    override fun onDestroyView() {
        handler.removeCallbacksAndMessages(null)
        listView?.let { host?.rememberScroll(it.scrollPosition()) }
        host?.selectionBar?.takeIf { it.isFor(this) }?.end()
        super.onDestroyView()
        listView = null
        empty = null
        loading = null
    }

    /** The room the floating bar leaves at the bottom. */
    fun setBottomRoom(room: Int) {
        bottomRoom = room
        listView?.setBottomRoom(room)
        placeMessages()
    }

    /** The room the main screen's header takes at the top. */
    fun setTopRoom(room: Int) {
        topRoom = room
        listView?.setTopRoom(room)
        placeMessages()
    }

    /** What the page says in place of its list has its place between the header and the floating bar. */
    private fun placeMessages() {
        val page = view ?: return
        val floor = page.height - bottomRoom
        empty?.standIn(topRoom, floor)
        loading?.run { translationY = (topRoom + (floor - topRoom - height) / 2).toFloat() }
    }

    /** Play all (the idle mini player's Play); false with nothing downloaded. */
    fun playAll(): Boolean {
        if (shown?.model?.songs.isNullOrEmpty()) return false
        viewModel.playAll(shuffle = false)
        return true
    }

    /** Back to the top (the open tab tapped again). */
    fun scrollToTop() {
        listView?.list?.glideToTop()
    }

    private var shown: DownloadsPage.Page? = null

    private fun render(page: DownloadsPage.Page) {
        val listView = listView ?: return
        shown = page
        handler.removeCallbacksAndMessages(LOADING_TOKEN)
        if (page.loading) {
            // The spinner only when reading the downloads takes a moment.
            handler.postAtTime({ loading?.isVisible = shown?.loading == true }, LOADING_TOKEN, android.os.SystemClock.uptimeMillis() + LOADING_DELAY_MS)
        } else {
            loading?.isVisible = false
        }
        listView.list.present(!page.loading && !page.empty)
        empty?.let { view ->
            view.present(page.empty)
            if (page.empty) {
                view.bind(R.string.downloads_empty_title, R.string.downloads_empty_text)
                // With Smart downloads off: "Turn on Smart downloads" in the grey tonal pill (the hint above is the main way), which
                // opens its page (what it does, then its switch).
                val smartOff = !requireContext().graph.settings[Keys.SMART_DOWNLOADS]
                view.setAction(if (smartOff) R.string.downloads_empty_smart_offer else 0, tonal = true) {
                    SettingsActivity.open(requireActivity(), SettingsActivity.Page.SMART_DOWNLOADS, SubPages.Place.MIDDLE)
                }
            }
        }
        if (!page.loading && !page.empty) {
            // The storage card comes once measured, above what shows: a page still at its top stays there to show it.
            val atTop = !listView.list.canScrollVertically(-1)
            listView.submit(page.model) {
                if (!atTop) return@submit
                listView.backToTop()
            }
        }
        host?.onSummary(page.summary)
        host?.onPlayable(page.model.songs.isNotEmpty())
        viewModel.selection.retain(page.model.selectableIds)
        updateMenu(page)
    }

    private fun onEvent(event: DownloadsViewModel.Event) {
        val anchor = listView?.list ?: return
        val text = when (event) {
            DownloadsViewModel.Event.PlayFailed -> getString(R.string.play_failed)
        }
        anchor.snack(text)
    }

    // Toolbar's More.

    private fun setUpMenu() {
        val toolbar = host?.frame?.toolbar ?: return
        toolbar.post {
            if (view == null) return@post
            val menu = toolbar.menu
            menu.add(Menu.NONE, R.id.menu_pause_all, 0, R.string.download_action_pause_all)
            menu.add(Menu.NONE, R.id.menu_resume_all, 1, R.string.downloads_resume_all)
            menu.add(Menu.NONE, R.id.menu_retry_failed, 2, R.string.downloads_retry_failed)
            menu.add(Menu.NONE, R.id.menu_select, 3, R.string.menu_select)
            menu.add(Menu.NONE, R.id.menu_download_settings, 4, R.string.downloads_settings)
            shown?.let(::updateMenu)
            toolbar.setOnMenuItemClickListener(::onMenuItem)
        }
    }

    private fun updateMenu(page: DownloadsPage.Page) {
        val menu = host?.frame?.toolbar?.menu ?: return
        menu.findItem(R.id.menu_pause_all)?.isVisible = page.active > 0
        menu.findItem(R.id.menu_resume_all)?.isVisible = page.paused > 0
        menu.findItem(R.id.menu_retry_failed)?.isVisible = page.failed > 0
        menu.findItem(R.id.menu_select)?.isEnabled = page.model.selectableIds.isNotEmpty()
    }

    private fun onMenuItem(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_pause_all -> viewModel.pauseAll()
            R.id.menu_resume_all -> viewModel.resumeAll()
            R.id.menu_retry_failed -> viewModel.retryFailed()
            R.id.menu_select -> viewModel.selection.start()
            R.id.menu_download_settings -> SettingsActivity.open(requireActivity(), SettingsActivity.Page.DOWNLOADS, SubPages.Place.END)
            else -> return false
        }
        return true
    }

    // Selection.

    override val editMenu: Int get() = R.menu.edit_downloads

    private fun showSelection(active: Boolean, ids: Set<Long>) {
        val listView = listView ?: return
        val bar = host?.selectionBar
        if (active) {
            bar?.let {
                if (!it.isFor(this)) it.start(this)
                it.update(ids.size, shown?.model?.selectableIds?.size ?: 0)
            }
            listView.setSelection(true, ids, reorder = false)
        } else {
            if (bar?.isFor(this) == true) bar.end()
            listView.setSelection(false, emptySet(), reorder = false)
        }
    }

    override fun onEditAction(itemId: Int) {
        when (itemId) {
            R.id.edit_remove ->
                actions.confirmRemove(viewModel.selectedIds(), viewModel.selectedCollections()) { viewModel.selection.end() }
            R.id.edit_play -> viewModel.playSelected()
        }
    }

    override fun onSelectAll(all: Boolean) = viewModel.selection.selectAll(shown?.model?.selectableIds.orEmpty(), all)

    override fun onSelectionEnded() = viewModel.selection.end()

    override fun onLongPress(item: LibraryItem, view: View): Boolean {
        if (!LibraryItem.selectable(item)) return false
        viewModel.selection.start(item.id)
        listView?.startDragSelect(item.id)
        return true
    }

    override fun onToggle(item: LibraryItem) = viewModel.selection.toggle(item.id)

    // The rows.

    override fun onSong(item: LibraryItem.SongRow) {
        when {
            item.missing -> actions.download(listOf(item.song))
            item.online -> viewModel.playAlsoReady(item)
            else -> viewModel.play(item)
        }
    }

    override fun onTransfer(item: LibraryItem.SongRow, anchor: View, more: Boolean) {
        val row = shown?.rows?.get(item.id) ?: return
        if (!more) {
            viewModel.toggle(row)
            return
        }
        val popup = PopupMenu(requireContext(), anchor)
        val menu = popup.menu
        when (row.mark) {
            DownloadMark.PAUSED -> menu.add(Menu.NONE, R.id.menu_resume, 0, R.string.downloads_resume)
            DownloadMark.FAILED -> menu.add(Menu.NONE, R.id.menu_retry, 0, R.string.downloads_retry)
            else -> menu.add(Menu.NONE, R.id.menu_pause, 0, R.string.downloads_pause)
        }
        menu.add(Menu.NONE, R.id.menu_download, 1, R.string.download_cancel)
        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.menu_download -> viewModel.cancel(row)
                R.id.menu_retry -> viewModel.retry(row)
                else -> viewModel.toggle(row)
            }
            true
        }
        popup.show()
    }

    override fun onPlaylist(row: LibraryItem.PlaylistRow) {
        val collection = shown?.collections?.get(row.id) ?: return
        val activity = requireActivity()
        when {
            collection.id.startsWith(DownloadCollection.LOCAL_PLAYLIST_PREFIX) ->
                DetailFragment.open(activity, collection.id.removePrefix(DownloadCollection.LOCAL_PLAYLIST_PREFIX))
            collection.kind == DownloadCollection.KIND_FAVORITES -> viewModel.play(viewModel.songsOf(collection.id), shuffle = false)
            else -> OnlineDetailFragment.open(activity, OnlineTarget.of(collection.id, collection.title, collection.thumbnailUrl))
        }
    }

    override fun onMore(item: LibraryItem, anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        val menu = popup.menu
        when (item) {
            is LibraryItem.SongRow -> {
                if (!item.missing) {
                    val song = item.song
                    val card = ShelfCard("song:${song.videoId}", CardKind.SQUARE, song.title, song.artist, song.thumbnailUrl, CardTarget.Play(song))
                    CardActions(requireActivity(), getString(R.string.downloads_title)).show(card, anchor)
                    return
                }
                if (item.missing) menu.add(Menu.NONE, R.id.menu_download, 0, R.string.download)
                else menu.add(Menu.NONE, R.id.menu_play, 0, R.string.menu_play)
                menu.add(Menu.NONE, R.id.menu_delete, 1, R.string.download_remove)
                popup.setOnMenuItemClickListener {
                    when (it.itemId) {
                        R.id.menu_download -> actions.download(listOf(item.song))
                        R.id.menu_play -> viewModel.play(item)
                        R.id.menu_delete -> actions.confirmRemove(setOf(item.song.videoId))
                    }
                    true
                }
            }
            is LibraryItem.PlaylistRow -> {
                val collection = shown?.collections?.get(item.id) ?: return
                menu.add(Menu.NONE, R.id.menu_play, 0, R.string.menu_play)
                menu.add(Menu.NONE, R.id.menu_shuffle, 1, R.string.now_playing_shuffle)
                menu.add(Menu.NONE, R.id.menu_delete, 2, R.string.download_remove)
                popup.setOnMenuItemClickListener {
                    when (it.itemId) {
                        R.id.menu_play -> viewModel.play(viewModel.songsOf(collection.id), shuffle = false)
                        R.id.menu_shuffle -> viewModel.play(viewModel.songsOf(collection.id), shuffle = true)
                        R.id.menu_delete -> actions.confirmRemoveCollection(collection.id)
                    }
                    true
                }
            }
            else -> return
        }
        popup.show()
    }

    override fun onSort(anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        val sorts = DownloadSorts.ALL
        val names = listOf(R.string.downloads_sort_date, R.string.downloads_sort_name, R.string.downloads_sort_size)
        sorts.forEachIndexed { i, sort ->
            popup.menu.add(GROUP_SORT, Menu.FIRST + i, i, names[i]).isChecked = sort == viewModel.sort
        }
        popup.menu.setGroupCheckable(GROUP_SORT, true, true)
        popup.setOnMenuItemClickListener { item ->
            sorts.getOrNull(item.itemId - Menu.FIRST)?.let(viewModel::setSort)
            true
        }
        popup.show()
    }

    override fun onPlayAll(shuffle: Boolean) = viewModel.playAll(shuffle)

    override fun onGroup(group: LibraryGroup, view: View) = Unit

    override fun onSectionAction(item: LibraryItem.SectionAction) {
        if (item.id == AlsoReady.HEADING_ID) {
            actions.download(viewModel.alsoReadySongs())
            return
        }
        shown?.bulk?.let(viewModel::bulk)
    }

    override fun onStatusAction(item: LibraryItem.Status) {
        if (item.id == AlsoReady.TOGGLE_ID) {
            viewModel.toggleAlsoReady()
            return
        }
        when (shown?.hints?.get(item.id)) {
            DownloadsPage.Hint.NOTIFICATIONS -> Permissions.openNotificationSettings(requireContext())
            DownloadsPage.Hint.OFFLINE_MODE -> requireContext().graph.device[DeviceKeys.OFFLINE_MODE] = false
            DownloadsPage.Hint.WIFI -> viewModel.useMobileData()
            DownloadsPage.Hint.RELINK -> allowMusic()
            DownloadsPage.Hint.OFFLINE, null -> Unit
        }
    }

    override fun onStorageAction(free: Boolean) {
        if (free) DownloadsPageFragment.openStorageSettings(requireActivity())
        else SettingsActivity.open(requireActivity(), SettingsActivity.Page.DOWNLOADS, SubPages.Place.END)
    }

    companion object {
        private const val LOADING_DELAY_MS = 300L
        private val LOADING_TOKEN = Any()
        private const val GROUP_SORT = 1
    }
}
