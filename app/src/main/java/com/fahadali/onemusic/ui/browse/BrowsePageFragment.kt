package com.fahadali.onemusic.ui.browse

import android.app.Activity
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.DynamicDrawableSpan
import android.text.style.ImageSpan
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.MenuItemCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.account.SignInActivity
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.runToEdges
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.common.spinOver
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shelf.ShelfKit
import com.fahadali.onemusic.ui.shelf.ShelfList
import com.fahadali.onemusic.ui.shell.openPage
import com.fahadali.onemusic.ui.youtube.CardActions
import com.fahadali.onemusic.ui.youtube.OnlineCards
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A page of YouTube Music cards ([BrowseKind], IA 4.19): Explore, Charts, Moods & genres, a mood, New releases, Mixes, Show all. The
 * bar stays collapsed with the page's name; Charts adds its sections as sub-tabs under it and the country to the bar's menu. The page
 * owns its carousels' pool of cards. Its kind, title and id are arguments, its saved state: made again, it loads the same page.
 */
class BrowsePageFragment : OpenedPage(PageAddress.Kind.CARDS) {

    private val viewModel: BrowsePageViewModel by viewModels { BrowsePageViewModel.Factory }
    override val layout: Int get() = R.layout.activity_browse

    private var shelves: ShelfList by ofView()
    private var empty: EmptyStateView by ofView()
    private var loading: View by ofView()
    private var tabs: TabLayout by ofView()
    private var countries: List<CountryChoice> = emptyList()
    private var shownTabs: List<String> = emptyList()
    private var country: String? = null

