package com.fahadali.onemusic.ui.shell

import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.view.isInvisible
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.TextViewCompat
import android.widget.TextView
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.fahadali.onemusic.ui.spotify.SpotifyTabFragment
import com.fahadali.onemusic.ui.spotify.SpotifyViewModel
import androidx.appcompat.app.AppCompatActivity
import com.fahadali.onemusic.ui.common.pageBars
import com.fahadali.onemusic.open.FileDrop
import com.fahadali.onemusic.ui.common.MenuValue
import com.fahadali.onemusic.ui.common.PageFrameLayout
import com.fahadali.onemusic.ui.common.QuietFrameLayout
import com.fahadali.onemusic.ui.common.crossfade
import com.fahadali.onemusic.ui.common.lit
import com.fahadali.onemusic.ui.common.onFlatPage
import com.fahadali.onemusic.ui.common.runToEdges
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.SearchView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import android.animation.ValueAnimator
import com.fahadali.onemusic.ui.detail.FloatingPageBar
import androidx.core.view.updatePadding
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.WholeHeightLayout
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.library.LibraryPageFragment
import com.fahadali.onemusic.ui.library.LibraryPages
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.library.SelectionTop
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.onboarding.OnboardingActivity
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.player.BarColour
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.MiniPlayerViewModel
import com.fahadali.onemusic.ui.player.motion.Ease
import com.fahadali.onemusic.ui.player.now.ConnectQueueSheet
import com.fahadali.onemusic.ui.player.now.NowPlayingPanel
import com.fahadali.onemusic.ui.player.now.NowPlayingViewModel
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.fahadali.onemusic.ui.search.SearchCircle
import com.fahadali.onemusic.ui.search.SearchFragment
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shelf.CardAdapter
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import com.fahadali.onemusic.update.UpdateNotice
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.oneui.floatingactioncontainer.FloatingBottomLayout
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout
import com.fahadali.onemusic.ui.search.SearchDock
import com.fahadali.onemusic.ui.search.VoiceSearch
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The main screen, laid out as Samsung's music player is and drawn as One UI 9.5: one page per tab filling the screen, the header over
 * them ([FloatingHeader]: the app's name, Search, More options and the tabs, which stand in floating glass once a page has left its top),
 * and the mini player floating at the bottom. The library's toolbar comes up only to search and to select ([useToolbar]).
 * On a large screen (layout-sw600dp) the tabs are in a side menu instead ([SidePane]), beside the pages under a fixed toolbar.
 *
 * Which tabs show, and in which order, is set in Manage tabs ([MainViewModel.tabs]); a change is applied as soon as this screen is
 * visible again. The open tab is kept through rotation, folding and unfolding.
 *
 * Until the first run is done ([DeviceKeys.ONBOARDING_DONE]) a launch opens [OnboardingActivity] instead. Whether the phone's music may be
 * read is checked each time the screen resumes ([musicAccess]); the local tabs ask for it with their own button.
 *
 * While the screen is started it holds the connection to playback, and the mini player shows what plays ([MiniPlayerViewModel]). A tap
 * on the mini player, or a pull up on it, grows Now Playing out of it in this same window ([NowPlayingPanel]); it stays open through
 * rotation, folding and unfolding.
 *
 * An album, an artist, a playlist, the downloads open over the tabs, under the floating bar and beside the side menu ([OpenedPages]).
 */
class MainActivity : AppCompatActivity(), TabHost, SearchFragment.SearchHost {

    private val viewModel: MainViewModel by viewModels { MainViewModel.Factory }
    private val player: MiniPlayerViewModel by viewModels { MiniPlayerViewModel.Factory }
    private val nowPlaying: NowPlayingViewModel by viewModels { NowPlayingViewModel.Factory }

    private lateinit var frame: ToolbarLayout
    private lateinit var tabStrip: TabPillStrip

    /** The header over the pages; null on a large screen (the toolbar and the side menu do its work). */
    private var header: FloatingHeader? = null
    private lateinit var pager: ViewPager2
    private lateinit var floating: FloatingBottomLayout
    private lateinit var miniPlayer: MiniPlayerView

    /** Keeps the floating pill's blur showing the page under it as the page moves or changes. */
    private lateinit var glass: FloatingGlass

    /** The floating pill's glass keeper (for tests). */
    @androidx.annotation.VisibleForTesting
    internal val floatingGlass: FloatingGlass get() = glass

    /** Now Playing, over the main screen in this window. */
    lateinit var panel: NowPlayingPanel
        private set
    private lateinit var adapter: TabPagerAdapter

    /** The pages opened over the tabs. */
    lateinit var pages: OpenedPages
        private set
    private lateinit var toFirstTab: OnBackPressedCallback

    /** The side menu of a large screen; null on a phone. */
    private var side: SidePane? = null
    private lateinit var mainColumn: View
    private lateinit var searchHost: View

    /** The toolbar's search field while search mode is on. */
    private var searchField: SearchView? = null

    /** Words said rather than typed ([takeSaid]). */
    private val voiceSearch = VoiceSearch(this) { words ->
        said = words
        if (searching) takeSaid()
        // The screen was made again behind the speech page (folded, or Android wanted the memory): its field is not up yet.
        else frame.post { if (!isFinishing && !isDestroyed) { startSearch(); takeSaid() } }
    }
    private var said: String? = null

    /** What was said goes into whichever field is up, and is searched for at once. */
    private fun takeSaid() {
        val words = said ?: return
        dock?.takeIf { it.isOpen }?.let { field ->
            field.setWords(words)
            searchPage()?.submitQuery(words)
            field.rest()
        } ?: searchField?.setQuery(words, true) ?: return
        said = null
    }

    /** The search field at the bottom. Beside the side menu the toolbar has the field, unless Search is at the bottom ([searchAtBottom]). */
    private var dock: SearchDock? = null
    private lateinit var searchBack: OnBackPressedCallback
    private val hasSideMenu get() = side != null

    /** The open tab. */
    var currentTab: MainTab? = null
        private set

    /** Which of the two layouts the screen has. */
    private val form get() = if (hasSideMenu) "side" else "phone"

    /** The tabs the screen shows, in order. */
    val shownTabs: List<MainTab> get() = adapter.tabs

    /** What the window's navigation bar covers of the page and the frame does not pad (phone layout only). */
    private var navBarRoom = 0

    private val topRoom = MutableStateFlow(0)
    override val pageTopRoom: StateFlow<Int> get() = topRoom

    /** How far each page is from its top, as far as the header cares, and where the pager is between two pages. */
    private val offsets = HashMap<MainTab, Int>()
    private var pagerAt = 0f

    override val headerRange: Int get() = if (railBar != null) FloatingPageBar.comesIn(this) else header?.range ?: 0

    /** Beside the side menu: the toolbar over the pages, as on every opened page. */
    private var railBar: FloatingPageBar? = null

    private val bottomRoom = MutableStateFlow(0)
    override val pageBottomRoom: StateFlow<Int> get() = bottomRoom

    private val reselected = MutableSharedFlow<MainTab>(extraBufferCapacity = 1)
    override val scrollToTop: SharedFlow<MainTab> get() = reselected

    private val music = MutableStateFlow(Access.ALLOWED)
    override val musicAccess: StateFlow<Access> get() = music

    /** Tabs whose page has songs to play from the top (the idle mini player's Play). */
    private val playableTabs = HashSet<MainTab>()

    /** Until when (uptime) a request to open Now Playing waits for a song to show; 0 when none waits. */
    private var openPlayerUntil = 0L

    private val askMusic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Permissions.afterAnswer(this, graph.device, Permissions.musicPermission, DeviceKeys.MUSIC_ACCESS, granted)
        refreshMusicAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!graph.device[DeviceKeys.ONBOARDING_DONE]) {
            // First run: the welcome and permission pages come first, and open this screen when they are done, with what it was asked for.
            startActivity(Intent(this, OnboardingActivity::class.java).putExtras(intent))
            finish()
            return
        }
        refreshMusicAccess()
        enableEdgeToEdge()
        // enableEdgeToEdge() leaves the navigation bar contrast scrim on (3-button navigation, API 29+); One UI apps draw without it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContentView(R.layout.activity_main)
        applySystemBarAppearance()

        frame = findViewById(R.id.shell_frame)
        tabStrip = findViewById(R.id.tab_strip)
        header = findViewById(R.id.floating_header)
        dock = findViewById(R.id.search_dock)
        pager = findViewById(R.id.tab_pager)
        floating = findViewById(R.id.floating_bottom)
        miniPlayer = findViewById(R.id.mini_player)
        side = findViewById<ResponsivePaneLayout?>(R.id.side_pane)?.let(::SidePane)
        mainColumn = findViewById(R.id.main_column)
        searchHost = findViewById(R.id.search_host)
        // The toolbar is fixed (expandable off in the layout: no large title, nothing collapses). SESL 9's floating toolbar would
        // still scroll the bar away with the page, and with it the way to Settings.
        frame.appBarLayout.setUseFloatingToolbar(false)
        frame.onFlatPage()
        if (hasSideMenu) {
            // Beside the side menu the tabs keep in from the sides by themselves, as on a phone; the page's title begins where they do.
            frame.runToEdges()
            frame.toolbar.run { setContentInsetsRelative(resources.getDimensionPixelSize(R.dimen.tab_page_side), contentInsetEnd) }
        }
        glass = FloatingGlass.attach(floating)

        // Folded or unfolded since the state was saved: the pages the fragment manager brought back belonged to the other layout's
        // pager, whose state was dropped (onRestoreInstanceState). The new pager makes its own.
        if (savedInstanceState != null && savedInstanceState.getString(KEY_FORM) != form) dropRestoredPages()
        currentTab = MainTab.byId(savedInstanceState?.getString(KEY_TAB))

        setupPages()
        setupBack()
        setupHeader()
        followSearchPlace()
        setupPager()
        setupSide()
        setupFloating()
        setupMiniPlayer()
        setupPanel(savedInstanceState?.getBoolean(KEY_PLAYER_OPEN) == true)
        setupToolbarMenu()
        UpdateNotice.follow(this)
        applyTabs(viewModel.tabs.value, initial = true)
        pages.start()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.tabs.collect { applyTabs(it) } }
        }
        followOffline()
        // While the app is open the account's library is pulled again every half hour (never in the background).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    graph.syncOnlineLibraryIfDue()
                    kotlinx.coroutines.delay(com.fahadali.onemusic.LIBRARY_SYNC_MS / 6)
                }
            }
        }
        if (savedInstanceState == null) {
            takeTab(intent)
            takeOpenPlayer(intent)
            takeManagePlaylists(intent)
            takePage(intent)
        }
        // Searching when the screen was made again (turned, folded, unfolded): the search page came back; search mode comes back with it.
        if (searchPage() != null) frame.post { if (!isFinishing) if (pages.any) keepSearchUnder() else startSearch(again = true) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeTab(intent)
        takeOpenPlayer(intent)
        takeManagePlaylists(intent)
        takePage(intent)
    }

    /**
     * The playback notification, the lock screen or the Now Bar was tapped ([EXTRA_OPEN_PLAYER]): Now Playing grows out of the mini
     * player as soon as the mini player shows the song. The request is used once, and lapses if nothing is loaded by then.
     */
    /** Settings > Manage playlists: the Playlists tab, selecting. */
    private fun takeManagePlaylists(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_MANAGE_PLAYLISTS, false) != true) return
        intent.removeExtra(EXTRA_MANAGE_PLAYLISTS)
        if (MainTab.PLAYLISTS !in adapter.tabs) return
        selectRequest = MainTab.PLAYLISTS
        showTab(MainTab.PLAYLISTS)
    }

    /** A shortcut's tab ([EXTRA_TAB]), if it is one that shows. */
    private fun takeTab(intent: Intent?) {
        val tab = MainTab.byId(intent?.getStringExtra(EXTRA_TAB)) ?: return
        if (tab == MainTab.SPOTIFY) {
            intent?.getStringExtra(SpotifyTabFragment.EXTRA_LINK)?.let { url ->
                intent.removeExtra(SpotifyTabFragment.EXTRA_LINK)
                if (tab in adapter.tabs) {
                    val spotify by viewModels<SpotifyViewModel>()
                    spotify.shared(url)
                } else SettingsActivity.open(this, SettingsActivity.Page.SPOTIFY) {
                    putExtra(SpotifyTabFragment.EXTRA_LINK, url)
                }
            }
        }
        intent?.removeExtra(EXTRA_TAB)
        if (tab in adapter.tabs) showTab(tab)
    }

    private var selectRequest: MainTab? = null

    override fun takeSelectRequest(tab: MainTab): Boolean {
        if (selectRequest != tab || currentTab != tab) return false
        selectRequest = null
        return true
    }

    private fun takeOpenPlayer(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) != true || !::miniPlayer.isInitialized) return
        intent.removeExtra(EXTRA_OPEN_PLAYER)
        openPlayerUntil = SystemClock.uptimeMillis() + OPEN_PLAYER_WAIT_MS
        openPendingPlayer()
    }

    /** Opens Now Playing if a request for it is waiting and the mini player has a song. */
    private fun openPendingPlayer() {
        if (openPlayerUntil == 0L) return
        if (SystemClock.uptimeMillis() > openPlayerUntil) {
            openPlayerUntil = 0L
            return
        }
        if (miniPlayer.state.idle || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        openPlayerUntil = 0L
        miniPlayer.doOnLayout { if (!isFinishing) openPlayer() }
    }

    /**
     * The mini player follows playback while the screen is started (the connection is held meanwhile, and let go a little after it
     * stops, so turning or folding the phone never reconnects). Its glyph morphs only for changes it sees on screen.
     */
    private fun setupMiniPlayer() {
        graph.playbackClient.bind(this)
        miniPlayer.listener = object : MiniPlayerView.Listener {
            override fun onPlayPause() = player.playPause()
            override fun onNext() = player.next()
            override fun onPrevious() = player.previous()
            override fun onPlayIdle() {
                pages.top?.let { return it.playAll() }
                val tab = currentTab ?: return
                (supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(tab)) as? PlayAllPage)?.playAll()
            }

            override fun onOpen() = openPlayer()

            override fun onQueue() {
                if (miniPlayer.state.spotify) ConnectQueueSheet.show(this@MainActivity)
                else if (!miniPlayer.state.idle) QueueActivity.open(this@MainActivity)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    player.state.collect {
                        miniPlayer.bind(it)
                        openPendingPlayer()
                    }
                }
                launch { player.position.collect(miniPlayer::setPosition) }
                launch {
                    // A file opened from another app, a voice request or the Play shortcut started to play.
                    graph.playerAskedAt.collect { at ->
                        if (at == 0L || !graph.playerAskedAt.compareAndSet(at, 0L)) return@collect
                        openPlayerUntil = at + OPEN_PLAYER_WAIT_MS
                        openPendingPlayer()
                    }
                }
            }
        }
    }

    /**
     * Now Playing over the main screen, in this window: it grows out of the mini player (tap, pull up, the notification) and folds back
     * into it. [open]: it was open when the screen was last saved.
     */
    private fun setupPanel(open: Boolean) {
        val content = findViewById<FrameLayout>(android.R.id.content)
        panel = NowPlayingPanel(this, content, frame, miniPlayer, nowPlaying, mainLightBars = ::mainLightBars)
        // Audio files dragged over from another app play.
        FileDrop(this)
        // Under the sheet the pill's glass is left alone; the frame the sheet has folded back into it, it is set up again on the page.
        panel.onCover = {
            glass.cover(it)
            header?.glass?.cover(it)
            dock?.glass?.cover(it)
            circle?.glass?.cover(it)
            SelectionTop.of(frame)?.glass?.cover(it)
            railBar?.glass?.cover(it)
            side?.glass?.cover(it)
            pages.top?.glass?.forEach { glass -> glass.cover(it) }
        }
        panel.searchesUnder = { frame.isSearchMode || pages.top?.searching == true }
        miniPlayer.glass = glass.blurred
        glass.onBlur = { miniPlayer.glass = it }
        BarColour.follow(this, panel, miniPlayer)
        panel.restore(open)
    }

    /** A search has started, here or on an opened page: with the player over it Back is still the player's. */
    fun playerTakesBack() = panel.takeBackFirst()

    /** Now Playing, out of the mini player (only when something is loaded). */
    private fun openPlayer() {
        if (miniPlayer.state.idle) return
        panel.expand()
    }

    override val rowPool: RecyclerView.RecycledViewPool by lazy {
        RecyclerView.RecycledViewPool().apply {
            // A screenful of rows and a little more, for each kind the tabs show.
            setMaxRecycledViews(LibraryListAdapter.TYPE_SONG, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_ALBUM_ROW, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_ARTIST_ROW, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_FOLDER_ROW, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_GENRE_ROW, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_COMPOSER_ROW, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_ALBUM_TILE, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_ARTIST_TILE, POOLED_ROWS)
            setMaxRecycledViews(LibraryListAdapter.TYPE_PLAYLIST_ROW, POOLED_ROWS)
            // The one item of its kind keeps its cards with it.
            setMaxRecycledViews(LibraryListAdapter.TYPE_CARDS, 1)
        }
    }

    override val cardPool: RecyclerView.RecycledViewPool by lazy { CardAdapter.newPool() }

    override fun openOnline(target: OnlineTarget) = OnlineDetailFragment.open(this, target)

    override fun rememberScroll(tab: MainTab, position: IntArray?) {
        if (position == null) viewModel.scrolls.remove(tab) else viewModel.scrolls[tab] = position
    }

    override fun takeScroll(tab: MainTab): IntArray? = viewModel.scrolls.remove(tab)

    override fun rememberState(tab: MainTab, state: Bundle?) {
        if (state == null) viewModel.states.remove(tab) else viewModel.states[tab] = state
    }

    override fun takeState(tab: MainTab): Bundle? = viewModel.states.remove(tab)

    /**
     * Selection mode on a tab: the toolbar's action mode ("N selected") and the selection actions in the mini player's place.
     * Meanwhile the pages stay where they are: no swiping, the tab row grey and the side menu locked.
     */
    override val selectionBar: SelectionBar by lazy {
        SelectionBar(frame, findViewById<BottomNavigationView>(R.id.edit_bar), miniPlayer) { on ->
            pager.isUserInputEnabled = !on && !hasSideMenu
            tabStrip.setTabsEnabled(!on)
            side?.locked = on
            header?.selecting = on
            useToolbar(on)
            tellSelection()
            selectionBack.isEnabled = on
            placeCircle()
            updateBottomRoom()
        }
    }

    /** Back while selecting ends selection mode (before Back's other uses). */
    private val selectionBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = selectionBar.end()
    }

    override fun setTabPlayable(tab: MainTab, playable: Boolean) {
        if (playable) playableTabs += tab else playableTabs -= tab
        updateIdlePlay()
    }

    /** The idle mini player's Play plays the page that shows. */
    private fun updateIdlePlay() = miniPlayer.setIdlePlayEnabled(pages.top?.playable ?: (currentTab in playableTabs))

    // The phone layout and the large-screen one share their ids on views that are not the same. Folding or unfolding (also split
    // screen, DeX) recreates this screen with the other one, and the state one of them saved is not for the other's views. The form
    // that saved the state is remembered; when it no longer matches, the views' saved state is dropped. The open tab and the view
    // model are kept.
    //
    // The pager restores the page index it had when the state was saved. The tabs may have changed since (Manage tabs while this
    // screen was in the background, then a theme change or process death recreated it), so that index can belong to another tab now:
    // the open tab ([currentTab], saved by id) decides, never the index.
    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        if (savedInstanceState.getString(KEY_FORM) != form) savedInstanceState.remove(KEY_VIEW_HIERARCHY)
        super.onRestoreInstanceState(savedInstanceState)
        val tab = currentTab?.takeIf { it in adapter.tabs } ?: adapter.tabs.firstOrNull() ?: return
        val index = adapter.tabs.indexOf(tab)
        if (pager.currentItem != index) pager.setCurrentItem(index, false)
        onTabShown(tab)
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings (the permission may have been turned on or off there) or from its prompt.
        refreshMusicAccess()
        wakeGlass()
    }

    private fun refreshMusicAccess() {
        music.value = Permissions.music(this, graph.device)
    }

    override fun requestMusicAccess() {
        when (Permissions.music(this, graph.device)) {
            Access.ALLOWED -> refreshMusicAccess()
            Access.ASK -> {
                Permissions.beforeAsking(this, graph.device, Permissions.musicPermission, DeviceKeys.MUSIC_ACCESS)
                askMusic.launch(Permissions.musicPermission)
            }
            Access.OPEN_SETTINGS -> Permissions.openAppSettings(this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_FORM, form)
        currentTab?.let { outState.putString(KEY_TAB, it.id) }
        if (::panel.isInitialized) outState.putBoolean(KEY_PLAYER_OPEN, panel.isOpen)
    }

    /** Opens [tab] (when it is visible); the open tab again scrolls its page back to the top. */
    override fun selectTab(tab: MainTab) {
        val index = adapter.tabs.indexOf(tab)
        if (index < 0) return
        if (tab == currentTab && pager.currentItem == index) {
            reselect(tab)
            return
        }
        pager.setCurrentItem(index, false)
    }

    private fun reselect(tab: MainTab) {
        reselected.tryEmit(tab)
    }

    private fun dropRestoredPages() {
        val fm = supportFragmentManager
        val stale = fm.fragments.filterIsInstance<TabPageFragment>()
        if (stale.isEmpty()) return
        fm.beginTransaction().apply { stale.forEach { remove(it) } }.commitNow()
    }

    private fun setupPager() {
        adapter = TabPagerAdapter(this)
        // The first tabs go in before the pager has the adapter: a data change after that marks the pager's page as unknown, and its
        // first layout (beside the side menu, before the page has its width) then took the first tab over the one being restored.
        adapter.submit(viewModel.tabs.value.visible)
        pager.adapter = adapter
        // The pages next to the open one are built ahead, so a swipe never waits for a page to be made.
        pager.offscreenPageLimit = 1
        // Beside the side menu the pages move with it only, as the pages of Samsung's apps do on a large screen.
        pager.isUserInputEnabled = !hasSideMenu
        // The pager's first layout can come before its pane has a width (the page beside the side menu, after unfolding): that layout shows the
        // first page whatever page is open. Once the pane has its width, the pages go back to the open one.
        pager.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left > 0 && oldRight - oldLeft == 0) {
                val pages = pager.getChildAt(0) as? RecyclerView ?: return@addOnLayoutChangeListener
                pages.post {
                    val shown = (pages.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: return@post
                    if (shown != pager.currentItem && pager.currentItem in adapter.tabs.indices) pages.scrollToPosition(pager.currentItem)
                }
            }
        }
        tabStrip.setupWithPager(pager) { position -> getString(adapter.tabs[position].labelRes) }
        tabStrip.onReselect = { position -> adapter.tabs.getOrNull(position)?.let(::reselect) }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                pagerAt = position + positionOffset
                followPages()
            }

            override fun onPageSelected(position: Int) {
                adapter.tabs.getOrNull(position)?.let(::onTabShown)
                settleGlass()
            }

            // The pages move sideways under the pill: the glass is set up again once they rest, so it does not keep the last page.
            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_IDLE) settleGlass()
            }
        })
    }

    /** The visible tabs changed (Manage tabs) or are first shown: pages, tab row and side menu follow; the open tab stays open if it can. */
    private fun applyTabs(arrangement: TabArrangement, initial: Boolean = false) {
        val visible = arrangement.visible
        if (!initial && visible == adapter.tabs) return
        val keep = currentTab?.takeIf { it in visible } ?: visible.first()
        adapter.submit(visible)
        side?.menu?.show(visible)
        pager.setCurrentItem(visible.indexOf(keep), false)
        onTabShown(keep)
    }

    private fun onTabShown(tab: MainTab) {
        currentTab = tab
        toFirstTab.isEnabled = tab != adapter.tabs.firstOrNull() && !searching
        // Unfolded there is no tab row to say which page this is, and the closed side menu shows icons only.
        if (hasSideMenu) frame.setTitle(getString(tab.labelRes))
        side?.menu?.current = tab
        updateTabMenu()
        updateIdlePlay()
    }

    /**
     * Large screens: the side menu ([SidePane]) has a row for each visible tab, in order; the open tab again scrolls back to the top.
     * Your listening and Settings are its last rows.
     */
    private fun setupSide() {
        val side = side ?: return
        railBar = FloatingPageBar(
            frame, list = null, scrolled = { range -> if (searching) 0 else currentTab?.let { offsets[it] }?.coerceAtMost(range) ?: 0 },
        ) { room ->
            topRoom.value = room
            placeSearchPage()
        }
        side.menu.onSettings = {
            side.close()
            openSettings(SubPages.Place.START)
        }
        side.menu.onListening = {
            side.close()
            ListeningFragment.open(this)
        }
        side.menu.onTab = { tab ->
            side.close()
            // The open tab again, with pages over it: back to it, and no more than that.
            if (pages.any && !searchAside && tab == currentTab) pages.closeAll(moves = true) else showTab(tab)
        }
    }

    /**
     * The floating mini player stands above the gesture bar: the page frame pads its bottom for the keyboard only (the pages run to
     * the screen's edge), so the part of the navigation bar it leaves is added under the player. The pages keep their last line clear
     * of both ([pageBottomRoom]). It is the same beside the side menu.
     */
    private fun setupFloating() {
        val gap = resources.getDimensionPixelSize(R.dimen.floating_bar_gap)
        val whole = findViewById<View?>(R.id.side_pane)?.parent as? WholeHeightLayout
        fun room(gestureBar: Int) {
            val extra = (gestureBar - frame.paddingBottom).coerceAtLeast(0)
            navBarRoom = extra
            placeFloating()
            floating.setWindowBottomInset(extra + gap)
        }
        var gestureBar = 0
        // The keyboard comes up over the gesture bar: the bar's room is given back as the keyboard takes it, not all at once at the end.
        (frame as? PageFrameLayout)?.onKeyboardRoom = {
            if ((gestureBar - frame.paddingBottom).coerceAtLeast(0) != navBarRoom) room(gestureBar)
        }
        ViewCompat.setOnApplyWindowInsetsListener(floating) { v, insets ->
            // Beside the side menu the frame is not told of the bar (WholeHeightLayout).
            gestureBar = whole?.gestureBar ?: insets.pageBars.bottom
            room(gestureBar)
            placePages()
            insets
        }
        floating.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) updateBottomRoom()
        }
        updateBottomRoom()
    }

    /** Search as a round button beside the mini player ([Keys.SEARCH_AT_BOTTOM]); null: it is in the header, or in the toolbar. */
    private var circle: SearchCircle? = null
    private var searchAtBottom = false

    private fun followSearchPlace() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { graph.settings.flow(Keys.SEARCH_AT_BOTTOM).collect(::placeSearch) }
        }
    }

    private fun placeSearch(atBottom: Boolean) {
        if (searchAtBottom == atBottom) return
        searchAtBottom = atBottom
        header?.search?.isVisible = !atBottom
        updateTabMenu()
        // A phone's bar has room for one of the two.
        miniPlayer.showsQueue = !atBottom || hasSideMenu
        if (atBottom && circle == null) circle = SearchCircle(floating, miniPlayer).apply {
            setOnClickListener { startSearch() }
            // Now Playing may be open over it already (the phone was folded meanwhile).
            glass.cover(this@MainActivity.glass.covered)
        }
        placeCircle()
    }

    /** The round button is there unless the field is up or songs are being picked; the bar makes room for it. */
    private fun placeCircle() {
        val circle = circle ?: return
        val on = searchAtBottom && dock?.isOpen != true && !selectionBar.active && !pages.selecting
        val field = dock
        if (on && field?.seat != null) circle.await { field.seat } else circle.show(on, animate = moves())
        val end = resources.getDimensionPixelSize(R.dimen.floating_side_padding) + circle.room
        if (end == barEnd) return
        barEnd = end
        floatingGlide?.let {
            it.cancel()
            floating.translationY = 0f
        }
        floating.updatePaddingRelative(end = end)
    }

    /** The room at the bar's end, or what that is on its way to ([moveFloating]). */
    private var barEnd = -1

    /** The floating bar above the gesture bar; while searching, above the search field, which has its place. */
    private fun placeFloating() {
        val field = dock?.takeIf { it.isOpen }
        val under = resources.getDimensionPixelSize(R.dimen.floating_bottom_padding)
        val raised = if (field == null) 0 else resources.getDimensionPixelSize(R.dimen.search_dock_height) + resources.getDimensionPixelSize(R.dimen.search_dock_gap)
        dock?.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = navBarRoom + under }
        floating.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = navBarRoom + raised }
        placeCircle()
        dockRoom = raised
        updateBottomRoom()
    }

    private var dockRoom = 0

    /** Beside the side menu the search page begins under the toolbar, or, with the field at the bottom, where the toolbar was. */
    private fun placeSearchPage() {
        if (hasSideMenu) searchHost.updatePadding(top = if (dock?.isOpen == true) frame.paddingTop else topRoom.value)
    }

    private fun updateBottomRoom() {
        val bar = floating.height.takeIf { it > 0 } ?: resources.getDimensionPixelSize(R.dimen.floating_height_guess)
        bottomRoom.value = bar + navBarRoom + dockRoom + resources.getDimensionPixelSize(R.dimen.page_bottom_room)
    }

    private fun setupToolbarMenu() {
        val toolbar = frame.toolbar
        // After the library has set up its toolbar.
        toolbar.post {
            toolbar.inflateMenu(R.menu.main_toolbar)
            updateTabMenu()
            toolbar.setOnMenuItemClickListener { onMenu(it.itemId) }
        }
    }

    /** What a toolbar item, or the same item of the header's More options, does. */
    private fun onMenu(id: Int): Boolean {
        when (id) {
            R.id.action_search -> startSearch()
            R.id.action_new_playlist ->
                (supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.PLAYLISTS)) as? LibraryPageFragment)?.onNewPlaylist()
            R.id.action_view_as -> LibraryPages.otherView(currentTab)?.let {
                graph.settings[it.key] = !graph.settings[it.key]
                updateTabMenu()
            }
            R.id.action_account -> SettingsActivity.open(this, SettingsActivity.Page.YOUTUBE_ACCOUNT, SubPages.Place.END)
            R.id.action_downloads -> openDownloads()
            R.id.action_listen_together -> SettingsActivity.open(this, SettingsActivity.Page.LISTEN_TOGETHER, SubPages.Place.END)
            R.id.action_offline_mode -> graph.device[DeviceKeys.OFFLINE_MODE] = !graph.device[DeviceKeys.OFFLINE_MODE]
            R.id.action_settings -> openSettings()
            else -> return false
        }
        return true
    }

    // The header over the pages (phones).

    private fun setupHeader() {
        val header = header ?: return
        header.search.setOnClickListener { startSearch() }
        header.create.setOnClickListener { onMenu(R.id.action_new_playlist) }
        header.more.setOnClickListener { showMore(it) }
        // The pages reach up under the status bar, out of the frame, which keeps clear of it for its toolbar.
        frame.clipToPadding = false
        frame.clipChildren = false
        (mainColumn.parent as? ViewGroup)?.clipChildren = false
        useToolbar(false)
    }

    /** The header's More options: the toolbar's overflow items as they stand. */
    private fun showMore(anchor: View) {
        updateTabMenu()
        val popup = PopupMenu(this, anchor, Gravity.END)
        popup.inflate(R.menu.main_toolbar)
        val now = frame.toolbar.menu
        popup.menu.removeItem(R.id.action_search)
        popup.menu.removeItem(R.id.action_new_playlist)
        for (item in popup.menu.children) now.findItem(item.itemId)?.let {
            item.isVisible = it.isVisible
            item.title = it.title
            item.isChecked = it.isChecked
        }
        popup.setOnMenuItemClickListener { onMenu(it.itemId) }
        popup.show()
    }

    /** The library's toolbar in place of the header's first row ([on]: selecting) or out of the way under the pages. */
    private fun useToolbar(on: Boolean) {
        if (header == null) return
        // Under the pages it takes none of the header's touches.
        val bar = frame.appBarLayout
        bar.stateListAnimator = null
        bar.outlineProvider = null
        // Over the pages while selecting: the songs run on under it.
        frame.toolbar.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        // What the library's bar says when nothing is selected, the header says, a little beside it.
        frame.toolbar.children.forEach { it.isInvisible = true }
        bar.translationZ = if (on) 1f else 0f
        bar.isInvisible = !on
        placePages()
    }

    /** What stands at the top while selecting hears whether the page is under it. (Beside the side menu the bar there says so.) */
    private fun tellSelection() {
        val header = header ?: return
        SelectionTop.of(frame)?.let {
            it.from = header::tabsPlace
            it.away = header.left
        }
    }

    /** The pages fill the screen from its very top, and nothing of them moves when another bar comes. */
    private fun placePages() {
        val header = header ?: return
        header.statusBar = frame.paddingTop
        val top = -frame.paddingTop
        val lp = mainColumn.layoutParams as ViewGroup.MarginLayoutParams
        if (lp.topMargin != top) {
            mainColumn.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = top }
        }
        topRoom.value = header.roomHeight
    }

    override fun onPageOffset(tab: MainTab, offset: Int) {
        if (offsets.put(tab, offset) == offset || header == null) return
        followPages()
    }

    /** The header is as far closed as the open page says; on the way from one page to the next, as far as the two of them say. */
    private fun followPages() {
        val header = header ?: return
        val index = pagerAt.toInt()
        fun of(i: Int) = adapter.tabs.getOrNull(i)?.let { offsets[it] }?.coerceIn(0, header.range) ?: 0
        val here = of(index)
        header.setOffset((here + (of(index + 1) - here) * (pagerAt - index)).roundToInt())
        tellSelection()
    }

    /** The screen comes back into view: the glass shows the page as it is now, and stays on ([FloatingGlass.wake]). */
    private fun wakeGlass() {
        if (!::glass.isInitialized) return
        glass.wake()
        header?.glass?.wake()
        dock?.takeIf { it.isOpen }?.glass?.wake()
        circle?.glass?.wake()
        railBar?.glass?.wake()
        side?.glass?.wake()
        pages.top?.glass?.forEach(FloatingGlass::wake)
    }

    private fun settleGlass() {
        glass.settle()
        header?.glass?.settle()
        dock?.takeIf { it.isOpen }?.glass?.settle()
        circle?.glass?.settle()
        railBar?.glass?.settle()
        pages.top?.glass?.forEach(FloatingGlass::settle)
    }

    /**
     * Offline mode as the screen shows it: "Offline mode" under the app's name and the More item checked while it is on. The first
     * time the phone goes offline after being online (once per process), a snackbar above the mini player says what still plays,
     * with a way to the downloads; coming back online says nothing.
     */
    private fun followOffline() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    graph.device.flow(DeviceKeys.OFFLINE_MODE).collect { on ->
                        val said = if (on) getString(R.string.offline_mode) else null
                        frame.setSubtitle(said)
                        header?.setSubtitle(said)
                        frame.toolbar.menu.findItem(R.id.action_offline_mode)?.isChecked = on
                    }
                }
                // Beside the side menu the toolbar's own menu opens, which nothing fills anew.
                launch { graph.party.state.map { it.members.size }.distinctUntilChanged().collect { updateTabMenu() } }
                launch {
                    graph.offlineNotice.pending.collect { due -> if (due && graph.offlineNotice.take()) showOfflineNotice() }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        wakeGlass()
        if (::pages.isInitialized) pages.openWaiting()
        com.fahadali.onemusic.ui.common.OfflineSkipNotices.screen = { showNothingReady(); true }
    }

    override fun onStop() {
        // Not kept half gone (the phone is folded, or the app left).
        if (searchLeaving) closeSearchPage()
        com.fahadali.onemusic.ui.common.OfflineSkipNotices.screen = null
        super.onStop()
    }

    /**
     * Offline, nothing ahead in the queue is on the phone (the player stopped): "Nothing in this queue is on your phone", with Play
     * downloads (every download and song whole in the song cache, shuffled). Over the player while it is open, else above it.
     */
    private fun showNothingReady() {
        val bar = if (panel.isOpen) {
            com.google.android.material.snackbar.Snackbar.make(findViewById(android.R.id.content), R.string.offline_nothing_ready, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
        } else {
            com.google.android.material.snackbar.Snackbar.make(frame, R.string.offline_nothing_ready, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).aboveFloating(frame)
        }
        bar.setAction(R.string.offline_play_downloads) { playDownloads() }.lit().show()
    }

    /** Every download and song whole in the song cache, shuffled. */
    private fun playDownloads() {
        lifecycleScope.launch {
            val songs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.fahadali.onemusic.ui.library.list.SmartList.downloaded(graph.downloadsPort.snapshot.value) +
                    graph.offlineLists.alsoReady.first()
            }
            if (songs.isEmpty()) return@launch
            val source = com.fahadali.onemusic.engine.playback.queue.QueueSource(
                getString(R.string.downloads_title), com.fahadali.onemusic.engine.model.PlaybackSourceType.PLAYLIST, "downloads",
            )
            graph.listPlayback.playAll(songs, 0, shuffle = true, source)
        }
    }

    /** "You're offline. 142 songs on this phone and downloads still play." with Downloads. The count is worked out off the main thread. */
    private fun showOfflineNotice() {
        lifecycleScope.launch {
            val count = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val local = (graph.librarySource.current() as? com.fahadali.onemusic.engine.library.LibraryState.Ready)?.songs?.size ?: 0
                local + graph.offlineReady.counts.value.total
            }
            if (graph.runtime.network.value != NetworkState.OFFLINE || isFinishing) return@launch
            val text = if (count > 0) resources.getQuantityString(R.plurals.offline_notice, count, count) else getString(R.string.offline_notice_none)
            com.google.android.material.snackbar.Snackbar.make(frame, text, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                .setAction(R.string.offline_notice_action) { openDownloads() }
                .aboveFloating(frame)
                .show()
        }
    }

    override fun openDownloads() {
        if (MainTab.DOWNLOADS in adapter.tabs) showTab(MainTab.DOWNLOADS) else DownloadsPageFragment.open(this)
    }

    /** What the bar has for the open tab alone: YouTube Music's items (Show music videos, Refresh), New playlist, View as. */
    private fun updateTabMenu() {
        val menu = frame.toolbar.menu
        menu.findItem(R.id.action_new_playlist)?.isVisible = currentTab == MainTab.PLAYLISTS
        header?.create?.isVisible = currentTab == MainTab.PLAYLISTS
        val view = LibraryPages.otherView(currentTab)
        menu.findItem(R.id.action_view_as)?.apply {
            isVisible = view != null
            if (view != null) setTitle(view.label(graph.settings[view.key]))
        }
        val together = graph.party.state.value.let { if (it.inParty) it.members.size else 0 }
        menu.findItem(R.id.action_listen_together)?.title = MenuValue.title(
            this, getString(R.string.listen_together_title),
            if (together > 0) resources.getQuantityString(R.plurals.listen_together_people, together, together) else null,
        )
        menu.findItem(R.id.action_offline_mode)?.isChecked = graph.device[DeviceKeys.OFFLINE_MODE]
        if (hasSideMenu) menu.findItem(R.id.action_search)?.isVisible = !searchAtBottom
        val youtube = currentTab == MainTab.YOUTUBE_MUSIC
        menu.findItem(R.id.action_account)?.isVisible = youtube && graph.accounts.state.value is AccountState.SignedIn
    }

    /** Back on another tab goes to the first tab; on the first tab the app closes (with the system's predictive back animation). */
    private fun setupBack() {
        // While searching at the bottom: Back ends the search (the keyboard has gone before it; the × clears the words).
        searchBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                endSearch()
            }
        }
        toFirstTab = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                adapter.tabs.firstOrNull()?.let(::selectTab)
            }
        }
        onBackPressedDispatcher.addCallback(this, toFirstTab)
        onBackPressedDispatcher.addCallback(this, searchBack)
        onBackPressedDispatcher.addCallback(this, pages.back)
        onBackPressedDispatcher.addCallback(this, selectionBack)
        side?.let { onBackPressedDispatcher.addCallback(this, it.back) }
    }

    private fun searchPage(): SearchFragment? = supportFragmentManager.findFragmentByTag(SearchFragment.TAG) as? SearchFragment

    /**
     * Search: the search field comes up under the mini player ([SearchDock]; beside the side menu the toolbar may become the field) with the
     * keyboard, and the search page covers the tabs ([SearchFragment]), the mini player still floating over it. Back closes the keyboard, then ends search; the arrow ends it. The
     * page and its words are kept through turning or folding the phone. Not while selecting.
     */
    fun startSearch(again: Boolean = false) {
        if (searching || frame.isActionMode || selectionBar.active || pages.selecting) return
        // The round button, over an opened page: back to the search it was found with, or to a new one over the tabs.
        if (pages.any) {
            val found = searchAside
            pages.closeAll(moves = found)
            if (found) return
        }
        // Asked for again while the last search is still going off: that one is over.
        if (searchLeaving) {
            closeSearchPage()
            supportFragmentManager.executePendingTransactions()
        }
        if (searchPage() == null) {
            // It fades in (below). Without this the library slides it in as well.
            supportFragmentManager.beginTransaction().setReorderingAllowed(true)
                .setCustomAnimations(R.anim.none, R.anim.none, R.anim.none, R.anim.none)
                .add(R.id.search_host, SearchFragment(), SearchFragment.TAG).commitNow()
        }
        showSearchPage(fade = !again && moves())
        // Back belongs to search mode meanwhile (keyboard, words, then search), not to the tabs.
        toFirstTab.isEnabled = false
        side?.locked = true
        // Asked of the setting itself: the screen may have been made this moment, folded or unfolded while searching.
        dock?.takeIf { !hasSideMenu || graph.settings[Keys.SEARCH_AT_BOTTOM] }?.let { return openDock(it) }
        useToolbar(true)
        glass.settle()
        frame.startSearchMode(
            object : ToolbarLayout.SearchModeListener {
                override fun onSearchModeToggle(searchView: SearchView, isActive: Boolean) {
                    if (isActive) {
                        searchField = searchView
                        searchView.queryHint = getString(R.string.search_hint)
                        // One UI 9.5's field: a pill, not bare words in the bar.
                        searchView.background = ThemeColors.roundedRect(this@MainActivity, ThemeColors.inset(this@MainActivity), SEARCH_FIELD_RADIUS_DP)
                        searchView.findViewById<TextView>(androidx.appcompat.R.id.search_src_text)
                            ?.let { TextViewCompat.setTextAppearance(it, R.style.TextAppearance_OneMusic_SearchField) }
                        // The library's plate is a little taller than the bar has room for: its round ends came out cut.
                        searchView.findViewById<View>(androidx.appcompat.R.id.search_plate_frame)?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                            height = ViewGroup.LayoutParams.MATCH_PARENT
                            topMargin = 0
                            bottomMargin = 0
                        }
                        // As far in from the pane's sides as the list under it, with air to the tabs.
                        searchView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                            height = resources.getDimensionPixelSize(R.dimen.touch_min)
                            marginStart = resources.getDimensionPixelSize(R.dimen.space_xl)
                            marginEnd = resources.getDimensionPixelSize(R.dimen.space_xl)
                        }
                        if (voiceSearch.available) {
                            searchView.seslSetOverflowMenuButtonIcon(AppCompatResources.getDrawable(this@MainActivity, dev.oneuiproject.oneui.R.drawable.ic_oui_voice))
                            searchView.seslGetOverflowMenuButton().contentDescription = getString(R.string.search_voice)
                            searchView.seslSetOnOverflowMenuButtonClickListener { voiceSearch.listen() }
                            searchView.seslSetOverflowMenuButtonVisibility(View.VISIBLE)
                        }
                        val words = searchPage()?.query.orEmpty()
                        if (words.isNotEmpty() && searchView.query.toString() != words) searchView.setQuery(words, false)
                    } else {
                        searchField = null
                        if (!searchAside) leaveSearchPage()
                    }
                }

                override fun onQueryTextSubmit(query: String): Boolean {
                    searchPage()?.submitQuery(query)
                    WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
                    return true
                }

                override fun onQueryTextChange(newText: String): Boolean {
                    searchPage()?.setQuery(newText)
                    return true
                }
            },
            ToolbarLayout.SearchModeOnBackBehavior.CLEAR_DISMISS,
        )
        playerTakesBack()
    }

    /** The search field at the bottom. The page starts right under the status bar; the toolbar stays out of the way. */
    private fun openDock(field: SearchDock) {
        field.listener = object : SearchDock.Listener {
            override fun onWords(words: String) {
                if (field.isOpen) searchPage()?.setQuery(words)
            }

            override fun onSubmit(words: String) {
                searchPage()?.submitQuery(words)
            }

            override fun onLeave() = endSearch()

            override fun onVoice() = voiceSearch.listen()
        }
        field.hasVoice = voiceSearch.available
        field.buttonLook = { circle?.look }
        field.onGone = { circle?.settle() }
        val button = circle?.takeIf { it.isShown && moves() }
        val looks = button?.look
        field.open(searchPage()?.query.orEmpty(), from = button?.becomeField(), looks = looks, animate = moves())
        searchBack.isEnabled = true
        if (hasSideMenu) frame.appBarLayout.crossfade(false, View.INVISIBLE, SEARCH_MS, Ease.EVEN)
        placeSearchPage()
        moveFloating()
        glass.settle()
    }

    /**
     * The search page comes as the tabs go, both fading. After that they are not drawn (they stay made, so ending search shows them at
     * once).
     */
    private fun showSearchPage(fade: Boolean) {
        searchHost.animate().cancel()
        searchHost.alpha = if (fade) 0f else 1f
        searchHost.visibility = View.VISIBLE
        if (!fade) {
            mainColumn.visibility = View.INVISIBLE
            return
        }
        searchHost.animate().alpha(1f).setDuration(SEARCH_MS).setInterpolator(Ease.EVEN).withEndAction {
            if (searching) mainColumn.visibility = View.INVISIBLE
            mainColumn.alpha = 1f
        }.start()
        mainColumn.animate().cancel()
        mainColumn.animate().alpha(0f).setDuration(SEARCH_MS).setInterpolator(Ease.EVEN).start()
    }

    /** Whether search comes and goes in a movement: on screen, with animations on. */
    private fun moves() = ValueAnimator.areAnimatorsEnabled() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    /**
     * [placeFloating], the mini player gliding to its new place with the search field instead of standing there at once: up or down, and
     * wider or narrower as the round search button gives its room or takes it, all on the field's own spring. It is there throughout.
     */
    private fun moveFloating() {
        val room = dockRoom
        val from = floating.paddingEnd
        val off = floating.translationY
        placeFloating()
        if (dockRoom == room) return
        floatingGlide?.cancel()
        val by = off + dockRoom - room
        // Without a round button the bar's end stays as it is.
        val to = if (circle == null) from else barEnd
        if (!moves()) {
            floating.translationY = 0f
            return
        }
        fun pose(left: Float) {
            floating.translationY = by * left
            val end = to + ((from - to) * left).roundToInt()
            if (floating.paddingEnd != end) floating.updatePaddingRelative(end = end)
        }
        // The library would let the glass follow a little later than what stands on it.
        floating.skipAnimation = true
        pose(1f)
        floatingGlide = SpringAnimation(FloatValueHolder(1f)).apply {
            spring = SpringForce(0f).setStiffness(SearchDock.SIDES_STIFFNESS).setDampingRatio(1f)
            minimumVisibleChange = GLIDE_SMALLEST
            addUpdateListener { _, left, _ -> pose(left) }
            addEndListener { glide, cancelled, _, _ ->
                if (floatingGlide === glide) floatingGlide = null
                if (!cancelled) pose(0f)
                floating.skipAnimation = false
            }
            start()
        }
    }

    private var floatingGlide: SpringAnimation? = null

    /** Ends search, wherever its field is. */
    private fun endSearch() {
        val field = dock
        if (field == null || !field.isOpen) return frame.endSearchMode()
        searchBack.isEnabled = false
        field.listener = null
        field.close()
        moveFloating()
        leaveSearchPage()
    }

    /** Search is over: the tabs are there from the first frame on, for a tap and for Back too, and the page goes off them. */
    private fun leaveSearchPage() {
        side?.locked = false
        if (hasSideMenu) frame.appBarLayout.crossfade(true, ms = SEARCH_MS, curve = Ease.EVEN)
        if (!moves()) return closeSearchPage()
        mainColumn.animate().cancel()
        if (mainColumn.visibility != View.VISIBLE) mainColumn.alpha = 0f
        mainColumn.visibility = View.VISIBLE
        mainColumn.animate().alpha(1f).setDuration(SEARCH_MS).setInterpolator(Ease.EVEN).start()
        toFirstTab.isEnabled = currentTab != adapter.tabs.firstOrNull()
        (searchHost as? QuietFrameLayout)?.quiet = true
        settleGlass()
        searchLeaving = true
        searchHost.animate().cancel()
        searchHost.animate().alpha(0f).setDuration(SEARCH_MS).setInterpolator(Ease.EVEN).withEndAction { if (!searching) closeSearchPage() }.start()
    }

    /** Search has ended, its page is still fading. */
    private var searchLeaving = false

    /** Search ended: the tabs show again, as they were. */
    private fun closeSearchPage() {
        searchLeaving = false
        searchHost.animate().cancel()
        searchPage()?.let { supportFragmentManager.beginTransaction().remove(it).commitAllowingStateLoss() }
        searchHost.visibility = View.GONE
        searchHost.alpha = 1f
        (searchHost as? QuietFrameLayout)?.quiet = false
        mainColumn.animate().cancel()
        mainColumn.alpha = 1f
        mainColumn.visibility = View.VISIBLE
        placeSearchPage()
        useToolbar(false)
        settleGlass()
        toFirstTab.isEnabled = currentTab != adapter.tabs.firstOrNull()
    }

    override fun showQuery(text: String) {
        searchField?.setQuery(text, false)
        dock?.takeIf { it.isOpen }?.setWords(text)
        searchPage()?.setQuery(text)
    }

    /** Whether search is on. */
    val searching: Boolean get() = ::frame.isInitialized && (frame.isSearchMode || dock?.isOpen == true)

    // Pages opened over the tabs.

    private fun setupPages() {
        // What floats over the pages lies over them in the frame as well: the search field, over that the round button, which stands as high
        // as its glass, and over both the player's bar, for they pass under it. (The two containers cast no shadow of their own.)
        dock?.translationZ = OpenedPages.OVER_PAGES
        floating.translationZ = OpenedPages.OVER_PAGES + resources.getDimension(com.google.android.material.R.dimen.sesl_bottom_navigation_floating_elevation)
        val stage = floating.parent as ViewGroup
        pages = OpenedPages(
            this, findViewById(R.id.opened_pages),
            PageGround(stage, setOf(R.id.opened_pages, R.id.floating_bottom, R.id.search_dock, R.id.search_circle)),
            miniPlayer, findViewById(R.id.edit_bar), pageBottomRoom,
            object : OpenedPages.Screen {
                override fun beforePage() {
                    if (panel.isOpen) panel.collapse()
                    if (selectionBar.active) selectionBar.end()
                    WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
                }

                override fun onPages() = onPagesChanged()
                override fun onPlayable() = updateIdlePlay()

                override fun onSettled() {
                    followPage()
                    wakeGlass()
                }

                override fun onFrameMade() = panel.takeBarsBack()

                override fun onSelecting(on: Boolean) {
                    side?.locked = on
                    placeCircle()
                    updateBottomRoom()
                }
            },
        )
    }

    /** The bar of the page that shows moves under the floating glass; the page's own glass is left alone while the player's sheet is over it. */
    private fun followPage() {
        glass.follow(pages.top?.bar ?: frame.appBarLayout)
        pages.top?.glass?.forEach { it.cover(glass.covered) }
    }

    private var pagesShown = false

    private fun onPagesChanged() {
        val any = pages.any
        // Found with the search page, a page lies over it, and the search field is not of that page.
        if (any && !searchAside && searchPage() != null && searching) setSearchAside(true) else if (!any && searchAside) setSearchAside(false)
        followPage()
        settleGlass()
        if (pagesShown && !any) currentTab?.let { tab ->
            (supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(tab)) as? TabPageFragment)?.onUncovered()
        }
        pagesShown = any
    }

    /** The search field is away while pages opened from the search page lie over that. */
    private var searchAside = false

    private fun setSearchAside(on: Boolean) {
        searchAside = on
        side?.locked = !on
        if (on) {
            val field = dock?.takeIf { it.isOpen } ?: return frame.endSearchMode()
            searchBack.isEnabled = false
            field.listener = null
            field.close()
            moveFloating()
        } else {
            startSearch(again = true)
            // What was found shows; the keyboard comes when the field is tapped.
            dock?.takeIf { it.isOpen }?.rest()
            searchField?.clearFocus()
        }
    }

    /** Made again with pages over the search page: that is there under them, without its field. */
    private fun keepSearchUnder() {
        showSearchPage(fade = false)
        toFirstTab.isEnabled = false
        searchAside = true
    }

    /** To [tab] from wherever the screen is: the player's sheet, the opened pages and the search close. */
    fun showTab(tab: MainTab) {
        if (panel.isOpen) panel.collapse()
        if (searchAside) {
            searchAside = false
            side?.locked = false
            closeSearchPage()
        }
        pages.closeAll(moves = false)
        if (searching) endSearch()
        selectTab(tab)
    }

    /** A page asked for from another screen or from outside the app ([PageAddress.intent]). */
    private fun takePage(intent: Intent?) {
        val (page, alone) = PageAddress.takeFrom(intent) ?: return
        if (alone && searchAside) {
            searchAside = false
            closeSearchPage()
        }
        if (alone && searching) endSearch()
        pages.open(page, alone)
    }

    // On a large screen each is a window on the side of what opened it: More options, or the side menu.

    fun openManageTabs() = SubPages.open(this, Intent(this, ManageTabsActivity::class.java), SubPages.Place.END)

    fun openSettings(place: SubPages.Place = SubPages.Place.END) = SubPages.open(this, Intent(this, SettingsActivity::class.java), place)

    /** Dark system bar icons on the light page, light ones in night mode (Now Playing sets its own while it covers the bars). */
    private fun applySystemBarAppearance() {
        val light = mainLightBars()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    private fun mainLightBars(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES

    companion object {
        /** An extra of the intent that opens this screen: open Now Playing in it (the playback notification's tap). */
        const val EXTRA_OPEN_PLAYER = "com.fahadali.onemusic.extra.OPEN_PLAYER"

        /** An extra of the intent that opens this screen: the Playlists tab in selection mode (Settings > Manage playlists). */
        const val EXTRA_MANAGE_PLAYLISTS = "com.fahadali.onemusic.extra.MANAGE_PLAYLISTS"

        /** The tab to open on ([MainTab.id]): the app icon's shortcuts. */
        const val EXTRA_TAB = "com.fahadali.onemusic.extra.TAB"

        /** The main screen on the Playlists tab, selecting, over whatever was open above it. */
        fun managePlaylists(context: android.content.Context): Intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_MANAGE_PLAYLISTS, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Rows of each kind the library tabs' shared pool keeps. */
        private const val POOLED_ROWS = 24

        /** How long a request to open Now Playing waits for the player to report its song. */
        /** The tabs and the search page stand in for each other. */
        const val SEARCH_MS = 200L

        /** The bar's glide is over this near its end (a part of the way). */
        private const val GLIDE_SMALLEST = 0.002f

        private const val SEARCH_FIELD_RADIUS_DP = 24f
        private const val OPEN_PLAYER_WAIT_MS = 3_000L

        private const val KEY_TAB = "main:tab"

        /** Whether Now Playing was open. */
        private const val KEY_PLAYER_OPEN = "main:playerOpen"

        /** Which of the two layouts the screen had ([form]). */
        private const val KEY_FORM = "main:form"

        /** Activity's own key for the window's view hierarchy state. */
        private const val KEY_VIEW_HIERARCHY = "android:viewHierarchyState"
    }
}
