package com.fahadali.onemusic.ui.shell

import android.annotation.SuppressLint
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.fahadali.onemusic.ui.library.LibraryPageFragment
import com.fahadali.onemusic.ui.library.LibraryPages
import com.fahadali.onemusic.ui.browse.ExploreFragment
import com.fahadali.onemusic.ui.downloads.DownloadsTabFragment
import com.fahadali.onemusic.ui.spotify.SpotifyTabFragment
import com.fahadali.onemusic.ui.youtube.YouTubeMusicFragment

/**
 * The main screen's pages, one per visible tab. A page's item id is its tab's ordinal, so a page keeps its fragment (and its scroll
 * position) when the tabs are reordered or another tab is turned off.
 */
class TabPagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {

    var tabs: List<MainTab> = emptyList()
        private set

    // Tabs only move, come and go when Manage tabs changes them: the whole set is given again (stable ids keep the pages).
    @SuppressLint("NotifyDataSetChanged")
    fun submit(newTabs: List<MainTab>) {
        if (newTabs == tabs) return
        tabs = newTabs
        notifyDataSetChanged()
    }

    override fun getItemCount() = tabs.size

    override fun createFragment(position: Int): TabPageFragment {
        val tab = tabs[position]
        return when {
            tab == MainTab.YOUTUBE_MUSIC -> YouTubeMusicFragment.newInstance()
            tab == MainTab.SPOTIFY -> SpotifyTabFragment.newInstance()
            tab == MainTab.EXPLORE -> ExploreFragment.newInstance()
            tab == MainTab.DOWNLOADS -> DownloadsTabFragment.newInstance()
            LibraryPages.targetOf(tab) != null -> LibraryPageFragment.newInstance(tab)
            else -> TabPageFragment.newInstance(tab)
        }
    }

    override fun getItemId(position: Int) = tabs[position].ordinal.toLong()

    override fun containsItem(itemId: Long) = tabs.any { it.ordinal.toLong() == itemId }

    companion object {
        /** FragmentStateAdapter's tag for the fragment of [tab]'s page. */
        fun fragmentTag(tab: MainTab) = "f${tab.ordinal}"
    }
}
