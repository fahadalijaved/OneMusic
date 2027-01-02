package com.fahadali.onemusic.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.os.Looper
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.library.list.SmartList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The playlist widget's own settings: which lists, and whose colour. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class PlaylistWidgetSettingsTest {

    private val app get() = Screens.app()
    private val mine = PlaylistTile("p1", "Mine", art = "file:///a.jpg", songs = 3)
    private val online = PlaylistTile("VLx", "Road \"trip\"", art = "https://i.ytimg.com/a.jpg", online = true)
    private val artist = PlaylistTile("UCx", "نصرت", online = true, round = true)

    @Test
    fun `picked lists are kept with the widget, and forgotten with it`() {
        assertNull(WidgetStore.picked(app, 5))
        WidgetStore.nextPage(app, 5)
        WidgetStore.setPicked(app, 5, listOf(mine, online, artist))
        assertEquals("the song count is asked for anew", listOf(mine.copy(songs = null), online, artist), WidgetStore.picked(app, 5))
        assertEquals("a new choice starts at its first page", 0, WidgetStore.page(app, 5))
        WidgetStore.setPicked(app, 5, emptyList())
        assertNull("none ticked: by itself again", WidgetStore.picked(app, 5))
        WidgetStore.setPicked(app, 5, listOf(mine))
        PlaylistWidget().onDeleted(app, intArrayOf(5))
        assertNull(WidgetStore.picked(app, 5))
    }

    @Test
    fun `picked lists show as they are now, without the deleted ones`() {
        val renamed = mine.copy(title = "Mine, new name", art = "file:///b.jpg", songs = 9)
        val gone = PlaylistTile("p2", "Deleted")
        val byItself = listOf(PlaylistTile(PlaylistTile.FAVOURITES, "Favourites"))
        assertEquals(listOf(online, renamed), PlaylistTile.shown(listOf(online, gone, mine), byItself, listOf(renamed)))
        assertEquals(byItself, PlaylistTile.shown(null, byItself, listOf(renamed)))
        // An album that was pinned when it was picked, and is not any more: it is still there to play.
        val album = PlaylistTile(LibraryGroups.albumKey("Harbour Songs", "Lena Marsh"), "Harbour Songs")
        val smart = PlaylistTile(SmartList.RECENTLY_ADDED.key, "Recently added")
        assertEquals(listOf(album, smart), PlaylistTile.shown(listOf(album, smart, gone), byItself, emptyList()))
        assertEquals("all deleted: by itself again, not empty", byItself, PlaylistTile.shown(listOf(gone), byItself, emptyList()))
    }

    @Test
    fun `its page offers the lists and whose colour, and leaves out what is the music widget's`() {
        val id = 7
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(id, AppWidgetProviderInfo().apply { provider = ComponentName(app, PlaylistWidget::class.java) })
        val page = Robolectric.buildActivity(WidgetSettingsActivity::class.java, WidgetSettingsActivity.intent(app, id)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val rows = page.supportFragmentManager.findFragmentById(R.id.settings_page) as WidgetSettingsFragment
        fun row(key: String) = rows.findPreference<Preference>(key)!!
        for (key in listOf("lists", "background", "opacity", "colourful", "colour_from", "theme")) assertTrue(key, row(key).isVisible)
        for (key in listOf("group_shape", "cover")) assertFalse(key, row(key).isVisible)
        assertEquals("The song in the player", row("colour_from").summary)
        assertTrue(row("lists").summary.toString().startsWith("Automatic"))
        (row("colourful") as TwoStatePreference).callChangeListener(false)
        assertFalse("nothing to choose a colour from", row("colour_from").isEnabled)
        assertTrue(row("shuffle").isVisible)
        assertFalse("in order unless asked", (row("shuffle") as TwoStatePreference).isChecked)
        row("shuffle").callChangeListener(true)
        rows.keep()
        assertFalse(WidgetStore.look(app, id).colourful)
        assertTrue(WidgetStore.look(app, id).shuffle)
        val (ordered, mixed) = listOf(false, true).map { shadowOf(PlaylistPlayReceiver.pendingIntent(app, mine, it)).savedIntent }
        assertEquals(ordered.data, mixed.data)
        assertFalse("one widget's tap is not the other's", ordered.filterEquals(mixed))
    }

    @Test
    fun `the colour is the song's, or its list's, or that of the first list with a picture`() {
        val lists = listOf(PlaylistTile("a", "No picture"), PlaylistTile("b", "B", art = "b"), PlaylistTile("c", "C", art = "c"), PlaylistTile(PlaylistTile.FAVOURITES, "Favourites"))
        fun art(name: String, colour: Int) = WidgetArt.keep(name, WidgetArt.Art(android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888), colour))
        art("song", 1)
        art("b", 2)
        art("c", 3)
        val song = NowPlaying("s", artworkUrl = "song", from = "c")
        fun colour(look: WidgetLook, now: NowPlaying) = PlaylistWidgets.colourNow(app, look, lists, PlaylistWidgets.Scene(now))
        val byList = WidgetLook(colourFrom = WidgetLook.ColourFrom.LIST)
        assertEquals(1, colour(WidgetLook(), song))
        assertNull("nothing in the player", colour(WidgetLook(), NowPlaying.EMPTY))
        assertEquals(3, colour(byList, song))
        assertEquals(2, colour(byList, NowPlaying.EMPTY))
        assertTrue("Favourites have a colour of their own", colour(byList, song.copy(from = NowPlaying.from(null, "Favourites"))) != null)
        assertNull(colour(byList.copy(colourful = false), song))
    }
}
