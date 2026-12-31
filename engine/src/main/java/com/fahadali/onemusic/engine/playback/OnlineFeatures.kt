package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.playback.stream.VersionSwap
import com.fahadali.onemusic.engine.playback.stream.VersionSwapFeature
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.youtube.YouTubeHistoryFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The service's YouTube Music features, when it has the YouTube Music engine: AutoPlay, the play reports to the account's history,
 * radio ([SessionCommands.START_RADIO]) and "Play songs instead of music videos" (except for a video the Song / Video switch set to
 * Video: [keepVideo]). [clearContext] forgets the bounded context (an album)
 * the queue came from, when a radio replaces it. AutoPlay adds nothing while [holdAutoplay] says so.
 */
internal fun onlineFeatures(
    settings: SettingsStore,
    clearContext: () -> Unit,
    keepVideo: (String) -> Boolean = { false },
    holdAutoplay: StateFlow<Boolean> = MutableStateFlow(false),
): List<ServiceFeature> = listOf(
    AutoplayFeature(held = holdAutoplay),
    YouTubeHistoryFeature(),
    RadioFeature(clearContext = clearContext),
    VersionSwapFeature(VersionSwap.online { settings[Keys.PREFER_AUDIO_VERSIONS] }, keepVideo),
)
