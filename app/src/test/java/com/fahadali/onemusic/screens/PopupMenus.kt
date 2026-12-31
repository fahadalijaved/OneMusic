package com.fahadali.onemusic.screens

import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import androidx.core.view.children
import org.robolectric.Shadows.shadowOf

/** The popup menu that is open: its words in their order, and choosing one of them. */
object PopupMenus {

    private fun list(): ListView? = shadowOf(Screens.app()).latestPopupWindow?.takeIf { it.isShowing }?.contentView?.let(::listIn)

    private fun listIn(view: View): ListView? =
        view as? ListView ?: (view as? ViewGroup)?.children?.firstNotNullOfOrNull(::listIn)

    fun labels(): List<String> = list()?.adapter?.let { rows -> (0 until rows.count).mapNotNull { (rows.getItem(it) as? MenuItem)?.title?.toString() } }.orEmpty()

    fun pick(label: String) {
        val rows = list()!!
        val at = (0 until rows.adapter.count).first { (rows.adapter.getItem(it) as? MenuItem)?.title?.toString() == label }
        rows.performItemClick(rows.adapter.getView(at, null, rows), at, rows.adapter.getItemId(at))
        Screens.settle(800)
    }

    fun close() {
        shadowOf(Screens.app()).latestPopupWindow?.dismiss()
        Screens.settle(800)
    }
}
