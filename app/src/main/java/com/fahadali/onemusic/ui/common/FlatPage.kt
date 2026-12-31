package com.fahadali.onemusic.ui.common

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.Toolbar
import androidx.core.view.children
import com.google.android.material.appbar.CollapsingToolbarLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * The bar at the top in the page's own colour, on the pages whose lists lie straight on the page (Theme.OneMusic.Flat): the library
 * paints it in the colour that goes with grouped lists. That goes for the toolbars it puts in later too (searching, selecting).
 */
fun ToolbarLayout.onFlatPage() {
    val page = ThemeColors.page(context)
    appBarLayout.setBackgroundColor(page)
    (0 until appBarLayout.childCount).map(appBarLayout::getChildAt).filterIsInstance<CollapsingToolbarLayout>().forEach { bar ->
        bar.setBackgroundColor(page)
        bar.setContentScrimColor(page)
        bar.setStatusBarScrimColor(page)
        // Tinted, not painted: the library makes a toolbar's own colour clear while a large title shows, and a tint keeps that.
        fun tint(child: View?) {
            if (child is Toolbar) child.backgroundTintList = ColorStateList.valueOf(page)
        }
        (0 until bar.childCount).forEach { tint(bar.getChildAt(it)) }
        bar.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) = tint(child)
            override fun onChildViewRemoved(parent: View?, child: View?) = Unit
        })
    }
}

/** The bar with no colour of its own, and no rounded edge under it: the frame's background lies behind all of the page. */
fun ToolbarLayout.seeThroughBar() {
    mainRoundedCorners = ToolbarLayout.MainRoundedCorners.NONE
    appBarLayout.setBackgroundColor(Color.TRANSPARENT)
    for (bar in appBarLayout.children.filterIsInstance<CollapsingToolbarLayout>()) {
        bar.setBackgroundColor(Color.TRANSPARENT)
        bar.setContentScrimColor(Color.TRANSPARENT)
        bar.setStatusBarScrimColor(Color.TRANSPARENT)
    }
    toolbar.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
}
