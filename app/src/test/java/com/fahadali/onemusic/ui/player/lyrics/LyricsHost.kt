package com.fahadali.onemusic.ui.player.lyrics

import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.playback.client.PositionReading
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer

/**
 * A test-only home for [LyricsView] until Now Playing hosts it: a plain activity whose page is a frost-like gradient (dark, with white
 * text, or light, with near-black text), the view filling it, its layouts built on a worker the test can wait on, and its clock on the
 * test's app time.
 */
class LyricsHost private constructor(val activity: AppCompatActivity, val view: LyricsView, private val worker: ExecutorService) {

    /** Runs [n] frames of app time (16 ms each). */
    fun step(n: Int = 1) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    /** Lets app time pass, a frame at a time. */
    fun pass(ms: Long) = step(((ms + 15) / 16).toInt())

    /** Lets layout passes and the worker's builds finish, and the main thread take them in. */
    fun settleLayouts() {
        repeat(4) {
            step(1)
            worker.submit {}.get()
        }
        step(2)
    }

    /** A reading of the playhead at [positionMs], taken now. */
    fun reading(positionMs: Long, playing: Boolean, jumps: Int = 0) =
        PositionReading(positionMs = positionMs, elapsedRealtimeMs = SystemClock.elapsedRealtime(), playing = playing, jumps = jumps)

    fun close() {
        (view.parent as? ViewGroup)?.removeView(view)
        step(1)
        worker.shutdownNow()
    }

    companion object {
        const val DARK_TOP = 0xFF3B2E52.toInt()
        const val DARK_BOTTOM = 0xFF17121F.toInt()
        const val LIGHT_TOP = 0xFFEADFD3.toInt()
        const val LIGHT_BOTTOM = 0xFFD5C4B6.toInt()
        const val TEXT_DARK = 0xFF141414.toInt()

        fun open(dark: Boolean = true): LyricsHost {
            // One frame per 16 ms of app time, as on a 60 Hz screen (the playing lyrics ask for a frame on every frame).
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
            val worker = Executors.newSingleThreadExecutor { Thread(it, "lyrics-host-worker") }
            val page = FrameLayout(activity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    if (dark) intArrayOf(DARK_TOP, DARK_BOTTOM) else intArrayOf(LIGHT_TOP, LIGHT_BOTTOM),
                )
            }
            val view = LyricsView(activity).apply {
                time = LyricsTime { SystemClock.elapsedRealtimeNanos() / 1e6 }
                this.worker = worker.asCoroutineDispatcher()
                setColors(if (dark) 0xFFFFFFFF.toInt() else TEXT_DARK)
            }
            page.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            activity.setContentView(page)
            view.shown = true
            return LyricsHost(activity, view, worker).also { it.step(2) }
        }

        /** Made-up lines, one every [everyMs] from [fromMs], each word timed when [worded]. */
        fun madeUpLines(count: Int = 24, fromMs: Long = 5_000L, everyMs: Long = 5_000L, worded: Boolean = false): List<LyricLine> =
            List(count) { i ->
                val text = MADE_UP[i % MADE_UP.size]
                val start = fromMs + i * everyMs
                if (!worded) {
                    LyricLine(start, text)
                } else {
                    var at = start
                    val step = (everyMs * 0.8 / text.split(' ').size).toLong()
                    LyricLine(start, text, text.split(' ').map { w -> LyricWord(at, at + step, w).also { at += step } })
                }
            }

        /** Lines written for these tests (not from any song). */
        val MADE_UP = listOf(
            "Paper boats along the quiet canal",
            "The lamps come on one by one",
            "I counted every window on the street",
            "and every one was gold",
            "Slow moon over the harbour wall",
            "we kept the radio low",
            "Somebody whistles a tune I almost know",
            "Hold the door, the rain is coming in",
            "Morning finds us on the stairs",
            "with the kettle singing",
            "Tell me where the trains go after midnight",
            "Every station sleeps but ours",
        )
    }
}
