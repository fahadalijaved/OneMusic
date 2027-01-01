package com.fahadali.onemusic.ui.listening

import android.view.View
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.ListeningScreens
import com.fahadali.onemusic.screens.Pages
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.find
import com.fahadali.onemusic.screens.opened
import com.fahadali.onemusic.ui.detail.PageAddress
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A mix takes a few seconds to make: what the listener does meanwhile does not lose it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SoundtrackMakerTest {

    private fun ListeningFragment.card(): View = find<RecyclerView>(R.id.listening_list).findViewWithTag(SoundtrackCard.LONG_MIX)

    private fun View.turns() = findViewById<View>(R.id.soundtrack_making).isVisible

    private fun prepare(gate: CompletableDeferred<Unit>) {
        Screens.prepare()
        ListeningScreens.useSoundtracks(wait = { gate.await() })
        LibraryScreens.usePlayer(LibraryScreens.StillPlayer(emptyList(), 0, playing = false, buffering = false, positionMs = 0, durationMs = 0))
        ListeningScreens.seed()
    }

    private val page = PageAddress(PageAddress.Kind.LISTENING, bundleOf(ListeningFragment.KEY_MUSIC_FIRST to true))

    @Test
    fun aPhoneFoldedMeanwhileStillPlaysIt() {
        val gate = CompletableDeferred<Unit>()
        prepare(gate)
        Pages.launch(page).use { scenario ->
            scenario.onActivity { Screens.settle(2_000); it.opened<ListeningFragment>().card().performClick() }
            scenario.recreate()
            scenario.onActivity { Screens.settle(2_000); assertTrue("its ring still turns", it.opened<ListeningFragment>().card().turns()) }
            gate.complete(Unit)
            scenario.onActivity { a ->
                fun said() = a.window.decorView.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                Screens.settleUntil { said() != null }
                assertEquals("Playing: A long mix to sink into", said().text.toString())
                assertFalse(a.opened<ListeningFragment>().card().turns())
            }
        }
    }

    @Test
    fun aCardThatWasOutOfSightHasItsRingStopped() {
        val gate = CompletableDeferred<Unit>()
        prepare(gate)
        Pages.on<ListeningFragment>(page) { _, fragment ->
            Screens.settle(2_000)
            val list = fragment.find<RecyclerView>(R.id.listening_list)
            val card = fragment.card()
            card.performClick()
            Screens.settle(200)
            assertTrue(card.turns())
            list.scrollBy(0, 2 * list.height)
            assertFalse("out of sight, kept as it was", card.isAttachedToWindow)
            gate.complete(Unit)
            Screens.settle(1_500)
            list.scrollBy(0, -2 * list.height)
            Screens.settle(200)
            assertTrue(fragment.card().isAttachedToWindow)
            assertFalse(fragment.card().turns())
        }
    }
}
