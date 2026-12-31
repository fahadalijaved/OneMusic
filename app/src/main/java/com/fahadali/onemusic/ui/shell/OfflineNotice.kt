package com.fahadali.onemusic.ui.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * When the main screen says "You're offline. 142 songs on this phone and downloads still play.": once per process, the first time
 * the phone goes offline after it was seen online. A start that is already offline is no news (nothing is said), and coming back
 * online says nothing either: pending downloads simply carry on.
 *
 * Fed only with the network Android has reported (with Offline mode applied): the state the app starts with is a guess.
 */
class OfflineNotice {

    private val due = MutableStateFlow(false)

    /** The notice is waiting for the main screen. */
    val pending: StateFlow<Boolean> get() = due

    private var sawOnline = false
    private var told = false

    /** The effective network now ([offline]); true when this is the going offline the notice is for. */
    @Synchronized
    fun onNetwork(offline: Boolean): Boolean {
        if (!offline) {
            sawOnline = true
            return false
        }
        if (!sawOnline || told) return false
        told = true
        due.value = true
        return true
    }

    /** The main screen takes the notice to show it; false when there is none (or another screen took it). */
    fun take(): Boolean = due.compareAndSet(true, false)
}