    override fun onPage(view: View, saved: Bundle?) {
        val activity = requireActivity()
        shownTabs = emptyList()
        country = null
        val title = viewModel.title.ifBlank { viewModel.kind.titleRes.takeIf { it != 0 }?.let(::getString).orEmpty() }
        frame.setTitle(title)
        callIt(title)
        viewModel.subtitle?.let { frame.collapsedSubtitle = it }
        empty = view.findViewById(R.id.browse_empty)
        loading = view.findViewById(R.id.browse_loading)
        val tabs = view.findViewById<TabLayout>(R.id.browse_tabs)
        this.tabs = tabs
        val kit = ShelfKit().also { it.scrolls.restore(saved) }
        val list = view.findViewById<RecyclerView>(R.id.browse_list)
        frame.runToEdges()
        val shelves = ShelfList(list, BrowseCards(activity, CardActions(activity, title), viewModel), kit, grid = true)
        this.shelves = shelves
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = viewModel.selectTab(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = shelves.scrollToTop()
        })
        list.post { viewModel.setSpans(shelves.adapter.sizes.gridSpans) }
        chrome.keepInView(empty)
        // Charts have their tabs under the bar; without tabs the list itself runs up under it.
        chrome.floatBar(list, overList = { !tabs.isVisible }, setTopRoom = shelves::setTopRoom)
        if (viewModel.kind == BrowseKind.CHARTS) onceBarIsSetUp {
            val toolbar = frame.toolbar
            val item = toolbar.menu.add(Menu.NONE, R.id.menu_filter, 0, R.string.charts_country)
            item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
            nameCountry(item)
            toolbar.setOnMenuItemClickListener { picked ->
                if (picked.itemId == R.id.menu_filter) showCountries(toolbar.children.last())
                picked.itemId == R.id.menu_filter
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.ui.collect(::render) }
                // Signed in from here: the mixes are asked for again.
                if (viewModel.kind == BrowseKind.MIXES) launch {
                    activity.graph.runtime.account.map { it is AccountState.SignedIn }.distinctUntilChanged()
                        .collect { if (it && viewModel.ui.value == BrowseUi.Empty) viewModel.retry() }
                }
                launch {
                    activity.graph.playbackClient.snapshot.collect { shelves.setPlaying(it.current, it.playWhenReady) }
                }
                launch {
                    viewModel.playFailed.collect { view.snack(R.string.ytm_play_failed) }
                }
            }
        }
    }

    override fun onBottomRoom(room: Int) = shelves.setBottomRoom(room)

    override fun save(out: Bundle) {
        shelves.saveState(out)
        chrome.save(out)
    }

    private fun render(ui: BrowseUi) {
        val ready = ui as? BrowseUi.Ready
        ready?.let {
            countries = it.countries
            if (it.country != null && it.country != country) {
                country = it.country
                frame.toolbar.menu.findItem(R.id.menu_filter)?.let(::nameCountry)
            }
            showTabs(it.tabs, it.tab)
            shelves.submit(it.items)
        }
        tabs.isVisible = ready != null && ready.tabs.size > 1
        shelves.list.isVisible = ready != null
        loading.spinOver(ui == BrowseUi.Loading)
        empty.present(ui == BrowseUi.Offline || ui == BrowseUi.Failed || ui == BrowseUi.Empty)
        when (ui) {
            BrowseUi.Offline -> {
                empty.bind(R.string.ytm_offline_title, R.string.online_page_offline_text)
                empty.setAction(R.string.ytm_try_again) { viewModel.retry() }
            }
            BrowseUi.Failed -> {
                empty.bind(R.string.online_page_error_title, R.string.ytm_error_text)
                empty.setAction(R.string.ytm_try_again) { viewModel.retry() }
            }
            BrowseUi.Empty -> if (viewModel.kind == BrowseKind.MIXES && requireContext().graph.runtime.account.value !is AccountState.SignedIn) {
                // Mixes are made for an account.
                empty.bind(R.string.empty_youtube_music_title, R.string.empty_youtube_music_text)
                empty.setAction(R.string.account_sign_in) { startActivity(SignInActivity.intent(requireContext(), WebSessionMode.SIGN_IN)) }
            } else {
                empty.bind(R.string.browse_empty_title, R.string.browse_empty_text)
                empty.setAction(0)
            }
            else -> Unit
        }
    }

    private fun showTabs(titles: List<String>, selected: Int) {
        if (titles != shownTabs) {
            shownTabs = titles
            tabs.removeAllTabs()
            titles.forEachIndexed { i, t -> tabs.addTab(tabs.newTab().setText(t), i == selected) }
        } else if (tabs.selectedTabPosition != selected) {
            tabs.getTabAt(selected)?.select()
        }
    }

    /** The bar's country item: "Global" once the chart has said which it is. */
    private fun nameCountry(item: MenuItem) {
        val shown = country ?: return
        // With the arrow the same choice has on Explore: it opens a list.
        val arrow = requireContext().getDrawable(dev.oneuiproject.oneui.R.drawable.ic_oui_keyboard_arrow_down)?.mutate()
        item.title = if (arrow == null) shown else SpannableStringBuilder(shown).append(" \u200B").apply {
            val size = resources.getDimensionPixelSize(R.dimen.chevron_small)
            arrow.setBounds(0, 0, size, size)
            arrow.setTint(ThemeColors.textPrimary(requireContext()))
            setSpan(ImageSpan(arrow, DynamicDrawableSpan.ALIGN_CENTER), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        MenuItemCompat.setContentDescription(item, getString(R.string.charts_country_current, shown))
    }

    private fun showCountries(anchor: View) = countryMenu(requireActivity(), anchor, countries, viewModel.countryCode, viewModel::selectCountry)

    /** The cards' taps, plus Explore's own headings: Show all of New releases and Moods & genres, the Charts block. */
    private class BrowseCards(
        private val activity: FragmentActivity,
        actions: CardActions,
        private val viewModel: BrowsePageViewModel,
    ) : OnlineCards(activity, actions, { viewModel.play(it) }) {
        override fun onCard(card: ShelfCard, view: View) {
            val song = (card.target as? CardTarget.Play)?.song
            if (card.kind == CardKind.ROW && song != null && !card.unavailable) viewModel.play(song, ranked = true) else super.onCard(card, view)
        }
        override fun onShowAll(header: PageItem.Header) =
            showAllOf(activity, header) ?: openShelf(activity, header, viewModel.kind, viewModel.browseId, viewModel.params)
        override fun onCountry(anchor: View) =
            countryMenu(activity, anchor, (viewModel.ui.value as? BrowseUi.Ready)?.countries.orEmpty(), viewModel.countryCode, viewModel::selectCountry)
        override fun onCharts() = open(activity, BrowseKind.CHARTS, activity.getString(BrowseKind.CHARTS.titleRes))
    }

    companion object {
        private const val COUNTRY_GROUP = 1

        /** YouTube Music's page of one mood or genre; its params say which. */
        private const val MOOD_PAGE = "FEmusic_moods_and_genres_category"

        fun page(kind: BrowseKind, title: String, browseId: String? = null, params: String? = null) = PageAddress(
            PageAddress.Kind.CARDS,
            bundleOf(
                BrowsePageViewModel.KEY_KIND to kind.name,
                BrowsePageViewModel.KEY_TITLE to title,
                BrowsePageViewModel.KEY_ID to browseId,
                BrowsePageViewModel.KEY_PARAMS to params,
            ),
        )

        fun open(activity: Activity, kind: BrowseKind, title: String, browseId: String? = null, params: String? = null) =
            activity.openPage(page(kind, title, browseId, params))

        /** What goes with [song], a YouTube Music one. */
        fun openRelated(activity: Activity, song: Song) = activity.openPage(
            page(BrowseKind.RELATED, activity.getString(BrowseKind.RELATED.titleRes), song.videoId)
                .also { it.args.putString(BrowsePageViewModel.KEY_SUBTITLE, song.title) },
        )

        /**
         * Show all of a shelf: the page YouTube has for its every card when it has one, else the shelf's own cards, found again in
         * the page it was on ([from]: a mood's or a song's Related page with its [fromId] and [fromParams]; otherwise the YouTube Music tab or Explore).
         */
        fun openShelf(activity: Activity, header: PageItem.Header, from: BrowseKind? = null, fromId: String? = null, fromParams: String? = null) {
            // Behind a mood's shelf there is often a mood of its own ("Hip-hop party"): its page has shelves too.
            if (header.moreBrowseId == MOOD_PAGE) return open(activity, BrowseKind.MOOD, header.title, header.moreBrowseId, header.moreParams)
            val page = page(BrowseKind.SHELF, header.title, header.moreBrowseId, header.moreParams)
            if (from == BrowseKind.MOOD || from == BrowseKind.RELATED) page.args.run {
                putString(BrowsePageViewModel.KEY_FROM, from.name)
                putString(BrowsePageViewModel.KEY_FROM_ID, fromId)
                putString(BrowsePageViewModel.KEY_FROM_PARAMS, fromParams)
            }
            activity.openPage(page)
        }

        /** Explore's headings: New releases and Moods & genres open their pages (null: an ordinary shelf's Show all). */
        fun showAllOf(activity: Activity, header: PageItem.Header): Unit? = when (header.key) {
            BrowsePageViewModel.KEY_NEW_RELEASES -> open(activity, BrowseKind.NEW_RELEASES, activity.getString(BrowseKind.NEW_RELEASES.titleRes))
            BrowsePageViewModel.KEY_MOODS -> open(activity, BrowseKind.MOODS, activity.getString(BrowseKind.MOODS.titleRes))
            else -> null
        }

        /** The chart's countries as a popup at [anchor], the [current] one checked; [choose] gets the code picked. */
        fun countryMenu(activity: Activity, anchor: View, countries: List<CountryChoice>, current: String?, choose: (String) -> Unit) {
            if (countries.isEmpty()) return
            val popup = PopupMenu(activity, anchor)
            countries.forEachIndexed { i, c -> popup.menu.add(COUNTRY_GROUP, i + 1, i, c.name).isChecked = c.code == current }
            popup.menu.setGroupCheckable(COUNTRY_GROUP, true, true)
            popup.setOnMenuItemClickListener { item ->
                countries.getOrNull(item.itemId - 1)?.let { choose(it.code) }
                true
            }
            popup.show()
        }
    }
}
