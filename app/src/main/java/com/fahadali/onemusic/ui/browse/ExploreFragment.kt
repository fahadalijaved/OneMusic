package com.fahadali.onemusic.ui.browse

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.shelf.CardAdapter
import com.fahadali.onemusic.ui.shelf.ShelfKit
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfList
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabPageFragment
import com.fahadali.onemusic.ui.shell.keepUnder
import com.fahadali.onemusic.ui.youtube.CardActions
import com.fahadali.onemusic.ui.youtube.OnlineCards
import kotlinx.coroutines.launch

/**
 * The Explore tab (off unless turned on in Manage tabs): the Explore page's content (new releases, the Charts block, trending videos,
 * Moods & genres), loading while it is fetched and saying so when it is offline or failed.
 */
class ExploreFragment : TabPageFragment() {

    override val layoutRes: Int get() = R.layout.fragment_shelves

    private val viewModel: BrowsePageViewModel by viewModels { BrowsePageViewModel.Factory }
    private var shelves: ShelfList? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activity = requireActivity()
        val empty = view.findViewById<EmptyStateView>(R.id.page_empty)
        val scroll = view.findViewById<View>(R.id.page_scroll)
        val refresh = view.findViewById<SwipeRefreshLayout>(R.id.shelves_refresh)
        val list = view.findViewById<RecyclerView>(R.id.shelves_list)
        val left = host?.takeState(tab)
        val kit = ShelfKit(host?.cardPool ?: CardAdapter.newPool()).also { it.scrolls.restore(left ?: savedInstanceState) }
        val cards = object : OnlineCards(activity, CardActions(activity, getString(R.string.tab_explore)), viewModel::play) {
            override fun onShowAll(header: PageItem.Header) = BrowsePageFragment.showAllOf(activity, header) ?: super.onShowAll(header)
            override fun onCountry(anchor: View) = BrowsePageFragment.countryMenu(
                activity, anchor, (viewModel.ui.value as? BrowseUi.Ready)?.countries.orEmpty(), viewModel.countryCode, viewModel::selectCountry,
            )
            override fun onCharts() = BrowsePageFragment.open(activity, BrowseKind.CHARTS, getString(BrowseKind.CHARTS.titleRes))
        }
        // A grid list: Explore's Moods & genres tiles sit side by side; every other row spans it.
        val shelves = ShelfList(list, cards, kit, grid = true)
        list.post { if (this.shelves === shelves) viewModel.setSpans(shelves.adapter.sizes.gridSpans) }
        this.shelves = shelves
        shelves.restorePlace(left)
        followTop(list)
        refresh.setOnRefreshListener {
            activity.graph.onlineExplore.load()
            refresh.isRefreshing = false
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.ui.collect { ui ->
                        // Loading: the list's spinner row; then the shelves.
                        val rows = (ui as? BrowseUi.Ready)?.items ?: if (ui == BrowseUi.Loading) listOf(PageItem.Loading) else null
                        rows?.let { shelves.submit(it) }
                        refresh.present(rows != null)
                        scroll.present(rows == null)
                        when (ui) {
                            BrowseUi.Loading -> Unit
                            // Explore offline: the YouTube Music tab's empty state (Go to Downloads, or Turn off Offline mode).
                            BrowseUi.Offline -> com.fahadali.onemusic.ui.youtube.OfflineEmpty.bind(
                                empty,
                                manual = activity.graph.runtime[com.fahadali.onemusic.engine.runtime.OFFLINE_REASON] ==
                                    com.fahadali.onemusic.engine.runtime.OfflineReason.OFFLINE_MODE,
                                host,
                            )
                            BrowseUi.Failed -> {
                                empty.bind(R.string.online_page_error_title, R.string.ytm_error_text)
                                empty.setAction(R.string.ytm_try_again) { viewModel.retry() }
                            }
                            BrowseUi.Empty -> {
                                empty.bind(R.string.empty_explore_title, R.string.empty_explore_text)
                                empty.setAction(0)
                            }
                            is BrowseUi.Ready -> Unit
                        }
                    }
                }
                launch { activity.graph.playbackClient.snapshot.collect { shelves.setPlaying(it.current, it.playWhenReady) } }
                launch {
                    viewModel.playFailed.collect { requireView().snack(R.string.ytm_play_failed) }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shelves?.saveState(outState)
    }

    override fun onDestroyView() {
        host?.rememberState(tab, shelves?.savePlace())
        shelves = null
        super.onDestroyView()
    }

    override fun onBottomRoom(room: Int) {
        shelves?.setBottomRoom(room)
    }

    override fun onTopRoom(room: Int) {
        shelves?.setTopRoom(room)
        view?.findViewById<SwipeRefreshLayout>(R.id.shelves_refresh)?.keepUnder(room)
    }

    override fun scrollToTop(scroll: NestedScrollView) {
        val shelves = shelves
        if (shelves != null && shelves.list.isShown) shelves.scrollToTop() else super.scrollToTop(scroll)
    }

    companion object {
        fun newInstance() = ExploreFragment().apply {
            arguments = bundleOf(ARG_TAB to MainTab.EXPLORE.id, BrowsePageViewModel.KEY_KIND to BrowseKind.EXPLORE.name)
        }
    }
}
