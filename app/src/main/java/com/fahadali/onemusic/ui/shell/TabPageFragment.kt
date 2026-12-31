package com.fahadali.onemusic.ui.shell

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import kotlinx.coroutines.launch

/**
 * One tab of the main screen ([tab], from the arguments). A tab without its list yet is its honest empty state: what will be here, or
 * why it is empty. Tabs with a list extend this page ([com.fahadali.onemusic.ui.library.LibraryPageFragment]) and show the empty state
 * only while they have nothing.
 *
 * A tab of the phone's own music ([MainTab.needsMusicAccess]) without the music permission says so instead, with an Allow button
 * (Android's prompt), or Open settings once Android no longer shows its prompt.
 */
open class TabPageFragment : Fragment() {

    val tab: MainTab get() = MainTab.byId(requireArguments().getString(ARG_TAB)) ?: MainTab.entries.first()

    /** The main screen, once the page is attached to it. */
    protected val host: TabHost? get() = activity as? TabHost

    /** The page's layout: it holds at least fragment_tab_page's views (the scroll view with the empty state). */
    protected open val layoutRes: Int get() = R.layout.fragment_tab_page

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(layoutRes, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val tab = tab
        val scroll = view.findViewById<NestedScrollView>(R.id.page_scroll)
        val content = view.findViewById<View>(R.id.page_content)
        val empty = view.findViewById<EmptyStateView>(R.id.page_empty)
        empty.bind(tab.emptyTitleRes, tab.emptyTextRes)
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitToScreen(scroll, content) }
        val host = this.host ?: return
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, y, _, _ -> if (scroll.isShown) host.onPageOffset(tab, y) })
        // Only while the page is started: stopped (Settings on top, the app in the background) it neither changes its views nor
        // scrolls. The state flows hand the latest value over when it starts again.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (tab.needsMusicAccess) {
                    launch {
                        host.musicAccess.collect {
                            showAccess(empty, it, host)
                            onAccess(it)
                        }
                    }
                }
                launch {
                    host.pageBottomRoom.collect { room ->
                        if (scroll.paddingBottom != room) scroll.updatePadding(bottom = room)
                        onBottomRoom(room)
                    }
                }
                launch {
                    host.pageTopRoom.collect { room ->
                        if (scroll.paddingTop != room) scroll.updatePadding(top = room)
                        onTopRoom(room)
                    }
                }
                launch { host.scrollToTop.collect { if (it == tab) scrollToTop(scroll) } }
            }
        }
    }

    /** Whether the phone's music may be read changed (or is first known), after the empty state has followed it. */
    protected open fun onAccess(access: Access) = Unit

    /** The room the page leaves at its bottom changed (the mini player and the gesture bar), in pixels. */
    protected open fun onBottomRoom(room: Int) = Unit

    /** The room the page leaves at its top changed (the header over it), in pixels. */
    protected open fun onTopRoom(room: Int) = Unit

    /** Tells the main screen how far [list] is from its top, for the header over it. */
    protected fun followTop(list: RecyclerView) {
        val host = host ?: return
        fun report() {
            if (list.isShown) host.onPageOffset(tab, PageTop.offsetOf(list, host.headerRange))
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = report()
        })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> report() }
    }

    /** The pages opened over the tabs have closed, and this one shows again. */
    open fun onUncovered() = Unit

    /** The open tab was tapped again: back to the top. */
    protected open fun scrollToTop(scroll: NestedScrollView) = scroll.smoothScrollTo(0, 0)

    private fun showAccess(empty: EmptyStateView, access: Access, host: TabHost) {
        when (access) {
            Access.ALLOWED -> {
                empty.bind(tab.emptyTitleRes, tab.emptyTextRes)
                empty.setAction(0)
            }
            Access.ASK -> {
                empty.bind(getString(R.string.music_access_title), getString(R.string.music_access_text))
                empty.setAction(R.string.action_allow, onClick = host::requestMusicAccess)
            }
            Access.OPEN_SETTINGS -> {
                val name = getString(Permissions.musicPermissionName)
                empty.bind(getString(R.string.music_access_title), getString(R.string.music_access_blocked_text, name))
                empty.setAction(R.string.action_open_settings, onClick = host::requestMusicAccess)
            }
        }
    }

    /**
     * The content is as high as the part of the page on screen (to the screen's edge, should the page reach past it), so the empty
     * state has its place in what shows above the mini player.
     */
    private fun fitToScreen(scroll: View, content: View) {
        val top = IntArray(2).also { scroll.getLocationInWindow(it) }[1]
        val visibleBottom = minOf(top + scroll.height, scroll.rootView.height)
        val want = (visibleBottom - top - scroll.paddingTop - scroll.paddingBottom).coerceAtLeast(0)
        if (content.minimumHeight != want) scroll.post { content.minimumHeight = want }
    }

    companion object {
        const val ARG_TAB = "tab"

        fun newInstance(tab: MainTab) = TabPageFragment().apply { arguments = bundleOf(ARG_TAB to tab.id) }
    }
}
