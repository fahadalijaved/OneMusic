package com.fahadali.onemusic.engine.playback.stream

import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * What the stream resolver is allowed to pick: the bitrate ceiling for the connection the phone is on now (the Wi-Fi or the mobile
 * data quality setting, [Keys.STREAM_QUALITY_WIFI] and [Keys.STREAM_QUALITY_MOBILE]) and whether the account's Premium streams may
 * be asked for ([Keys.PREMIUM_AUDIO]).
 *
 * A change does not touch the track playing: the next resolve uses it. [currentMaxKbps] is read on the resolver's thread, at the
 * moment of each resolve, so it is never behind the settings.
 */
class StreamSettings(
    private val settings: SettingsStore,
    private val runtime: RuntimeState,
    scope: CoroutineScope,
) {

    /** The ceiling now, in kbps ([Int.MAX_VALUE]: none). */
    fun currentMaxKbps(): Int = maxKbpsFor(settings[Keys.STREAM_QUALITY_WIFI], settings[Keys.STREAM_QUALITY_MOBILE], runtime[NETWORK_STATE])

    /** Whether Premium streams may be asked for now. */
    fun currentPremium(): Boolean = settings[Keys.PREMIUM_AUDIO]

    /** The ceiling, following the settings and the connection. */
    val maxKbps: StateFlow<Int> = combine(
        settings.flow(Keys.STREAM_QUALITY_WIFI),
        settings.flow(Keys.STREAM_QUALITY_MOBILE),
        runtime.flow(NETWORK_STATE),
    ) { wifi, mobile, network -> maxKbpsFor(wifi, mobile, network) }
        .stateIn(scope, SharingStarted.Eagerly, currentMaxKbps())

    /** Whether Premium streams may be asked for, following the setting. */
    val premium: StateFlow<Boolean> = settings.flow(Keys.PREMIUM_AUDIO).stateIn(scope, SharingStarted.Eagerly, currentPremium())

    companion object {
        /**
         * The ceiling for the Wi-Fi level [wifi] and the mobile level [mobile] on [network]. Offline, the lower of the two: whichever
         * connection comes back, a stream resolved for it is never over what that connection allows.
         */
        fun maxKbpsFor(wifi: String, mobile: String, network: NetworkState): Int = when (network) {
            NetworkState.UNMETERED -> StreamQuality.maxKbps(wifi)
            NetworkState.METERED -> StreamQuality.maxKbps(mobile)
            NetworkState.OFFLINE -> minOf(StreamQuality.maxKbps(wifi), StreamQuality.maxKbps(mobile))
        }
    }
}
