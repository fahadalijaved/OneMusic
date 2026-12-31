package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.ui.library.PlaylistDialogs.Fault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a playlist can't be called: a name in use, a long one, one with a sign a file can't have; what it is called already it may keep. */
class PlaylistNameTest {

    private fun fault(name: String, before: String = "Playlist 1") = PlaylistDialogs.faultOf(name, before, taken = listOf("Road trip"))

    @Test
    fun aFreeNameIsFine() = assertNull(fault("Night drive"))

    @Test
    fun aNameInUseIsTakenHoweverItIsWritten() {
        assertEquals(Fault.Taken, fault("Road trip"))
        assertEquals(Fault.Taken, fault("road TRIP"))
    }

    @Test
    fun fiftyLettersAreTheMost() {
        assertNull(fault("a".repeat(50)))
        assertEquals(Fault.TooLong(50), fault("a".repeat(51)))
        assertNull("a longer one from YouTube Music can stay as long", fault("b".repeat(80), before = "a".repeat(80)))
        assertEquals(Fault.TooLong(80), fault("b".repeat(81), before = "a".repeat(80)))
    }

    @Test
    fun aSignThatNoFileCanHave() {
        assertEquals(Fault.Sign('/'), fault("R&B/Soul"))
        assertNull("it had one already", fault("R&B/Soul 2", before = "R&B/Soul"))
        assertEquals(Fault.Sign('?'), fault("R&B/Soul?", before = "R&B/Soul"))
    }
}
