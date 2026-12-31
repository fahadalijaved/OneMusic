package com.fahadali.onemusic.ui.player.queue

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.ui.common.onFlatPage
import com.fahadali.onemusic.ui.common.runToEdges
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.leaveTopRoom
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.detail.PageChrome
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.library.AddToPlaylistActivity
import com.fahadali.onemusic.ui.library.ListActions
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.player.PlayerFoot
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The queue page, opened from the mini player's and Now Playing's Queue buttons: a line with the order and the count, then what has
 * played (when shown), the song playing now and what comes next. A tap plays a row; a swipe towards the start removes it (with Undo in a
 * snackbar while the player can still put it back), towards the end puts it among the user's own songs. The title bar says how many
 * songs are left and for how long; its menu edits, shuffles, shows or hides the songs played before, and clears the queue.
 *
 * Edited (from the menu, or a long press), the rows have check boxes and handles to move them by, and the songs picked are removed, put
 * into a playlist or shared, as on every other list ([SelectionBar]).
 *
 * Playback lives in the service: the page only shows the player's queue and sends it changes, so folding, turning or reopening it loses
 * nothing. With nothing queued any more it says so, with the way to the songs.
 */
class QueueActivity : AppCompatActivity(), SelectionBar.Client {

    private val viewModel: QueueViewModel by viewModels { QueueViewModel.Factory }

    private lateinit var frame: ToolbarLayout
    private lateinit var list: RecyclerView
    private lateinit var queue: QueueList
    private lateinit var foot: PlayerFoot
    private lateinit var empty: View
    private lateinit var selectionBar: SelectionBar

    private val editingBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = selectionBar.end()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContentView(R.layout.activity_queue)
        frame = findViewById<ToolbarLayout>(R.id.queue_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            runToEdges()
            onFlatPage()
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        setupMenu()

        empty = findViewById(R.id.queue_empty)
        findViewById<View>(R.id.queue_add_songs).apply {
            background = ThemeColors.roundedRect(context, context.getColor(R.color.queue_add_fill), ADD_RADIUS_DP)
            foreground = ThemeColors.roundedRipple(context, ADD_RADIUS_DP)
            Chips.asButton(this)
            Press.button(this)
            setOnClickListener { openSongs() }
        }
        list = findViewById(R.id.queue_list)
        // A tap on the song playing now goes back to where the page was opened from.
        list.dissolveAtEnds(underBar = true)
        queue = QueueList(this, list, viewModel, editable = true, onNow = ::finish)
        // The list scrolls under the mini player, its end clear of it: play and pause stay at hand here.
        val chrome = PageChrome(frame, findViewById(R.id.mini_player))
        chrome.floatBar(list, setTopRoom = list::leaveTopRoom)
        foot = PlayerFoot(this, frame, { chrome.floatingBar }) { room -> list.updatePadding(bottom = room) }
        foot.setUp(savedInstanceState)
        // This is the queue.
        foot.miniPlayer.showsQueue = false
        selectionBar = SelectionBar(frame, findViewById<BottomNavigationView>(R.id.edit_bar), foot.miniPlayer) { on ->
            editingBack.isEnabled = on
            foot.updateBottomRoom()
        }
        onBackPressedDispatcher.addCallback(this, editingBack)
        show(viewModel.page.value)
        if (savedInstanceState == null) intent.getStringExtra(EXTRA_EDIT)?.let(viewModel::edit)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.page.collect(::show) }
                launch { viewModel.picked.collect { showEditing() } }
                // With the player open over this page, its own queue offers the undo.
                launch { viewModel.undoNotice.collect { if (it == null || !foot.playerOpen) queue.showUndo(it) } }
                launch {
                    viewModel.position
                        .map { queueSummary(resources, viewModel.page.value, it.positionAt(SystemClock.elapsedRealtime())) }
                        .distinctUntilChanged()
                        .collect { frame.collapsedSubtitle = it }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::foot.isInitialized) foot.save(outState)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun show(page: QueuePage) {
        val nothing = page.connected && page.empty
        if (nothing) viewModel.endEditing()
        list.isVisible = !nothing
        empty.present(nothing)
        frame.collapsedSubtitle = queueSummary(resources, page, viewModel.position.value.positionAt(SystemClock.elapsedRealtime()))
        updateMenu()
        queue.show(page)
        showEditing()
    }

