package com.fahadali.onemusic.ui.library.list

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which rows of a list are selected (selection mode), by row id ([LibraryItem.id]). Kept in the page's [SavedStateHandle], so a
 * selection lives through rotation, folding and unfolding, and the system ending the app in the background.
 */
class SelectionState(private val saved: SavedStateHandle? = null) {

    /** What is selected now; [active]: selection mode is on (it can be on with nothing selected). */
    data class Selected(val active: Boolean, val ids: Set<Long>) {
        val count: Int get() = ids.size
    }

    private val state = MutableStateFlow(
        Selected(saved?.get<Boolean>(KEY_ACTIVE) == true, saved?.get<LongArray>(KEY_IDS)?.toCollection(LinkedHashSet()).orEmpty()),
    )

    /** The rows the list holds now ([selectAll], [retain]): what a big selection is saved against. */
    private var universe: Collection<Long> = emptyList()

    /** A big selection saved as the rows left out ([KEY_ALL_BUT]): made whole again once the list's rows are known ([retain]). */
    private var restoreAllBut: Set<Long>? = saved?.get<LongArray>(KEY_ALL_BUT)?.toHashSet()

    val flow: StateFlow<Selected> = state.asStateFlow()

    val value: Selected get() = state.value

    /** Selection mode on, with [first] selected (the row long-pressed), or nothing yet. */
    fun start(first: Long? = null) = set(Selected(true, if (first != null) linkedSetOf(first) else emptySet()))

    /** [id] in or out of the selection. */
    fun toggle(id: Long) {
        val now = state.value
        if (!now.active) return
        set(now.copy(ids = if (id in now.ids) now.ids - id else now.ids + id))
    }

    /** [id] selected (or not, [on]), as a drag over the rows does. */
    fun set(id: Long, on: Boolean) {
        val now = state.value
        if (!now.active || (id in now.ids) == on) return
        set(now.copy(ids = if (on) now.ids + id else now.ids - id))
    }

    /** All of [ids] selected ([all]), or none. */
    fun selectAll(ids: List<Long>, all: Boolean) {
        universe = ids
        val now = state.value
        if (!now.active) return
        set(now.copy(ids = if (all) ids.toCollection(LinkedHashSet()) else emptySet()))
    }

    /** Keeps only the rows still in the list ([ids]): rows that went away (deleted, removed) are no longer selected. */
    fun retain(ids: Collection<Long>) {
        universe = ids
        val now = state.value
        restoreAllBut?.let { leftOut ->
            restoreAllBut = null
            if (now.active) set(now.copy(ids = ids.filterTo(LinkedHashSet()) { it !in leftOut }))
            return
        }
        if (now.ids.isEmpty()) return
        val set = ids as? Set<Long> ?: ids.toHashSet()
        val kept = now.ids.filterTo(LinkedHashSet()) { it in set }
        if (kept.size != now.ids.size) set(now.copy(ids = kept))
    }

    /** Selection mode off. */
    fun end() = set(Selected(false, emptySet()))

    private fun set(next: Selected) {
        state.value = next
        val saved = saved ?: return
        saved[KEY_ACTIVE] = next.active
        // The saved state goes to the system when the app leaves the screen, where it must stay small: a big selection (Select
        // all on a large library) is kept as the rows left out, or not at all when both are big.
        if (next.ids.size <= SAVE_UP_TO) {
            saved[KEY_IDS] = next.ids.toLongArray()
            saved.remove<LongArray>(KEY_ALL_BUT)
            return
        }
        saved.remove<LongArray>(KEY_IDS)
        val leftOut = universe.filter { it !in next.ids }
        if (leftOut.size <= SAVE_UP_TO) saved[KEY_ALL_BUT] = leftOut.toLongArray() else saved.remove<LongArray>(KEY_ALL_BUT)
    }

    companion object {
        private const val KEY_ACTIVE = "selection:active"
        private const val KEY_IDS = "selection:ids"
        private const val KEY_ALL_BUT = "selection:all_but"

        /** Most row ids the saved state holds (8 bytes each). */
        const val SAVE_UP_TO = 2_000
    }
}
