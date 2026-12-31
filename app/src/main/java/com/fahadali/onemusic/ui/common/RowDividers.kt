package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.Canvas
import androidx.recyclerview.widget.RecyclerView
import dev.oneuiproject.oneui.utils.ItemDecorRule
import dev.oneuiproject.oneui.utils.SemItemDecoration

/** The library's dividers under the rows [below] names, drawn over the rows: every row paints the page's colour, which hid a divider drawn under it. */
class RowDividers(context: Context, below: (position: Int) -> Boolean) :
    SemItemDecoration(context, ItemDecorRule.SELECTED { below(it.bindingAdapterPosition) }, ItemDecorRule.NONE) {

    override fun onDraw(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) = Unit

    override fun onDrawOver(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) = super.onDraw(canvas, recyclerView, state)
}
