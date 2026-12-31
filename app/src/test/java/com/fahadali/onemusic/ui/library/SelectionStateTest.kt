package com.fahadali.onemusic.ui.library

import androidx.lifecycle.SavedStateHandle
import com.fahadali.onemusic.ui.library.list.SelectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Selection mode's state: starting, toggling, All, rows going away, and coming back after a fold. */
class SelectionStateTest {

    @Test
    fun startsWithTheLongPressedRow() {
        val state = SelectionState()
        assertFalse(state.value.active)
        state.start(7)
        assertTrue(state.value.active)
        assertEquals(setOf(7L), state.value.ids)
    }

    @Test
    fun togglesOnlyWhileSelecting() {
        val state = SelectionState()
        state.toggle(1)
        assertEquals(emptySet<Long>(), state.value.ids)
        state.start()
        state.toggle(1)
        state.toggle(2)
        state.toggle(1)
        assertEquals(setOf(2L), state.value.ids)
    }

    @Test
    fun dragSetsRowsOnWithoutTogglingThemOff() {
        val state = SelectionState()
        state.start(1)
        state.set(1, on = true)
        state.set(2, on = true)
        assertEquals(setOf(1L, 2L), state.value.ids)
    }

    @Test
    fun allAndNone() {
        val state = SelectionState()
        state.start(1)
        state.selectAll(listOf(1, 2, 3), all = true)
        assertEquals(3, state.value.count)
        state.selectAll(listOf(1, 2, 3), all = false)
        assertEquals(0, state.value.count)
        assertTrue(state.value.active)
    }

    @Test
    fun rowsThatWentAwayLeaveTheSelection() {
        val state = SelectionState()
        state.start(1)
        state.toggle(2)
        state.retain(listOf(2, 3))
        assertEquals(setOf(2L), state.value.ids)
    }

    @Test
    fun endingClearsEverything() {
        val state = SelectionState()
        state.start(1)
        state.end()
        assertFalse(state.value.active)
        assertEquals(emptySet<Long>(), state.value.ids)
    }

    @Test
    fun aFoldBringsTheSelectionBack() {
        val saved = SavedStateHandle()
        SelectionState(saved).apply {
            start(4)
            toggle(9)
        }
        val again = SelectionState(saved)
        assertTrue(again.value.active)
        assertEquals(setOf(4L, 9L), again.value.ids)
    }

    @Test
    fun aBigSelectionIsSavedAsTheRowsLeftOut() {
        val saved = SavedStateHandle()
        val rows = (1L..20_000L).toList()
        SelectionState(saved).apply {
            start()
            selectAll(rows, all = true)
            toggle(7)
        }
        assertEquals(null, saved.get<LongArray>("selection:ids"))
        assertEquals(listOf(7L), saved.get<LongArray>("selection:all_but")?.toList())
        val again = SelectionState(saved)
        assertTrue(again.value.active)
        again.retain(rows)
        assertEquals(rows.size - 1, again.value.count)
        assertTrue(7L !in again.value.ids)
    }
}
