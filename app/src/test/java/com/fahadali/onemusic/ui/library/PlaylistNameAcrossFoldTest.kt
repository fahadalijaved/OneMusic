package com.fahadali.onemusic.ui.library

import android.content.Intent
import android.widget.EditText
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.youtube.model.PlaylistPrivacy
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabPagerAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The playlist name dialogs over the main screen, which is made again when the phone is folded: they stay, and so does what was typed. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class PlaylistNameAcrossFoldTest {

    private fun dialogOf(a: MainActivity) =
        a.supportFragmentManager.also { it.executePendingTransactions() }.findFragmentByTag("playlist_name") as? AppCompatDialogFragment

    private fun alert(a: MainActivity) = dialogOf(a)!!.dialog as AlertDialog

    private fun onPlaylists(act: (ActivityScenario<MainActivity>) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { it.selectTab(MainTab.PLAYLISTS); Screens.settle(600) }
            act(scenario)
        }
    }

    private fun titles() = Screens.app().graph.userLists.playlists.value.orEmpty().map { it.title }

    @Test
    fun aNewPlaylistsNameStaysAndIsMade() = onPlaylists { scenario ->
        scenario.onActivity { a ->
            (a.supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.PLAYLISTS)) as LibraryPageFragment).onNewPlaylist()
            Screens.settle(300)
            alert(a).findViewById<EditText>(R.id.name_field)!!.setText("Night drive")
        }
        scenario.recreate()
        scenario.onActivity { a ->
            Screens.settle(600)
            val dialog = alert(a)
            assertEquals("Night drive", dialog.findViewById<EditText>(R.id.name_field)!!.text.toString())
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            Screens.settleUntil { "Night drive" in titles() }
            assertEquals(1, titles().count { it == "Night drive" })
            assertNull(dialogOf(a))
        }
    }

    @Test
    fun aNewNameGoesToThePlaylistItWasFor() = onPlaylists { scenario ->
        val lists = Screens.app().graph.userLists
        val id = kotlinx.coroutines.runBlocking { lists.load(); lists.createPlaylist("Old name") }!!
        scenario.onActivity { a ->
            PlaylistNameDialog.rename(a.supportFragmentManager, "names of OfTab(tab=PLAYLISTS)", id, "Old name", titles())
            Screens.settle(300)
            alert(a).findViewById<EditText>(R.id.name_field)!!.setText("New name")
        }
        scenario.recreate()
        scenario.onActivity { a ->
            Screens.settle(600)
            alert(a).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            Screens.settleUntil { "New name" in titles() }
            assertEquals("New name", lists.playlists.value!!.single { it.id == id }.title)
        }
    }

    @Test
    fun whoCanSeeItStaysPicked() = onPlaylists { scenario ->
        var said: PlaylistNameDialog.Answer? = null
        scenario.onActivity { a ->
            PlaylistNameDialog.createOnline(a.supportFragmentManager, "test", emptyList(), "Playlist")
            Screens.settle(300)
            alert(a).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            Screens.settle(300)
            val list: ListView = alert(a).listView
            list.performItemClick(list.getChildAt(1), 1, 1L)
        }
        scenario.recreate()
        scenario.onActivity { a ->
            PlaylistNameDialog.listen(a.supportFragmentManager, "test", a) { said = it }
            Screens.settle(600)
            assertEquals(1, alert(a).listView.checkedItemPosition)
            alert(a).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            Screens.settle(300)
        }
        assertEquals(PlaylistPrivacy.UNLISTED, said?.privacy)
        assertEquals("Playlist 1", said?.name)
    }
}
