package com.fahadali.onemusic.ui.common

import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Pages
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.find
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.shell.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A new playlist's message stands between its header and the mini player, with the header open and closed, and with large text. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class EmptyStatePlaceTest {

    private fun View.top(): Int = IntArray(2).also(::getLocationInWindow)[1]

    private fun onNewPlaylist(check: (MainActivity, DetailFragment) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1)
        val id = runBlocking { Screens.app().graph.playlists.create("Mine") }!!
        Pages.on<DetailFragment>(DetailFragment.page(id)) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1500)
            check(a, page)
        }
    }

    private fun assertInView(a: MainActivity, page: DetailFragment) {
        val empty = page.find<View>(R.id.detail_empty)
        val bar = page.frame.appBarLayout
        val mini = a.findViewById<View>(R.id.mini_player)
        val above = empty.top() - (bar.top() + bar.height)
        val below = mini.top() - (empty.top() + empty.height)
        assertTrue("under the header: $above", above >= 0)
        assertTrue("over the mini player: $below", below >= 0)
        // A little above the middle, where One UI has it.
        assertEquals("in its place", (above + below) * EmptyStateView.DOWN, above.toFloat(), 2f)
    }

    @Test
    fun `it is in view with the header open and closed`() = onNewPlaylist { a, page ->
        val frame = page.frame
        frame.setExpanded(true, false)
        Screens.settle(600)
        assertInView(a, page)
        frame.setExpanded(false, false)
        Screens.settle(600)
        assertInView(a, page)
    }

    @Test
    @Config(sdk = [36], qualifiers = Screens.PHONE, fontScale = 2f)
    fun `with large text the header makes room`() = onNewPlaylist { a, page ->
        Screens.settle(1500)
        assertInView(a, page)
    }
}
