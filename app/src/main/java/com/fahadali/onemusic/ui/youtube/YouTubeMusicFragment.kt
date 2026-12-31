package com.fahadali.onemusic.ui.youtube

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
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.ui.account.SignInActivity
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.common.present
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shelf.CardAdapter
import com.fahadali.onemusic.ui.shelf.ShelfKit
import com.fahadali.onemusic.ui.shelf.ShelfList
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabPageFragment
import com.fahadali.onemusic.ui.shell.keepUnder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/**
 * The YouTube Music tab: the account row (or the sign-in card, or Sign in again), the chips to its other pages, then the home feed's
 * shelves, under pull-to-refresh, loading more as its end comes on screen. Offline it keeps what it has, dimmed, or says it is
 * offline; a failed load says so with Try again. The open tab tapped again scrolls back to the top.
 */
class YouTubeMusicFragment : TabPageFragment() {

    override val layoutRes: Int get() = R.layout.fragment_shelves

    private val viewModel: YouTubeMusicViewModel by viewModels { YouTubeMusicViewModel.factory() }
    private var shelves: ShelfList? = null
    private var shownFailure = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activity = requireActivity()
        val empty = view.findViewById<EmptyStateView>(R.id.page_empty)
        val scroll = view.findViewById<View>(R.id.page_scroll)
        val refresh = view.findViewById<SwipeRefreshLayout>(R.id.shelves_refresh)
        val list = view.findViewById<RecyclerView>(R.id.shelves_list)
        val left = host?.takeState(tab)
        val kit = ShelfKit(host?.cardPool ?: CardAdapter.newPool()).also { it.scrolls.restore(left ?: savedInstanceState) }
        val cards = object : OnlineCards(activity, CardActions(activity, getString(R.string.tab_youtube_music)), viewModel::play) {
            override fun onAccount() = SettingsActivity.open(activity, SettingsActivity.Page.YOUTUBE_ACCOUNT)
            override fun onSignIn() = startActivity(SignInActivity.intent(activity, WebSessionMode.SIGN_IN))
            override fun onOfflineRow() {
                host?.openDownloads()
            }

            override fun onListening() = ListeningFragment.open(activity)

            override fun onRetryMore() = viewModel.retryMore()

            override fun onMood(mood: MoodGenre, chosen: Boolean) = viewModel.choose(mood.takeUnless { chosen })
        }
        val shelves = ShelfList(list, cards, kit, onEnd = viewModel::loadMore)
        this.shelves = shelves
        shelves.restorePlace(left)
        followTop(list)
        refresh.setOnRefreshListener { viewModel.refresh() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.ui.collect { ui ->
                        ui ?: return@collect
                        val message = ui.message
                        if (message == null) shelves.submit(ui.items)
                        refresh.present(message == null)
                        scroll.present(message != null)
                        if (message != null) showMessage(empty, message)
                        refresh.isRefreshing = ui.refreshing
                        if (ui.refreshFailed && !shownFailure) {
                            Snackbar.make(list, R.string.ytm_refresh_failed, Snackbar.LENGTH_LONG)
                                .setAction(R.string.ytm_try_again) { viewModel.refresh() }
                                .aboveFloating(list)
                                .show()
                        }
                        shownFailure = ui.refreshFailed
                    }
                }
                launch { viewModel.nowPlaying.collect { shelves.setPlaying(it.song, it.running) } }
                launch {
                    viewModel.event.collect { list.snack(R.string.ytm_play_failed) }
                }
            }
        }
    }

    private fun showMessage(empty: EmptyStateView, message: PageMessage) {
        when (message) {
            PageMessage.OFFLINE -> OfflineEmpty.bind(empty, manual = false, host)
            PageMessage.OFFLINE_MODE -> OfflineEmpty.bind(empty, manual = true, host)
            PageMessage.ERROR -> {
                empty.bind(R.string.ytm_error_title, R.string.ytm_error_text)
                empty.setAction(R.string.ytm_try_again) { viewModel.refresh() }
            }
            PageMessage.EMPTY -> {
                empty.bind(R.string.ytm_empty_title, R.string.ytm_empty_text)
                empty.setAction(0)
            }
        }
    }

    /** The tab came on screen (the pager resumes only the tab shown): after a play, the lead recently played shelf is fetched again. */
    override fun onResume() {
        super.onResume()
        viewModel.onShown()
    }

    override fun onUncovered() = viewModel.onShown()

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
        fun newInstance() = YouTubeMusicFragment().apply { arguments = bundleOf(ARG_TAB to MainTab.YOUTUBE_MUSIC.id) }
    }
}
