package com.fahadali.onemusic.ui.library

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.core.view.MenuCompat
import androidx.core.view.children
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.oneui95.PopupMenu

/**
 * The More options of a song, or of an album, an artist, a playlist or a folder, the same wherever it is: One UI's popup menu of words where
 * the finger is. The words One UI's own music app has come first and in its order, then, under a line, what only this app can do. A screen
 * fills a [Menu] in the order it likes and hands it over ([show]).
 */
object RowMenu {

    /** Shows [menu]'s items that are visible, at the finger on [anchor]; [pick] gets the one chosen. */
    fun show(context: Context, anchor: View, menu: Menu, pick: (MenuItem) -> Unit) {
        val items = menu.children.filter { it.isVisible }.toList()
        val popup = PopupMenu(context, anchor).atTouch()
        MenuCompat.setGroupDividerEnabled(popup.menu, true)
        // The menu of a list starts with Play; a song is played with a tap, and its menu has an order of its own.
        val order = if (items.any { it.itemId == R.id.menu_play }) OF_A_LIST else OF_A_SONG
        val (known, ours) = items.partition { it.itemId in order }
        (known.sortedBy { order.indexOf(it.itemId) } + ours).forEachIndexed { i, item ->
            popup.menu.add(if (i < known.size) GROUP_ONE_UI else GROUP_OURS, item.itemId, i, item.title)
        }
        popup.setOnMenuItemClickListener { chosen ->
            items.firstOrNull { it.itemId == chosen.itemId }?.let(pick)
            true
        }
        popup.show()
    }

    /** The words of a song's menu, in One UI's order: add to, delete, remove, share, details, album, artist, set as. */
    val OF_A_SONG = listOf(
        R.id.menu_add_to_playlist, R.id.menu_delete, R.id.menu_remove_from_playlist, R.id.menu_remove_from_queue, R.id.menu_share,
        R.id.menu_details, R.id.menu_go_to_album, R.id.menu_go_to_artist, R.id.menu_set_as,
    )

    /** Those of an album, an artist, a playlist or a folder: play, add to, share, delete, rename, add to the home screen. */
    val OF_A_LIST = listOf(
        R.id.menu_play, R.id.menu_add_to_playlist, R.id.menu_share, R.id.menu_delete, R.id.menu_delete_playlist, R.id.menu_rename,
        R.id.menu_add_to_home,
    )

    private const val GROUP_ONE_UI = 1
    private const val GROUP_OURS = 2
}
