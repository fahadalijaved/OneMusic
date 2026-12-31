package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.runtime.RuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCommandsTest {

    @Test
    fun actionsAreUniqueAndOurs() {
        val actions = SessionCommands.ACTIONS
        assertEquals(actions.size, actions.toSet().size)
        assertTrue(actions.all { it.startsWith("com.fahadali.onemusic.action.") })
    }

    @Test
    fun extrasAreUniqueAndOurs() {
        val extras = SessionCommands::class.java.declaredFields
            .filter { it.name.startsWith("EXTRA_") }
            .map { it.isAccessible = true; it.get(null) as String }
        assertTrue(extras.size >= 9)
        assertEquals(extras.size, extras.toSet().size)
        assertTrue(extras.all { it.startsWith("com.fahadali.onemusic.extra.") })
    }

    @Test
    fun runtimeValuesStartEmpty() {
        val state = RuntimeState()
        assertEquals(0, state[PlaybackRuntime.AUDIO_SESSION_ID])
        assertNull(state[PlaybackRuntime.QUEUE_UNDO_NOTICE])
        state[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice("t", "Removed")
        assertEquals("t", state.flow(PlaybackRuntime.QUEUE_UNDO_NOTICE).value?.token)
    }
}