    /** To the songs of this phone, on the main screen. */
    private fun openSongs() {
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainTab.TRACKS.id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    // Editing.

    private fun showEditing() {
        val picked = viewModel.picked.value
        queue.showEditing(picked)
        if (picked == null) {
            if (selectionBar.isFor(this)) selectionBar.end()
            return
        }
        if (!selectionBar.isFor(this)) selectionBar.start(this)
        selectionBar.update(viewModel.pickedTracks().size, viewModel.page.value.tracks.rows.size)
    }

    override val editMenu: Int get() = R.menu.edit_queue

    override fun onEditAction(itemId: Int) {
        val songs = viewModel.pickedTracks().map { it.song }
        if (songs.isEmpty()) return
        when (itemId) {
            R.id.edit_remove -> viewModel.removePicked()
            R.id.edit_add_to_playlist -> AddToPlaylistActivity.open(this, songs)
            R.id.edit_share -> ListActions.share(this, songs)
            else -> return
        }
        viewModel.endEditing()
    }

    override fun onSelectAll(all: Boolean) = viewModel.pickAll(all)

    override fun onSelectionEnded() = viewModel.endEditing()

    // Menu.

    /**
     * After the library has set up its toolbar: ToolbarLayout makes the toolbar the activity's action bar, which rebuilds the
     * toolbar's menu from the (empty) options menu and drops anything inflated before then.
     */
    private fun setupMenu() {
        val toolbar = frame.toolbar
        toolbar.post {
            if (isDestroyed) return@post
            toolbar.inflateMenu(R.menu.queue)
            toolbar.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.queue_menu_edit -> viewModel.edit()
                    R.id.queue_menu_shuffle -> viewModel.toggleShuffle()
                    R.id.queue_menu_history -> viewModel.setShowHistory(!viewModel.showHistory.value)
                    R.id.queue_menu_playlist -> AddToPlaylistActivity.open(this, queuedSongs())
                    R.id.queue_menu_download -> downloadQueue()
                    R.id.queue_menu_clear_added -> viewModel.clearUserQueue()
                    R.id.queue_menu_clear -> confirmClear()
                    else -> return@setOnMenuItemClickListener false
                }
                true
            }
            updateMenu()
        }
    }

    private fun updateMenu() {
        val menu = frame.toolbar.menu
        val page = viewModel.page.value
        menu.findItem(R.id.queue_menu_edit)?.isEnabled = page.tracks.rows.isNotEmpty()
        menu.findItem(R.id.queue_menu_playlist)?.isEnabled = !page.empty
        menu.findItem(R.id.queue_menu_clear_added)?.isVisible = page.tracks.user.isNotEmpty()
        menu.findItem(R.id.queue_menu_shuffle)?.isEnabled = !page.empty
        menu.findItem(R.id.queue_menu_shuffle)?.setTitle(if (viewModel.shuffle) R.string.queue_menu_shuffle_off else R.string.queue_menu_shuffle)
        menu.findItem(R.id.queue_menu_history)?.setTitle(if (viewModel.showHistory.value) R.string.queue_menu_history_hide else R.string.queue_menu_history)
        menu.findItem(R.id.queue_menu_clear)?.isEnabled = page.tracks.upcoming.isNotEmpty()
        menu.findItem(R.id.queue_menu_download)?.isEnabled = page.tracks.upcoming.any { it.song.isOnline() }
    }

    /** The song playing now and those after it, each once. */
    private fun queuedSongs(): List<Song> = viewModel.page.value.tracks.let { listOfNotNull(it.nowPlaying) + it.upcoming }.map { it.song }.distinctBy { it.storeKey }

    private val downloadActions by lazy { DownloadActions(this) { list } }

    /** Download queue: the YouTube Music songs still to come that are not downloaded or coming in. */
    private fun downloadQueue() {
        val snapshot = graph.downloadsPort.snapshot.value
        val songs = viewModel.page.value.tracks.upcoming.map { it.song }.filter { it.isOnline() }
        if (songs.none { !snapshot.isDownloaded(it.videoId) && snapshot.jobs[it.videoId] == null }) {
            list.snack(R.string.queue_download_none)
            return
        }
        downloadActions.download(songs, origin = DownloadOrigin.QUEUE)
    }

    private fun confirmClear() {
        OneDialog(this)
            .removes(getString(R.string.queue_clear_title), getString(R.string.queue_clear_message))
            .by(frame.toolbar)
            .setPositiveButton(R.string.queue_clear_confirm) { _, _ -> viewModel.clearUpcoming() }
            .setNegativeButton(R.string.queue_cancel, null)
            .show()
    }

    companion object {
        private const val ADD_RADIUS_DP = 26f

        private const val EXTRA_EDIT = "queue:edit"

        fun open(activity: Activity) {
            activity.startActivity(Intent(activity, QueueActivity::class.java))
        }

        /** Opens the page already editing, with [track] picked: a long press on it in the player's queue. */
        fun edit(activity: Activity, track: QueueTrack) {
            activity.startActivity(Intent(activity, QueueActivity::class.java).putExtra(EXTRA_EDIT, track.key))
        }
    }
}
