package com.fahadali.onemusic.ui.shell

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.party.FakeSession
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.SettingsActivity
import dev.oneuiproject.oneui.layout.ToolbarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Listen together in the main screen's More options: somebody who joins a session has no song to open the player for. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class MainMenuTest {

    private fun launch(session: () -> FakeSession? = { null }, test: (MainActivity, FakeSession?) -> Unit) {
        Screens.prepare()
        OnlineFakes.install()
        val fake = session()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(800)
                test(a, fake)
            }
        }
    }

    private val MainActivity.together get() = findViewById<ToolbarLayout>(R.id.shell_frame).toolbar.menu.findItem(R.id.action_listen_together)

    @Test
    fun itOpensThePageWithoutASong() = launch { a, _ ->
        assertTrue(a.together.isVisible)
        assertEquals(a.getString(R.string.listen_together_title), a.together.title.toString())
        while (shadowOf(a).nextStartedActivity != null) Unit
        findToolbarMenu(a).performIdentifierAction(R.id.action_listen_together, 0)
        val opened = shadowOf(a).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, opened.component?.className)
        assertEquals(SettingsActivity.Page.LISTEN_TOGETHER.name, opened.getStringExtra(SettingsActivity.EXTRA_PAGE))
    }

    @Test
    fun inASessionItSaysHowManyThereAre() = launch({ FakeSession.of("Sara", "Omar") }) { a, session ->
        fun people(n: Int) = a.resources.getQuantityString(R.plurals.listen_together_people, n, n)
        assertTrue(a.together.title.toString(), a.together.title!!.endsWith(people(2)))
        session!!.tells("""{"t":"members","locked":false,"members":[{"id":"m0","name":"Sara","host":true,"connected":true,"away":false}]}""")
        assertTrue(a.together.title.toString(), a.together.title!!.endsWith(people(1)))
        Screens.app().graph.party.leave()
        Screens.settle(300)
        assertEquals(a.getString(R.string.listen_together_title), a.together.title.toString())
    }

    private fun findToolbarMenu(a: MainActivity) = a.findViewById<ToolbarLayout>(R.id.shell_frame).toolbar.menu
}
