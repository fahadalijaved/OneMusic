package com.fahadali.onemusic.ui.library.list

import androidx.core.view.isVisible
import androidx.indexscroll.widget.SeslIndexScrollView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.widget.AutoHideIndexScrollView

/**
 * A library list's A-Z index: One UI's index bar at the list's end, which fades in while the list scrolls and out after it stops. It
 * has a dot for each of the labels the list was built with ([show]); touching a label scrolls the list to where that label's rows start. Nothing is
 * worked out here: the labels and their positions come built with the list.
 */
class IndexController(private val index: AutoHideIndexScrollView, private val list: RecyclerView) {

    private var labels: List<String> = emptyList()
    private var starts = IntArray(0)

    init {
        index.setAutoHide(true)
        // The narrow capsule of dots, as One UI 9.5 has it beside music; the letter shows large while a finger is on it.
        index.setIndexBarTextMode(false)
        // Its colours there; under the finger the accent, as everything pressed in it.
        val accent = ThemeColors.attr(index.context, androidx.appcompat.R.attr.colorPrimary)
        index.setIndexBarBackgroundColor(index.context.getColor(R.color.index_ground))
        index.setIndexBarTextColor(index.context.getColor(R.color.index_dots))
        index.setIndexBarPressedTextColor(accent)
        index.setEffectBackgroundColor(accent)
        index.setEffectTextColor(index.context.getColor(R.color.index_letter))
        index.attachToRecyclerView(list)
        index.addOnIndexEventListener(object : SeslIndexScrollView.OnIndexBarEventListener {
            override fun onIndexChanged(sectionIndex: Int) {
                // The bar itself scrolled to the label's number as a position (it knows no sections); the label's start wins.
                val position = starts.getOrNull(sectionIndex) ?: return
                (list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(position, 0)
            }

            override fun onPressed(y: Float) = Unit
            override fun onReleased(y: Float) = Unit
        })
        index.isVisible = false
    }

    /** Whether the index shows (the list has one). */
    val shown: Boolean get() = labels.isNotEmpty()

    /** Shows [labels], each scrolling to its position in [starts]; none: the index goes away. */
    fun show(labels: List<String>, starts: IntArray) {
        if (labels == this.labels && starts.contentEquals(this.starts)) return
        this.labels = labels
        this.starts = starts
        if (labels.isEmpty()) {
            index.isVisible = false
            return
        }
        // At its own width: it comes twice as wide for labels handed over like this, with square ends.
        index.setSimpleIndexScroll(labels.toTypedArray(), index.resources.getDimensionPixelSize(R.dimen.index_width))
        index.isVisible = true
    }

    /** Keeps the bar clear of the line above the list ([top]) and the mini player ([bottom]). */
    fun setMargins(top: Int, bottom: Int) = index.setIndexScrollMargin(top, bottom)
}
