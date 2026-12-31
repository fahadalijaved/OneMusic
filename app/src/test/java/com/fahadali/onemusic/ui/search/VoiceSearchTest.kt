package com.fahadali.onemusic.ui.search

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.speech.RecognizerIntent
import android.view.View
import androidx.appcompat.widget.SearchView
import androidx.core.view.allViews
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The microphone in the search field: there when the phone can listen, and what was said is searched for. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class VoiceSearchTest {

    private fun search(listens: Boolean, test: (MainActivity) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs()
        if (listens) {
            val page = ComponentName("com.example.speech", "com.example.speech.Listen")
            val packages = shadowOf(Screens.app().packageManager)
            packages.addActivityIfNotPresent(page)
            packages.addIntentFilterForActivity(page, IntentFilter(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.startSearch()
                Screens.settle(500)
                test(a)
            }
        }
    }

    private fun MainActivity.said(words: String) {
        val asked = shadowOf(this).nextStartedActivityForResult
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, asked.intent.action)
        shadowOf(this).receiveResult(asked.intent, Activity.RESULT_OK, Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(words)))
        Screens.settle(800)
    }

    private fun View.named(name: Int): View? = allViews.firstOrNull { it.isShown && it.contentDescription == context.getString(name) }

    @Test
    fun whatIsSaidIsSearchedFor() = search(listens = true) { a ->
        val dock = a.findViewById<SearchDock>(R.id.search_dock)
        assertNull("nothing to clear yet", dock.named(R.string.search_clear))
        dock.named(R.string.search_voice)!!.performClick()
        a.said("harbour")
        assertEquals("harbour", dock.words)
        assertEquals("harbour", (a.supportFragmentManager.findFragmentByTag(SearchFragment.TAG) as SearchFragment).query)
        assertNull("the cross has the microphone's place", dock.named(R.string.search_voice))
        dock.named(R.string.search_clear)!!.performClick()
        assertTrue(dock.named(R.string.search_voice)!!.isShown)
    }

    @Test
    fun aPhoneThatCannotListenHasNoMicrophone() = search(listens = false) { a ->
        assertNull(a.findViewById<SearchDock>(R.id.search_dock).named(R.string.search_voice))
    }

    @Test
    @Config(sdk = [36], qualifiers = Screens.UNFOLDED)
    fun unfoldedTheToolbarsFieldHasItToo() = search(listens = true) { a ->
        val field = a.window.decorView.allViews.filterIsInstance<SearchView>().first { it.isShown }
        field.named(R.string.search_voice)!!.performClick()
        a.said("harbour")
        assertEquals("harbour", field.query.toString())
        assertFalse((a.supportFragmentManager.findFragmentByTag(SearchFragment.TAG) as SearchFragment).query.isEmpty())
    }
}
