package com.fahadali.onemusic.screens

import android.view.View
import android.view.ViewGroup
import android.widget.AbsSeekBar
import androidx.appcompat.widget.SeslAbsSeekBar
import androidx.appcompat.widget.SwitchCompat

/**
 * What TalkBack stops at without having a name for it: a button or a slider that says nothing, or only its state ("30 %"). [Screens.shot]
 * asks this of every screen it takes.
 */
object Spoken {

    /** The nameless ones in the window [root], each with the two views around it. */
    fun nameless(root: View): List<String> {
        val found = ArrayList<String>()
        fun walk(view: View, path: List<String>) {
            if (!there(view)) return
            val here = (path + called(view)).takeLast(3)
            // One that holds others to tap, and no words of its own, is passed over: they are the stops.
            if (view.isEnabled && stop(view) && !named(view) && !wordsIn(view) && children(view).none(::stopIn)) found += here.joinToString(" > ")
            children(view).forEach { walk(it, here) }
        }
        walk(root, emptyList())
        return found
    }

    private fun there(view: View) = view.visibility == View.VISIBLE && view.width > 0 && view.height > 0 &&
        view.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

    private fun stop(view: View) = view.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO && !ofItsRow(view) &&
        (view.isClickable || view.isLongClickable || view is AbsSeekBar || view is SeslAbsSeekBar)

    /** The switch of a settings row: while TalkBack runs the library leaves the tap to the row, which has the name. */
    private fun ofItsRow(view: View) = view is SwitchCompat && !view.isFocusable

    private fun stopIn(view: View): Boolean = there(view) && (stop(view) || children(view).any(::stopIn))

    private fun named(view: View): Boolean {
        val info = view.createAccessibilityNodeInfo()
        return listOf(info.contentDescription, info.text, info.hintText, info.tooltipText).any { !it.isNullOrBlank() }
    }

    /** Words in [view] that are no stop of their own, and so are read as its name. */
    private fun wordsIn(view: View): Boolean = children(view).any { child ->
        there(child) && !stop(child) && (child.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO && named(child) || wordsIn(child))
    }

    private fun children(view: View): List<View> = (view as? ViewGroup)?.let { group -> List(group.childCount, group::getChildAt) }.orEmpty()

    private fun called(view: View): String {
        val id = if (view.id == View.NO_ID) null else runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        return view.javaClass.simpleName + if (id == null) "" else "#$id"
    }
}
