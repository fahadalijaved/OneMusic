package com.fahadali.onemusic.engine.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.flow.StateFlow

/** The phone's connection as streaming needs to know it. */
enum class NetworkState {
    /** No network that reaches the internet. */
    OFFLINE,

    /** Wi-Fi or another connection that is not charged by the byte. */
    UNMETERED,

    /** Mobile data, or a Wi-Fi hotspot the phone treats as metered. */
    METERED,
}

/** Until the first report the phone is taken to be online, so nothing flashes "offline" while the app starts. */
val NETWORK_STATE = RuntimeKey("network", NetworkState.UNMETERED)

val RuntimeState.network: StateFlow<NetworkState> get() = flow(NETWORK_STATE)

/**
 * Follows the default network with one `ConnectivityManager` callback for the life of the process and publishes it as [NETWORK_STATE].
 * Registered off the main thread; the callbacks arrive on the system's own thread and only set the value.
 *
 * With no default network at all when it starts (airplane mode, no signal) Android sends the callback nothing, so a process started
 * offline would be taken to be online until a network came: that case is set to [NetworkState.OFFLINE] before registering. A default
 * network that exists is reported by the callback at once, with its capabilities.
 */
object NetworkMonitor {

    /** The state the callback reports to (one per process; tests start an app, and so a state, per test). */
    @Volatile
    private var startedFor: RuntimeState? = null

    /**
     * Follows the default network into [gate], which publishes what the app goes by ([NETWORK_STATE], [OFFLINE_REASON]). The first
     * answer is given before this returns: no network at all is offline at once.
     */
    @Synchronized
    fun start(context: Context, runtime: RuntimeState, gate: OfflineGate = OfflineGate(runtime)) {
        if (startedFor === runtime) return
        startedFor = runtime
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        if (runCatching { manager.activeNetwork == null }.getOrDefault(false)) gate.onNetwork(NO_NETWORK)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                gate.onNetwork(rawOf(capabilities))
            }

            override fun onLost(network: Network) {
                gate.onNetwork(NO_NETWORK)
            }

            override fun onUnavailable() {
                gate.onNetwork(NO_NETWORK)
            }
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }
            .onFailure { startedFor = null }
    }

    private val NO_NETWORK = RawNetwork(NetworkState.OFFLINE, captive = false, validated = false)

    /** What Android says of a network: its kind, and whether it is a captive portal or was validated. */
    fun rawOf(capabilities: NetworkCapabilities): RawNetwork = RawNetwork(
        state = stateOf(capabilities),
        captive = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
        validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
    )

    fun stateOf(capabilities: NetworkCapabilities): NetworkState = when {
        !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkState.OFFLINE
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> NetworkState.UNMETERED
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED) -> NetworkState.UNMETERED
        else -> NetworkState.METERED
    }
}
