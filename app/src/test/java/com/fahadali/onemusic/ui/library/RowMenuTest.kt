package com.fahadali.onemusic.ui.library

import android.content.Intent
import android.view.Menu
import android.view.View
import androidx.appcompat.widget.PopupMenu
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.PopupMenus
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A row's More options: One UI's own words first and in its order, this app's after them, and what was picked. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class RowMenuTest {

    private fun open(fill: (Menu) -> Unit, check: (MutableList<Int>) -> Unit) {
        Screens.prepare()
        OnlineFakes.install()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(500)
                val picked = mutableListOf<Int>()
                val anchor = a.findViewById<View>(android.R.id.content)
                RowMenu.show(a, anchor, PopupMenu(a, anchor).menu.also(fill)) { picked += it.itemId }
                Screens.settle(800)
                check(picked)
            }
        }
    }

    @Test
    fun aSongsMenuStartsWithOneUisWords() = open({ menu ->
        menu.add(Menu.NONE, R.id.menu_play_next, 0, "Play next")
        menu.add(Menu.NONE, R.id.menu_go_to_album, 5, "Go to album")
        menu.add(Menu.NONE, R.id.menu_share, 7, "Share")
        menu.add(Menu.NONE, R.id.menu_details, 8, "Details").isVisible = false
        menu.add(Menu.NONE, R.id.menu_start_radio, 9, "Start radio")
        menu.add(Menu.NONE, R.id.menu_delete, 10, "Delete")
        menu.add(Menu.NONE, R.id.menu_add_to_playlist, 11, "Add to playlist")
    }) { picked ->
        assertEquals("what is hidden stays out", listOf("Add to playlist", "Delete", "Share", "Go to album", "Play next", "Start radio"), PopupMenus.labels())
        PopupMenus.pick("Go to album")
        assertEquals(listOf(R.id.menu_go_to_album), picked)
        assertEquals("it closes", emptyList<String>(), PopupMenus.labels())
    }

    @Test
    fun aListsMenuStartsWithPlay() = open({ menu ->
        menu.add(Menu.NONE, R.id.menu_play_next, 1, "Play next")
        menu.add(Menu.NONE, R.id.menu_rename, 4, "Rename")
        menu.add(Menu.NONE, R.id.menu_delete_playlist, 6, "Delete playlist")
        menu.add(Menu.NONE, R.id.menu_play, 0, "Play")
    }) { _ ->
        assertEquals(listOf("Play", "Delete playlist", "Rename", "Play next"), PopupMenus.labels())
    }
}
