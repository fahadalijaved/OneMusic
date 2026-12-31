package com.fahadali.onemusic.engine.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pins as they are stored. */
class PinsTest {

    @Test
    fun whatCannotBeReadIsLeftOut() {
        val stored = listOf("""{"k":"VLPL1","t":"Road trip","o":true}""", "not one", """{"k":"lib:folder:%2FMusic","t":"Music","l":"/Music","later":1}""")
        assertEquals(listOf(Pin("VLPL1", "Road trip", online = true), Pin("lib:folder:%2FMusic", "Music", "/Music")), Pins.read(stored))
    }
}
