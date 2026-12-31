package com.fahadali.onemusic.youtube

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.engine.net.EngineConfig
import com.fahadali.onemusic.engine.net.MonotonicClock
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.stream.LAST_STREAM
import com.fahadali.onemusic.engine.playback.stream.StreamEvents
import com.fahadali.onemusic.engine.playback.stream.StreamSettings
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.youtube.potoken.PoTokenGenerator
import com.fahadali.onemusic.engine.youtube.stream.InnerTubeXResolver
import com.fahadali.onemusic.engine.youtube.stream.PlayerConfigStore
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import com.fahadali.onemusic.ui.common.AppLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the YouTube engine takes from the phone, set up in two steps:
 *
 *  - [installEarly], in `Application.onCreate`: plain assignments only (the clock, logcat for debug builds, the log header, the app's
 *    version for its own agent, the language, the stream ceiling and Premium, all into [EngineConfig]), and a watch on the last two.
 *    No file, no network, no WebView, and no engine object: none of the HTTP clients, the innertube client, the stream resolver or
 *    InnerTubeX is loaded here (each is made on first use, off the main thread).
 *  - [start], after the first frame, on [appScope]: the player config read from its file, then InnerTubeX with the BotGuard page
 *    behind its PoTokens. InnerTubeX warms itself a little later; local playback never waits for any of it.
 */
class YouTubeSetup(
    private val app: Application,
    private val settings: SettingsStore,
    private val runtime: RuntimeState,
    private val appScope: CoroutineScope,
    /** Whether the song cache holds bytes of a track (false before the cache is opened). Read off the main thread. */
    private val holdsBytes: (String) -> Boolean = { false },
) {
    private val started = AtomicBoolean(false)

    /** The stream ceiling and Premium, from the settings and the connection. */
    val streamSettings: StreamSettings by lazy { StreamSettings(settings, runtime, appScope) }

    fun installEarly() {
        MonotonicClock.nowMs = SystemClock::elapsedRealtime
        // Logcat on debug builds only; other builds keep the lines in the track log and write them nowhere else.
        if (BuildConfig.DEBUG) {
            TrackLog.echo = { level, tag, message, error ->
                when (level) {
                    'D' -> Log.d(tag, message, error)
                    'I' -> Log.i(tag, message, error)
                    'W' -> Log.w(tag, message, error)
                    else -> Log.e(tag, message, error)
                }
            }
        }
        TrackLog.headerLines = {
            listOf(
                "build: ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})",
                "device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            )
        }
        EngineConfig.appVersion = BuildConfig.VERSION_NAME
        // YouTube Music's language follows the app's own language choice.
        EngineConfig.appLanguage = { AppLanguage.current() }
        // The ceiling follows Settings > Streaming quality and the connection; Premium is the user's own answer (Accounts page).
        // Both are read at each resolve. A change drops the streams remembered for replays, so the next play of a track picks again,
        // except a track already partly in the song cache (the one playing, the one read ahead): its entry holds one stream's bytes,
        // and another stream picked under the new ceiling would be appended to them.
        EngineConfig.maxKbps = streamSettings::currentMaxKbps
        EngineConfig.premiumAudio = streamSettings::currentPremium
        appScope.launch {
            combine(streamSettings.maxKbps, streamSettings.premium) { kbps, premium -> kbps to premium }
                .drop(1)
                .collect { StreamResolver.forgetResolved(keep = holdsBytes) }
        }
        EngineConfig.debugLogging = BuildConfig.DEBUG
        StreamEvents.onStreamPicked = { runtime[LAST_STREAM] = it }
    }

    /** Once per process, after the first frame. Safe to call again (from a later screen, or the playback service). */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        appScope.launch(Dispatchers.IO) {
            val noBackup = app.noBackupFilesDir
            val config = PlayerConfigStore(File(noBackup, PlayerConfigStore.FILE_NAME), appScope)
            config.load()
            // BotGuard PoTokens minted in a hidden WebView: what the web clients need for some tracks. Without a WebView on the phone
            // the clients that need one are left out.
            val webView by lazy { runCatching { CookieManager.getInstance() }.isSuccess }
            val poTokens = PoTokenGenerator(createMinter = { PoTokenWebView.create(app) }, available = { webView })
            InnerTubeXResolver.initWith(noBackup, config, poTokens)
        }
    }

}
