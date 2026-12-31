package com.fahadali.onemusic.ui.shell

import android.os.Bundle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.ui.library.SelectionBar
import com.fahadali.onemusic.ui.permissions.Access
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** What the main screen gives its tab pages. */
interface TabHost {
    /** Room a page leaves at its bottom (the floating mini player and the gesture bar), in pixels. */
    val pageBottomRoom: StateFlow<Int>

    /** Room a page leaves at its top (the header over it), in pixels; 0 where the header has a place of its own (a large screen). */
    val pageTopRoom: StateFlow<Int>

    /** How far from its top the header over a page cares to know: the first pixel closes it. 0 before there is one. */
    val headerRange: Int

    /** [tab]'s page has scrolled [offset] pixels from its top (more than [headerRange] is all the same). */
    fun onPageOffset(tab: MainTab, offset: Int)

    /** A tab that was tapped again: its page scrolls back to the top. */
    val scrollToTop: SharedFlow<MainTab>

    /** Whether OneMusic may read the phone's music ([MainTab.needsMusicAccess] tabs), checked again each time the screen resumes. */
    val musicAccess: StateFlow<Access>

    /** The page's Allow button: Android's prompt, or OneMusic's page in Android's settings once the prompt is no longer shown. */
    fun requestMusicAccess()

    /** [tab]'s page has songs it can play all of ([PlayAllPage]): the idle mini player's Play button plays them. */
    fun setTabPlayable(tab: MainTab, playable: Boolean)

    /** One pool of list rows for all the library tabs: a row made for one tab is reused by the next. */
    val rowPool: RecyclerView.RecycledViewPool

    /** One pool of carousel cards for every shelf of every tab ([com.fahadali.onemusic.ui.shelf.CardAdapter.newPool]). */
    val cardPool: RecyclerView.RecycledViewPool

    /** Opens a YouTube Music album, playlist or artist page over the main screen. */
    fun openOnline(target: OnlineTarget)

    /** Opens [tab] (when it is shown). */
    fun selectTab(tab: MainTab)

    /** The downloads: their tab when it is shown, else the Downloads page. */
    fun openDownloads()

    /** Where [tab]'s list was scrolled to as its page went away (folding or unfolding makes the pages again). */
    fun rememberScroll(tab: MainTab, position: IntArray?)

    /** [rememberScroll]'s position for [tab], handed back once. */
    fun takeScroll(tab: MainTab): IntArray?

    /** As [rememberScroll], for a page that keeps more than one position. */
    fun rememberState(tab: MainTab, state: Bundle?)

    /** [rememberState]'s state for [tab], handed back once. */
    fun takeState(tab: MainTab): Bundle?

    /** Selection mode's frame (the toolbar's "N selected" and the floating selection actions): one page at a time selects. */
    val selectionBar: SelectionBar

    /** Whether [tab]'s page should start selection mode as it shows (Settings > Manage playlists); true once per request. */
    fun takeSelectRequest(tab: MainTab): Boolean = false
}

/** A tab page with a list it can play from the top (the idle mini player's Play). */
interface PlayAllPage {
    /** Plays the page's whole list; false when it has nothing to play. */
    fun playAll(): Boolean
}
