package com.fahadali.onemusic.debug

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import java.util.WeakHashMap

/**
 * Debug builds only (made by the debug manifest; nothing of it is in a release build): counts the frames each screen draws while
 * something on it moves, and every 5 seconds of moving logs how many there were and how many took longer than a 120 Hz frame
 * (8.33 ms), under the tag OM/Frames. What is left is logged when the screen goes to the background.
 *
 * "Moving" is frames coming one after another: a gap of more than [IDLE_GAP_NS] between two frames is not counted, so a screen
 * standing still adds no time.
 */
class FrameWatch : ContentProvider() {

    override fun onCreate(): Boolean {
        // Not under the JVM tests: they draw no real frames.
        if (Build.FINGERPRINT == "robolectric") return true
        val app = context?.applicationContext as? Application ?: return true
        app.registerActivityLifecycleCallbacks(Watcher())
        return true
    }

    private class Watcher : Application.ActivityLifecycleCallbacks {
        private val handler: Handler by lazy { Handler(HandlerThread("FrameWatch").apply { start() }.looper) }
        private val counts = WeakHashMap<Activity, Count>()

        override fun onActivityResumed(activity: Activity) {
            val count = Count(activity.javaClass.simpleName)
            counts[activity] = count
            runCatching { activity.window.addOnFrameMetricsAvailableListener(count, handler) }
        }

        override fun onActivityPaused(activity: Activity) {
            val count = counts.remove(activity) ?: return
            runCatching { activity.window.removeOnFrameMetricsAvailableListener(count) }
            handler.post { count.flush(force = true) }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** One screen's frames, counted on the watch's own thread. */
    private class Count(private val screen: String) : Window.OnFrameMetricsAvailableListener {
        private var frames = 0
        private var slow = 0
        private var movingNs = 0L
        private var lastVsync = 0L

        override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropCountSinceLastInvocation: Int) {
            val vsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            val gap = vsync - lastVsync
            lastVsync = vsync
            if (gap in 1..IDLE_GAP_NS) movingNs += gap
            frames++
            if (metrics.getMetric(FrameMetrics.TOTAL_DURATION) > FRAME_120_HZ_NS) slow++
            slow += dropCountSinceLastInvocation
            frames += dropCountSinceLastInvocation
            if (movingNs >= REPORT_EVERY_NS) flush(force = false)
        }

        fun flush(force: Boolean) {
            if (frames == 0 || (!force && movingNs < REPORT_EVERY_NS)) return
            val share = slow * 100.0 / frames
            Log.i(TAG, "$screen: $frames frames in ${movingNs / 1_000_000} ms moving, $slow over 8.33 ms (${"%.1f".format(share)}%)")
            frames = 0
            slow = 0
            movingNs = 0
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    private companion object {
        const val TAG = "OM/Frames"
        const val FRAME_120_HZ_NS = 8_333_333L
        const val REPORT_EVERY_NS = 5_000_000_000L
        const val IDLE_GAP_NS = 100_000_000L
    }
}
