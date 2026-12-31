package com.fahadali.onemusic.ui.shelf

import android.app.Activity
import android.view.Menu
import android.view.MenuItem
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.snack

/** A menu's Pin (Unpin once it is) for the page [key]: at the top of the YouTube Music tab, first among those pinned. */
class PinItem private constructor(private val activity: Activity, private val key: String) {

    /** The item was picked. [pin]: the page as its card will say it, asked for only to pin it. */
    fun toggle(item: MenuItem? = null, pin: () -> Pin) {
        val pins = activity.graph.pins
        val pinned = pins.has(key)
        if (pinned) pins.remove(key) else pins.add(pin())
        item?.setTitle(label(!pinned))
        activity.snack(if (pinned) R.string.pin_removed else R.string.pin_added)
    }

    companion object {
        fun add(menu: Menu, order: Int, activity: Activity, key: String): PinItem {
            menu.add(Menu.NONE, R.id.menu_pin, order, label(activity.graph.pins.has(key)))
            return PinItem(activity, key)
        }

        private fun label(pinned: Boolean) = if (pinned) R.string.menu_unpin else R.string.menu_pin
    }
}
