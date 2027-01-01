package com.fahadali.onemusic.ui.spotify

import android.os.Bundle
import android.view.View
import androidx.activity.addCallback
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.shelf.CardAdapter
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shelf.ShelfChip
import com.fahadali.onemusic.ui.shelf.ShelfKit
import com.fahadali.onemusic.ui.shelf.ShelfList
import com.fahadali.onemusic.ui.youtube.CardActions
import com.fahadali.onemusic.ui.youtube.OnlineCards
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabPageFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

class SpotifyTabFragment : TabPageFragment() {
    override val layoutRes get() = R.layout.fragment_spotify
    private val model: SpotifyViewModel by activityViewModels()
    private var list: RecyclerView? = null
    private var shelves: ShelfList? = null
    private var music = SpotifyHome()
    private val imports = SpotifyImportFlow(this)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<View>(R.id.page_scroll).visibility = View.GONE
        val rows = SpotifyRows()
        val recycler = view.findViewById<RecyclerView>(R.id.spotify_list)
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = rows
        recycler.itemAnimator = null
        list = recycler
        val feed = view.findViewById<RecyclerView>(R.id.spotify_home)
        val scroll = view.findViewById<View>(R.id.page_scroll)
        val empty = view.findViewById<EmptyStateView>(R.id.page_empty)
        setupMusic(feed, savedInstanceState)
        empty.bind(R.drawable.ic_spotify_mono, R.string.spotify_empty_title, R.string.spotify_empty_text)
        empty.setAction(R.string.spotify_get_started) { imports.chooseImport() }
        followTop(recycler)
        val back = requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, false) { model.reviewing(false) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    val connect = imports.hasConnect
                    val library = combine(model.state.map { it.library }.distinctUntilChanged(), model.saved) { names, saved ->
                        withContext(Dispatchers.Default) { SpotifyHome.build(view.resources, saved.orEmpty(), names, connect) }
                    }
                    combine(model.state, library, SpotifyScanService.status) { state, page, scan ->
                        Triple(state, page, scan)
                    }.collectLatest { (state, page, scan) ->
                        music = page
                        val reviewing = state.reviewing && (state.preview != null || state.loading || state.saving)
                        back.isEnabled = reviewing && !state.saving
                        val banner = imports.banner(state, scan)
                        if (!reviewing) {
                            val pending = state.link
                            if (pending != null) {
                                imports.link(pending)
                                model.shared("")
                            }
                            if (!state.loading) state.status?.let { view.snack(it); model.clearStatus() }
                            val nothing = music.items.isEmpty() && banner == null
                            scroll.isVisible = nothing
                            empty.present(nothing)
                            feed.isVisible = !nothing
                            recycler.isVisible = false
                            shelves?.submit(if (banner == null) music.items else listOf(banner) + music.items)
                            return@collectLatest
                        }
                        feed.isVisible = false
                        scroll.isVisible = false
                        recycler.isVisible = true
                        rows.submit(imports.reviewRows(state), state.preview?.source?.id ?: "progress")
                    }
                } finally {
                    back.isEnabled = false
                }
            }
        }
    }

    private fun setupMusic(feed: RecyclerView, saved: Bundle?) {
        val activity = requireActivity()
        val left = host?.takeState(tab)
        val kit = ShelfKit(host?.cardPool ?: CardAdapter.newPool()).also { it.scrolls.restore(left ?: saved) }
        val actions = CardActions(activity, getString(R.string.spotify_tab))
        val cards = object : OnlineCards(activity, actions, { song ->
            model.playImported(music.songs, music.songs.indexOf(song))
        }) {
            override fun onChip(chip: ShelfChip) {
                when (chip) {
                    SpotifyChip.SHUFFLE -> model.playImported(music.songs.shuffled(), 0)
                    SpotifyChip.CANCEL, SpotifyChip.DISMISS, SpotifyChip.REVIEW -> imports.bannerAction(chip)
                    SpotifyChip.IMPORT -> imports.chooseImport()
                    SpotifyChip.CONNECT -> imports.openConnect()
                    SpotifyChip.LIKED -> {
                        val copy = music.playlists.firstOrNull { it.spotifyId == SpotifyBrowserActivity.LIKED }
                        if (copy == null) imports.browse(SpotifyBrowserActivity.LIKED) else DetailFragment.open(activity, copy.id)
                    }
                    else -> Unit
                }
            }

            override fun onCard(card: ShelfCard, view: View) {
                if (card.target == CardTarget.None) imports.browse(card.key) else super.onCard(card, view)
            }

            override fun onCardMore(card: ShelfCard, anchor: View): Boolean {
                val copy = music.playlists.firstOrNull { it.id == (card.target as? CardTarget.Kept)?.key }
                if (copy == null) return super.onCardMore(card, anchor)
                imports.savedActions(copy)
                return true
            }
        }
        val page = ShelfList(feed, cards, kit, grid = true)
        shelves = page
        page.restorePlace(left)
        followTop(feed)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                activity.graph.playbackClient.snapshot.map { it.current to it.playWhenReady }
                    .distinctUntilChanged().collect { (song, running) -> page.setPlaying(song, running) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shelves?.saveState(outState)
    }

    override fun onBottomRoom(room: Int) {
        list?.updatePadding(bottom = room)
        shelves?.setBottomRoom(room)
    }
    override fun onTopRoom(room: Int) {
        list?.updatePadding(top = room)
        shelves?.setTopRoom(room)
    }
    override fun scrollToTop(scroll: NestedScrollView) {
        if (shelves?.list?.isShown == true) shelves?.scrollToTop() else list?.scrollToPosition(0)
    }

    override fun onDestroyView() {
        imports.dismiss()
        host?.rememberState(tab, shelves?.savePlace())
        shelves = null
        music = SpotifyHome()
        list?.adapter = null
        list = null
        super.onDestroyView()
    }

    companion object {
        const val EXTRA_LINK = "com.fahadali.onemusic.extra.SPOTIFY_LINK"
        fun newInstance() = SpotifyTabFragment().apply { arguments = bundleOf(ARG_TAB to MainTab.SPOTIFY.id) }
    }
}
