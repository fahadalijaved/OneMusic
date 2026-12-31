package com.fahadali.onemusic.ui.downloads

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.commit
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.PlayAllPage
import com.fahadali.onemusic.ui.shell.TabPageFragment
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * The Downloads tab (turned on in Manage tabs): the Downloads page ([DownloadsFragment]) in the main screen's pager. The main
 * toolbar stays the main screen's (the page's More items stay on the page of its own); selection uses the main screen's frame and
 * floating actions, and the page keeps clear of the floating mini player.
 */
class DownloadsTabFragment : TabPageFragment(), DownloadsFragment.Host, PlayAllPage {

    override val layoutRes: Int get() = R.layout.fragment_downloads_tab

    private val page: DownloadsFragment?
        get() = childFragmentManager.findFragmentById(R.id.downloads_tab_container) as? DownloadsFragment

    override val frame: ToolbarLayout? get() = null

    override val selectionBar: SelectionBar? get() = host?.selectionBar

    override var bottomRoom: Int = 0
        private set

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (savedInstanceState == null && page == null) {
            childFragmentManager.commit { replace(R.id.downloads_tab_container, DownloadsFragment()) }
        }
    }

    override var topRoom: Int = 0
        private set

    override fun onBottomRoom(room: Int) {
        bottomRoom = room
        page?.setBottomRoom(room)
    }

    override fun onTopRoom(room: Int) {
        topRoom = room
        page?.setTopRoom(room)
    }

    override fun onListMade(list: RecyclerView) = followTop(list)

    override fun rememberScroll(position: IntArray?) {
        host?.rememberScroll(tab, position)
    }

    override fun takeScroll(): IntArray? = host?.takeScroll(tab)

    override fun scrollToTop(scroll: NestedScrollView) {
        page?.scrollToTop()
    }

    override fun onSummary(summary: String?) = Unit

    override fun onPlayable(playable: Boolean) {
        host?.setTabPlayable(tab, playable)
    }

    override fun playAll(): Boolean = page?.playAll() ?: false

    companion object {
        fun newInstance() = DownloadsTabFragment().apply { arguments = bundleOf(ARG_TAB to MainTab.DOWNLOADS.id) }
    }
}
