package com.fahadali.onemusic.ui.youtube

import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.RadioResult
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Start radio's snackbar comes once the radio has loaded, seconds after the menu closed: by then the row or card the menu was opened
 * from may have been scrolled away and recycled (detached, no parent). The snackbar then goes on the page, never on that view.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RadioSnackbarTest {

    private val seed = Song(videoId = "vradio00001", title = "Low Tide", artist = "Marlow Fen", thumbnailUrl = null)

    @Test
    fun aRowRecycledWhileTheRadioLoadedDoesNotTakeTheSnackbar() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val row = FrameLayout(activity)
        val anchor = ImageButton(activity)
        row.addView(anchor)
        activity.setContentView(row)
        shadowOf(Looper.getMainLooper()).idle()
        val answer = CompletableDeferred<RadioResult>()
        Radio.start(activity, seed, anchor) { answer.await() }
        shadowOf(Looper.getMainLooper()).idle()

        // The list scrolled on: the row's More button left the window and its row.
        row.removeView(anchor)
        assertNull(anchor.parent)

        answer.complete(RadioResult.STARTED)
        shadowOf(Looper.getMainLooper()).idle()

        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val bar = content.findViewById<android.view.View>(com.google.android.material.R.id.snackbar_text)
        assertNotNull("the snackbar is on the page", bar)
    }

    @Test
    fun aRowStillOnScreenIsWhereTheSnackbarStarts() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val row = FrameLayout(activity)
        val anchor = ImageButton(activity)
        row.addView(anchor)
        activity.setContentView(row)
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(anchor, Radio.snackParent(activity, anchor))
        row.removeView(anchor)
        assertSame(activity.findViewById<ViewGroup>(android.R.id.content), Radio.snackParent(activity, anchor))
    }
}
