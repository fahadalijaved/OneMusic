package com.fahadali.onemusic

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.StrictMode
import android.view.Choreographer
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ImageResult
import coil3.request.allowHardware
import com.fahadali.onemusic.brief.DailyBrief
import com.fahadali.onemusic.engine.playback.PlaybackDependencies
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.playback.PlaybackSetup
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.releases.ReleaseAlerts
import com.fahadali.onemusic.report.CrashKeeper
import com.fahadali.onemusic.tags.SongFileEditor
import com.fahadali.onemusic.open.HomeShortcuts
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.LastTouch
import com.fahadali.onemusic.ui.common.ThemeMode
import com.fahadali.onemusic.widget.MusicTile
import com.fahadali.onemusic.widget.MusicWidgets
import com.fahadali.onemusic.widget.PlaylistWidgets
import com.fahadali.onemusic.widget.WidgetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The process entry point: makes the [AppGraph], puts the stored light / dark choice in place before the first screen, readies the
 * saved queue and shuffle for the player (the playback service and the screens share them), and starts the YouTube side off the main
 * thread: the stored account at once, InnerTubeX after the first frame.
 */
class OneMusicApp : Application(), PlaybackDependencies.Provider, SingletonImageLoader.Factory {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        CrashKeeper.install(this)
        if (BuildConfig.DEBUG) watchTheMainThread()
        graph = AppGraph(this)
        graph.youtube.installEarly()
        LastTouch.follow(this)
        ThemeMode.apply(graph.settings[Keys.THEME_MODE])
        PlaybackSetup.init(this, graph.settings)
        graph.startOnline()
        graph.startDownloads()
        graph.startLyrics()
        startYouTubeAfterTheFirstFrame()
        graph.appScope.launch { HomeShortcuts.publish(this@OneMusicApp) }
        graph.appScope.launch {
            // Only with one that fills itself is anything read for it; it may also come with a backup.
            graph.playlists.load()
            graph.playlists.playlists.first { all -> all.orEmpty().any { it.rules != null } }
            graph.smartPlaylists.start(graph.appScope)
        }
        graph.appScope.launch { graph.settings.flow(Keys.RELEASE_ALERTS).collect { on -> ReleaseAlerts.follow(this@OneMusicApp, on) } }
        graph.appScope.launch { graph.settings.flow(Keys.DAILY_BRIEF).collect { on -> DailyBrief.follow(this@OneMusicApp, on) } }
        graph.appScope.launch {
            if (WidgetStore.nothingPlays(this@OneMusicApp)) {
                MusicWidgets.update(this@OneMusicApp)
                MusicTile.update(this@OneMusicApp)
            }
            PlaylistWidgets.follow(this@OneMusicApp)
        }
        graph.appScope.launch(Dispatchers.IO) { if (SongFileEditor.hasUnfinished(this@OneMusicApp)) graph.songEdits.finishAll() }
    }

    /**
     * The app's image loader: Coil's own, except that while the phone is offline (no network, or Offline mode) pictures come from
     * its caches only, so nothing is asked of the network, and that pictures the glass is to show are kept where it sees them
     * ([CanvasBlur.hasIt]).
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OfflineImages { ::graph.isInitialized && graph.runtime.network.value == NetworkState.OFFLINE }) }
            .allowHardware(!CanvasBlur.hasIt)
            .build()

    /** While [offline], a picture is read from the caches only. */
    private class OfflineImages(private val offline: () -> Boolean) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            if (!offline()) return chain.proceed()
            val request = chain.request.newBuilder().networkCachePolicy(CachePolicy.DISABLED).build()
            return chain.withRequest(request).proceed()
        }
    }

    /** Debug builds log any disk or network work on the main thread, so a slip is seen before it is felt. */
    private fun watchTheMainThread() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
        )
    }

    /** The YouTube engine's start-up waits until the first screen has drawn its first frame. */
    private fun startYouTubeAfterTheFirstFrame() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                unregisterActivityLifecycleCallbacks(this)
                Choreographer.getInstance().postFrameCallback {
                    activity.window.decorView.post {
                        graph.youtube.start()
                        graph.followOnlineLibrary()
                    }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    override val playbackDependencies: PlaybackDependencies get() = graph.playbackDependencies
}
