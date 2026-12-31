package com.fahadali.onemusic.ui.player.now.video

import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.VideoScreens
import com.fahadali.onemusic.ui.common.BusySpinner
import com.fahadali.onemusic.ui.player.now.StatusLineView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Now Playing on Video while the picture is on its way: the cover with a spinner on it, and the line under the seek bar says so. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class VideoWaitTest {

    private val waiting = VideoOffer(mediaId = VideoScreens.ID, available = true, mode = VideoMode.VIDEO)

    private fun <T : View> all(root: View, type: Class<T>): List<T> = buildList {
        if (type.isInstance(root)) add(type.cast(root)!!)
        if (root is ViewGroup) for (i in 0 until root.childCount) addAll(all(root.getChildAt(i), type))
    }

    /** Seen: itself and all it stands in, none of them see-through. */
    private fun View.seen(): Boolean = isShown && generateSequence(this) { it.parent as? View }.all { it.alpha > 0f }

    /** A picture that is there almost at once comes without the spinner and the words flashing by. */
    @Test
    fun aQuickPictureComesWithoutAWord() = VideoScreens.page { a, _ ->
        val line = a.findViewById<StatusLineView>(R.id.np_status)
        val spinner = { all(a.findViewById(R.id.np_art_box), BusySpinner::class.java).any { it.seen() } }
        VideoScreens.say(waiting, settleMs = 100)
        assertFalse(spinner())
        assertNotEquals(a.getString(R.string.now_playing_video_loading), line.currentText)
        VideoScreens.say(waiting.copy(width = 1280, height = 720, drawn = true), settleMs = 1_000)
        assertFalse(spinner())
        assertNotEquals(a.getString(R.string.now_playing_video_loading), line.currentText)
    }

    /** The song goes on meanwhile, and its button stays the one that pauses it. */
    @Test
    fun thePlayButtonStaysWhileOnlyThePictureIsLate() = VideoScreens.page { a, say ->
        say(waiting)
        assertTrue(a.findViewById<View>(R.id.np_play_glyph).isShown)
        VideoScreens.say(VideoScreens.status.copy(phase = StreamPhase.BUFFERING))
        assertTrue(a.findViewById<View>(R.id.np_play_glyph).isShown)
        assertFalse(a.findViewById<View>(R.id.np_load_ring).isShown)
        // No connection is about the song too.
        VideoScreens.say(VideoScreens.status.copy(phase = StreamPhase.WAITING_OFFLINE))
        assertNotEquals(a.getString(R.string.now_playing_video_loading), a.findViewById<StatusLineView>(R.id.np_status).currentText)
    }

    /** Let go of and opened again: the mini player's cover is never dimmed. */
    @Test
    fun foldedThePageTakesTheVeilAway() = VideoScreens.page { a, say ->
        say(waiting)
        val box = a.findViewById<View>(R.id.np_art_box)
        assertTrue(all(box, BusySpinner::class.java).any { it.seen() })
        a.panel.collapse(animate = false)
        Screens.settle(500)
        assertFalse(all(box, BusySpinner::class.java).any { (it.parent as View).run { alpha > 0f && visibility == View.VISIBLE } })
    }

    @Test
    fun theCoverStaysUnderASpinnerUntilAFrameIsDrawn() = VideoScreens.page { a, say ->
        val art = a.findViewById<ViewGroup>(R.id.np_art_box)
        val line = a.findViewById<StatusLineView>(R.id.np_status)
        val loading = a.getString(R.string.now_playing_video_loading)
        val full = { all(art, View::class.java).first { it.contentDescription == a.getString(R.string.video_full_screen) } }
        val spinner = { all(art, BusySpinner::class.java).any { it.seen() } }
        val picture = { all(art, android.view.TextureView::class.java).single().seen() }

        say(waiting.copy(mode = VideoMode.SONG))
        assertFalse(spinner())
        assertNotEquals(loading, line.currentText)

        say(waiting)
        assertTrue(spinner())
        assertFalse("no black box over the cover", picture())
        assertFalse(full().seen())
        assertEquals(loading, line.currentText)
        assertEquals(loading, line.contentDescription)

        // Its size is known before its first frame: still nothing to see.
        say(waiting.copy(width = 1280, height = 720))
        assertTrue(spinner())
        assertFalse(picture())

        say(waiting.copy(width = 1280, height = 720, drawn = true))
        assertFalse(spinner())
        assertTrue(picture())
        assertTrue(full().seen())
        assertNotEquals(loading, line.currentText)
        assertNotEquals(loading, line.contentDescription)

        // It could not be played: back to the cover, and nothing is waited for.
        say(waiting.copy(mode = VideoMode.SONG, failed = true))
        assertFalse(spinner())
        assertFalse(picture())
        assertNotEquals(loading, line.currentText)
    }
}
