package com.fahadali.onemusic.engine.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeStateTest {

    private val sessionId = RuntimeKey<Int?>("session_id", null)
    private val open = RuntimeKey("panel_open", false)

    @Test
    fun keysStartAtTheirInitialValue() {
        val state = RuntimeState()
        assertNull(state[sessionId])
        assertEquals(false, state.flow(open).value)
    }

    @Test
    fun setPublishesToEveryReader() {
        val state = RuntimeState()
        val flow = state.flow(sessionId)
        state[sessionId] = 42
        assertEquals(42, flow.value)
        assertEquals(42, state.flow(sessionId).value)
        state[sessionId] = null
        assertNull(flow.value)
    }

    @Test
    fun eachBusIsSeparate() {
        val a = RuntimeState()
        val b = RuntimeState()
        a[open] = true
        assertEquals(false, b[open])
    }
}
