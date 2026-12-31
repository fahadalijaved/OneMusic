package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.ui.library.MemoryPrefs
import com.fahadali.onemusic.ui.permissions.Access
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one notification ask of downloads: on the first Download tap only, only where notifications are a permission and Android would
 * still ask, never again afterwards; a refusal says so once.
 */
class NotificationAskTest {

    private val device = SettingsStore(MemoryPrefs())
    private var asks = 0
    private var refusals = 0

    private fun ask(needed: Boolean = true, access: Access = Access.ASK, answer: Boolean = false) = NotificationAsk(
        device = device,
        permissionNeeded = needed,
        access = { access },
        ask = { onAnswer ->
            asks++
            onAnswer(answer)
        },
        refused = { refusals++ },
    )

    @Test
    fun theFirstTapAsksOnceAndARefusalIsSaidOnce() {
        val first = ask(answer = false)
        assertTrue(first.onDownloadTapped())
        assertFalse(first.onDownloadTapped())
        assertFalse(ask().onDownloadTapped())
        assertEquals(1, asks)
        assertEquals(1, refusals)
        assertTrue(device[DeviceKeys.DOWNLOAD_NOTIF_ASKED])
    }

    @Test
    fun anAnswerOfYesSaysNothing() {
        assertTrue(ask(answer = true).onDownloadTapped())
        assertEquals(0, refusals)
    }

    @Test
    fun beforeAndroid13ItNeverAsksNorLater() {
        assertFalse(ask(needed = false).onDownloadTapped())
        assertFalse(ask(needed = true).onDownloadTapped())
        assertEquals(0, asks)
    }

    @Test
    fun allowedOrRefusedForGoodItDoesNotAsk() {
        assertFalse(ask(access = Access.ALLOWED).onDownloadTapped())
        assertEquals(0, asks)
        val other = SettingsStore(MemoryPrefs())
        val refusedBefore = NotificationAsk(other, true, { Access.OPEN_SETTINGS }, { asks++ }, { refusals++ })
        assertFalse(refusedBefore.onDownloadTapped())
        assertEquals(0, asks)
        assertTrue(NotificationAsk.shouldAsk(true, Access.ASK))
        assertFalse(NotificationAsk.shouldAsk(false, Access.ASK))
    }
}
