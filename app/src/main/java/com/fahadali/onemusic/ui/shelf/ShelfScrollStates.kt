package com.fahadali.onemusic.ui.shelf

import android.os.Bundle
import android.os.Parcelable
import androidx.core.os.BundleCompat
import androidx.recyclerview.widget.RecyclerView

/**
 * Where each shelf of a page was scrolled to, by shelf key: a shelf that scrolls off the page and back, or whose row is reused for
 * it again, comes back where it was rather than at its first card. Kept with the page's saved state ([save], [restore]).
 */
class ShelfScrollStates {
    private val states = HashMap<String, Parcelable>()

    /** Remembers [layout]'s position as [key]'s. */
    fun remember(key: String, layout: RecyclerView.LayoutManager) {
        layout.onSaveInstanceState()?.let { states[key] = it }
    }

    /** Puts [layout] back where [key] was (true), or leaves it at the start when [key] was never scrolled (false). */
    fun putBack(key: String, layout: RecyclerView.LayoutManager): Boolean {
        val state = states[key] ?: return false
        layout.onRestoreInstanceState(state)
        return true
    }

    fun forget(key: String) {
        states.remove(key)
    }

    fun clear() = states.clear()

    fun save(out: Bundle) {
        val bundle = Bundle()
        states.forEach { (key, state) -> bundle.putParcelable(key, state) }
        out.putBundle(KEY, bundle)
    }

    fun restore(saved: Bundle?) {
        val bundle = saved?.getBundle(KEY) ?: return
        bundle.classLoader = javaClass.classLoader
        for (key in bundle.keySet()) {
            BundleCompat.getParcelable(bundle, key, Parcelable::class.java)?.let { states[key] = it }
        }
    }

    private companion object {
        const val KEY = "shelves:scroll"
    }
}
