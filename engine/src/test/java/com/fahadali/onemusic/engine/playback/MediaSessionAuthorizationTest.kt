package com.fahadali.onemusic.engine.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionAuthorizationTest {

    private companion object {
        const val OWN = "com.fahadali.onemusic"
    }

    @Test
    fun `own app and system media controllers are allowed`() {
        assertTrue(isControllerAllowed(OWN, OWN, false, false, false))
        assertTrue(isControllerAllowed("com.android.systemui", OWN, false, false, false))
        assertTrue(isControllerAllowed("com.google.android.projection.gearhead", OWN, false, false, false))
    }

    @Test
    fun `automotive and trusted controllers keep working`() {
        assertTrue(isControllerAllowed("vendor.car", OWN, false, true, false))
        assertTrue(isControllerAllowed("vendor.companion", OWN, false, false, true))
        assertTrue(isControllerAllowed("vendor.trusted", OWN, true, false, false))
    }

    @Test
    fun `an unknown third-party app is rejected`() {
        assertFalse(isControllerAllowed("com.example.malware", OWN, false, false, false))
        // A package that only starts like ours is someone else's.
        assertFalse(isControllerAllowed(OWN + ".fake", OWN, false, false, false))
    }
}
