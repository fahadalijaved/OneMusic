package com.fahadali.onemusic.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A see-through widget's words on the home screen's wallpaper: by One UI's own word on it, whatever the phone's light or dark mode. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = Application::class)
class WidgetWallpaperTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    /** What One UI has for the icons' names, the status bar and the navigation bar. */
    private fun say(names: Int, status: Int = names, navigation: Int = status) {
        for ((name, word) in WidgetWallpaper.DARK_WORDS.zip(listOf(names, status, navigation))) Settings.System.putInt(context.contentResolver, name, word)
    }

    private fun text(look: WidgetLook, cover: Int? = null) = WidgetColours.of(look, cover, WidgetWallpaper.colour(context)).text

    private val seeThrough = listOf(WidgetLook(opacity = 30, colourful = false), WidgetLook(opacity = 1, colourful = false), WidgetLook(background = false, colourful = false))

    @Test
    fun onADarkWallpaperTheWordsAreWhiteInLightModeToo() {
        say(0)
        for (look in seeThrough) {
            assertEquals("$look", WidgetColours.WHITE, text(look).light)
            assertEquals("$look", WidgetColours.WHITE, text(look).dark)
            assertEquals("$look, on a cover's colour", WidgetColours.WHITE, text(look.copy(colourful = true), 0xFFB5525C.toInt()).light)
        }
    }

    @Test
    fun onALightOneTheyAreBlackInDarkModeToo() {
        say(1)
        for (look in seeThrough) {
            assertEquals("$look", WidgetColours.INK, text(look).light)
            assertEquals("$look", WidgetColours.INK, text(look).dark)
        }
    }

    /** A pink one on the Fold8 Ultra: the names are still white on it; on the cover the status bar is dark, inside only the navigation bar. */
    @Test
    fun onAMediumOneTheyAreBlackTheMomentABarIs() {
        for ((names, status, navigation) in listOf(Triple(0, 1, 0), Triple(0, 0, 1), Triple(1, 0, 0), Triple(-1, 0, 1))) {
            say(names, status, navigation)
            for (look in seeThrough) assertEquals("$names $status $navigation $look", WidgetColours.INK, text(look).light)
        }
        say(0, -1)
        assertEquals("an older One UI, with one of them", WidgetColours.WHITE, text(seeThrough.first()).light)
    }

    @Test
    fun aChosenThemeAndASolidCardStayAsTheyAre() {
        say(0)
        assertEquals(WidgetColours.INK, text(WidgetLook(opacity = 100, colourful = false)).light)
        assertEquals(WidgetColours.WHITE, text(WidgetLook(opacity = 100, colourful = false)).dark)
        assertEquals("light was chosen", WidgetColours.INK, text(WidgetLook(opacity = 30, colourful = false, theme = WidgetLook.Theme.LIGHT)).dark)
    }

    @Test
    fun anotherPhoneHasNoSuchWord() {
        assertNull(WidgetWallpaper.colour(context))
        val c = text(seeThrough.first())
        assertEquals("by the phone's mode, as before", WidgetColours.INK to WidgetColours.WHITE, c.light to c.dark)
    }

    @Test
    fun aNewWallpaperIsHeardOf() {
        var heard = 0
        val unwatch = WidgetWallpaper.watch(context) { heard++ }
        fun change() {
            for (name in WidgetWallpaper.DARK_WORDS) context.contentResolver.notifyChange(Settings.System.getUriFor(name), null)
            shadowOf(Looper.getMainLooper()).idle()
        }
        change()
        assertEquals("each of them", 3, heard)
        unwatch()
        change()
        assertEquals(3, heard)
    }

    /** With nothing of the app running One UI's word of it draws them again, once One UI has looked at the wallpaper itself. */
    @Test
    fun aNewWallpaperDrawsTheWidgetsAgain() {
        // A new view each time it is drawn, to tell that it was.
        val widgets = shadowOf(AppWidgetManager.getInstance(context)).apply { setAlwaysRecreateViewsDuringUpdate(true) }
        val id = widgets.createWidget(WideMusicWidget::class.java, R.layout.widget_preview_4x2)
        fun words() = widgets.getViewFor(id)
        val before = words()
        WallpaperReceiver().onReceive(context, Intent("another"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(WallpaperReceiver.SETTLES_MS * 2))
        assertSame("not for something else", before, words())
        WallpaperReceiver().onReceive(context, Intent(WallpaperReceiver.ACTION))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(WallpaperReceiver.SETTLES_MS - 100))
        assertSame("One UI has not looked at it yet", before, words())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertNotSame(before, words())
    }

    @Test
    fun severalInARowDrawThemOnceAfterTheLast() {
        val widgets = shadowOf(AppWidgetManager.getInstance(context)).apply { setAlwaysRecreateViewsDuringUpdate(true) }
        val id = widgets.createWidget(WideMusicWidget::class.java, R.layout.widget_preview_4x2)
        val before = widgets.getViewFor(id)
        fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        repeat(3) {
            WallpaperReceiver().onReceive(context, Intent(WallpaperReceiver.ACTION))
            pass(WallpaperReceiver.SETTLES_MS - 500)
            assertSame("another one came before it was drawn", before, widgets.getViewFor(id))
        }
        pass(600)
        val once = widgets.getViewFor(id)
        assertNotSame(before, once)
        pass(WallpaperReceiver.SETTLES_MS * 3)
        assertSame("and not again for the ones before", once, widgets.getViewFor(id))
    }
}
