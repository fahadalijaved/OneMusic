package com.fahadali.onemusic.ui.library

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.annotation.MenuRes
import com.fahadali.onemusic.ui.common.crossfade
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.oneui.floatingactioncontainer.FloatingBottomLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * Selection mode's frame, shared by the main screen and the detail pages: One UI's action mode in the page's toolbar ("N selected"
 * and the All check box, a pill with the number once the page has scrolled: [SelectionTop]; its own menu stays empty, as One UI 9 has
 * no flat bottom bar), and the selection actions in the floating container in place of the mini player ([editBar], [replaced]). They
 * come with the first row picked and go with the last. One page at a time selects ([Client]).
 *
 * [replaced] hides while selecting (the mini player). [lock] is told when selection starts and ends: the main screen stops the pager
 * and the tab row meanwhile.
 */
class SelectionBar(
    private val frame: ToolbarLayout,
    private val editBar: BottomNavigationView,
    private val replaced: View?,
    private val lock: (Boolean) -> Unit = {},
) {

    /** The page that selects. */
    interface Client {
        /** The edit bar's actions (a menu resource). */
        @get:MenuRes
        val editMenu: Int

        fun onEditAction(itemId: Int)

        /** The All check box: everything ([all]) or nothing. */
        fun onSelectAll(all: Boolean)

        /** Selection mode ended (Back, the toolbar's close, an action). */
        fun onSelectionEnded()
    }

    private var client: Client? = null
    private val top = SelectionTop(frame)

    /** What draws the pill round the actions, and round the mini player otherwise. */
    private val floating: View? = generateSequence(editBar.parent) { it.parent }.filterIsInstance<FloatingBottomLayout>().firstOrNull()

    /** Whether the actions stand there; null until the page that selects has said how many rows are picked. */
    private var acting: Boolean? = null

    /** Whether [client] is the page selecting now. */
    fun isFor(client: Client): Boolean = this.client === client

    val active: Boolean get() = client != null

    /** The floating bar's actions as they stand (a page retitles one: Delete becomes Download for YouTube Music songs). */
    val menu: Menu get() = editBar.menu

    /** Selection mode on for [client] (another page selecting is ended first). */
    fun start(client: Client) {
        if (this.client === client) return
        if (this.client != null) end()
        this.client = client
        // The main screen's actions serve its tabs and every page opened over them, each with a frame of its own: whoever selects hears them.
        editBar.setOnItemSelectedListener { item ->
            this.client?.onEditAction(item.itemId)
            false
        }
        editBar.menu.clear()
        editBar.inflateMenu(client.editMenu)
        replaced?.crossfade(false, View.INVISIBLE)
        lock(true)
        frame.startActionMode(object : ToolbarLayout.ActionModeListener {
            // Nothing here: the library would show this menu as a flat bar at the page bottom. The actions are in the floating bar.
            override fun onInflateActionMenu(menu: Menu, menuInflater: MenuInflater) = Unit

            override fun onEndActionMode() {
                val ending = this@SelectionBar.client ?: return
                finish()
                ending.onSelectionEnded()
            }

            override fun onMenuItemClicked(item: MenuItem): Boolean = false

            override fun onSelectAll(isChecked: Boolean) {
                this@SelectionBar.client?.onSelectAll(isChecked)
            }
        })
        top.start()
    }

    /** [count] of [total] selected: the title, the All check box and the actions (none while nothing is selected). */
    fun update(count: Int, total: Int) {
        if (client == null) return
        val all = total > 0 && count == total
        frame.updateAllSelector(count, total > 0, all)
        top.show(count, total > 0, all)
        act(count > 0)
    }

    /** Selection mode off. */
    fun end() {
        val ending = client ?: return
        frame.endActionMode()
        // The action mode's end normally does this; in case it did not.
        if (client === ending) {
            finish()
            ending.onSelectionEnded()
        }
    }

    /**
     * The actions come, or go with the pill round them. Picked by a long press, the first row brings them in the mini player's place: one
     * fades out as the other fades in. The mini player keeps its place meanwhile, so that the pill stays as wide as it is.
     */
    private fun act(on: Boolean) {
        if (on == acting) return
        acting = on
        if (on) editBar.crossfade(true)
        floating?.crossfade(on, View.INVISIBLE, pop = true)
    }

    private fun finish() {
        client = null
        editBar.setOnItemSelectedListener(null)
        if (acting == true) editBar.crossfade(false) else editBar.visibility = View.GONE
        acting = null
        replaced?.crossfade(true)
        floating?.crossfade(true, pop = true)
        top.end()
        lock(false)
    }
}
