package com.fahadali.onemusic.engine.runtime

import kotlinx.coroutines.flow.StateFlow

/** Why the app treats the phone as offline. */
enum class OfflineReason {
    /** Online. */
    NONE,

    /** No network at all (airplane mode, no signal). */
    NO_NETWORK,

    /** A network that only reaches a sign-in page (a captive portal: hotel or train Wi-Fi before signing in). */
    NO_INTERNET,

    /** The listener turned Offline mode on: nothing is fetched, downloads and songs on the phone keep playing. */
    OFFLINE_MODE,
}

/** The connection as Android reports it, before Offline mode is applied: what [NetworkMonitor] sees. */
data class RawNetwork(
    val state: NetworkState = NetworkState.UNMETERED,
    /** The network is behind a captive portal. */
    val captive: Boolean = false,
    /** Android checked that the network reaches the internet. */
    val validated: Boolean = true,
)

/** The connection as Android reports it ([OfflineGate] turns it into [NETWORK_STATE]). */
val RAW_NETWORK = RuntimeKey("raw_network", RawNetwork())

/** Android has reported the connection at least once since the process started (until then [NETWORK_STATE] is a guess). */
val NETWORK_REPORTED = RuntimeKey("network_reported", false)

/** Why the app is offline now; [OfflineReason.NONE] while it is online. */
val OFFLINE_REASON = RuntimeKey("offline_reason", OfflineReason.NONE)

val RuntimeState.offlineReason: StateFlow<OfflineReason> get() = flow(OFFLINE_REASON)

/**
 * Turns the connection Android reports ([RawNetwork]) and the Offline mode setting into what the rest of the app goes by: the
 * effective [NETWORK_STATE] (so every one of its readers keeps working unchanged) and the [OFFLINE_REASON] the screens word it with.
 *
 * Offline means no network, a captive portal, or Offline mode. A network Android has not (yet) validated stays online: a false
 * "offline" (a queue skipped, pages showing their offline states) is worse than a request that turns out slow.
 *
 * Both inputs set the outputs at once, on the caller's thread (the network callback's, or the setting's collector): no coroutine sits
 * between a change and what the app sees.
 */
class OfflineGate(private val runtime: RuntimeState) {

    private val lock = Any()
    private var raw = RawNetwork()
    private var manual = false
    private var published = false

    /** Android reported [network]. */
    fun onNetwork(network: RawNetwork) = synchronized(lock) {
        if (network == raw && published) return@synchronized
        raw = network
        runtime[RAW_NETWORK] = network
        publish()
        runtime[NETWORK_REPORTED] = true
    }

    /** Offline mode was turned on or off. */
    fun onOfflineMode(on: Boolean) = synchronized(lock) {
        // The setting's first reading (off) changes nothing: the network's own word stands until there is news.
        if (on == manual) return@synchronized
        manual = on
        publish()
    }

    private fun publish() {
        published = true
        val (state, reason) = effective(raw, manual)
        runtime[OFFLINE_REASON] = reason
        runtime[NETWORK_STATE] = state
    }

    companion object {
        /** The effective state and the reason for [raw] with Offline mode [manual]. */
        fun effective(raw: RawNetwork, manual: Boolean): Pair<NetworkState, OfflineReason> = when {
            manual -> NetworkState.OFFLINE to OfflineReason.OFFLINE_MODE
            raw.state == NetworkState.OFFLINE -> NetworkState.OFFLINE to OfflineReason.NO_NETWORK
            raw.captive -> NetworkState.OFFLINE to OfflineReason.NO_INTERNET
            else -> raw.state to OfflineReason.NONE
        }
    }
}
