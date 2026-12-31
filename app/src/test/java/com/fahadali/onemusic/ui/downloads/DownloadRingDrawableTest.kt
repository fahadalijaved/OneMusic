package com.fahadali.onemusic.ui.downloads

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.DownloadRingDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The download ring: its sweep follows the fraction (none, on a dotted track, while it is not known; a sliver at the start), it redraws only
 * when something it shows changed, and it never animates on its own.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = Application::class)
class DownloadRingDrawableTest {

    private val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Application>(), R.style.Theme_OneMusic)

    private class Counter : Drawable.Callback {
        var invalidations = 0
        var scheduled = 0
        override fun invalidateDrawable(who: Drawable) {
            invalidations++
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            scheduled++
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) = Unit
    }

    @Test
    fun theSweepFollowsTheFraction() {
        assertEquals(DownloadRingDrawable.UNKNOWN_SWEEP, DownloadRingDrawable.sweepOf(null), 0f)
        assertEquals(0f, DownloadRingDrawable.sweepOf(0f), 0f)
        assertEquals(DownloadRingDrawable.MIN_SWEEP, DownloadRingDrawable.sweepOf(0.001f), 0f)
        assertEquals(180f, DownloadRingDrawable.sweepOf(0.5f), 0.01f)
        assertEquals(360f, DownloadRingDrawable.sweepOf(1f), 0f)
    }

    @Test
    fun aDownloadWithNothingArrivingIsDottedWithNoArc() {
        val ring = DownloadRingDrawable(context, DownloadRingDrawable.SIZE_ROW_DP)
        ring.set(null, paused = false, failed = false)
        assertTrue(ring.dottedTrack)
        assertEquals(0f, ring.sweep, 0f)
        // A held album keeps the arc of the songs it has, on the dotted track.
        ring.set(0.5f, paused = false, failed = false, waiting = true)
        assertTrue(ring.dottedTrack)
        assertEquals(180f, ring.sweep, 0.01f)
        ring.set(0.5f, paused = false, failed = false)
        assertFalse(ring.dottedTrack)
        ring.set(null, paused = true, failed = false)
        assertFalse(ring.dottedTrack)
    }

    @Test
    fun itRedrawsOnlyWhenItsStateChanges() {
        val ring = DownloadRingDrawable(context, DownloadRingDrawable.SIZE_ROW_DP)
        val counter = Counter()
        ring.callback = counter
        ring.setFraction(0.25f)
        ring.setFraction(0.25f)
        ring.set(0.25f, paused = false, failed = false)
        assertEquals(1, counter.invalidations)
        ring.setPaused(true)
        ring.setPaused(true)
        ring.setFailed(true)
        assertEquals(3, counter.invalidations)
        ring.setFraction(Float.NaN)
        assertEquals(0f, ring.sweep, 0f)
        ring.setFraction(2f)
        assertEquals(360f, ring.sweep, 0f)
        // Drawing never schedules a frame of its own.
        val bitmap = Bitmap.createBitmap(ring.intrinsicWidth, ring.intrinsicHeight, Bitmap.Config.ARGB_8888)
        ring.setBounds(0, 0, ring.intrinsicWidth, ring.intrinsicHeight)
        listOf(true, false).forEach { failed ->
            ring.setFailed(failed)
            ring.draw(Canvas(bitmap))
        }
        assertEquals(0, counter.scheduled)
    }

    @Test
    fun itsSizesAreTheRowsTheActionsAndTheBadges() {
        val density = context.resources.displayMetrics.density
        assertEquals((24 * density).toInt(), DownloadRingDrawable(context, DownloadRingDrawable.SIZE_ROW_DP).intrinsicWidth)
        assertEquals((28 * density).toInt(), DownloadRingDrawable(context, DownloadRingDrawable.SIZE_ACTION_DP).intrinsicHeight)
        assertEquals((14 * density).toInt(), DownloadRingDrawable(context, DownloadRingDrawable.SIZE_BADGE_DP).intrinsicWidth)
    }
}
