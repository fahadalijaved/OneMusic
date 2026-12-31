package com.fahadali.onemusic.ui.common

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.stream.UnplayableNotice
import com.fahadali.onemusic.engine.runtime.RuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** A track playback passes over because it cannot be played is announced, with the reason when it is one the listener can act on. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class UnplayableNoticesTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun eachKindSaysWhy() {
        assertEquals(
            context.getString(R.string.unplayable_sign_in, "Marigold"),
            UnplayableNotices.text(context, UnplayableNotice("Marigold", UnplayableNotice.Kind.SIGN_IN, 1)),
        )
        assertEquals(
            context.getString(R.string.unplayable_live, "Radio"),
            UnplayableNotices.text(context, UnplayableNotice("Radio", UnplayableNotice.Kind.LIVE, 2)),
        )
        assertEquals(
            context.getString(R.string.unplayable_other, context.getString(R.string.unplayable_this_song)),
            UnplayableNotices.text(context, UnplayableNotice(null, UnplayableNotice.Kind.OTHER, 3)),
        )
        assertEquals(
            context.getString(R.string.unplayable_no_stream, "Safar"),
            UnplayableNotices.text(context, UnplayableNotice("Safar", UnplayableNotice.Kind.NO_STREAM, 4)),
        )
    }

    @Test
    fun aNewNoticeIsShownAsAToast() {
        val runtime = RuntimeState()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            UnplayableNotices.follow(context, runtime, scope)
            val notice = UnplayableNotice("Marigold", UnplayableNotice.Kind.OTHER, 1)
            val expected = UnplayableNotices.text(context, notice)
            val deadline = System.nanoTime() + 20_000_000_000L
            // Published until the collector (on another thread) has started and passed it on.
            var serial = 1L
            while (ShadowToast.getTextOfLatestToast() != expected && System.nanoTime() < deadline) {
                runtime[PlaybackRuntime.UNPLAYABLE_NOTICE] = notice.copy(serial = serial++)
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertTrue(ShadowToast.getTextOfLatestToast() == expected)
        } finally {
            scope.cancel()
        }
    }
}
