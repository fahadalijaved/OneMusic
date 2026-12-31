package com.fahadali.onemusic.share

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.settings.LyricsCardStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * What Share picture hands another app: the card written to cacheDir/share (the newest only, over the last), offered by the app's own
 * FileProvider address with read access granted, through the system's chooser.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LyricsShareSheetTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** FileProvider keeps each authority's folders for the process; every Robolectric test has a cache folder of its own. */
    @Before fun forgetFolders() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
    }

    private fun card(style: String): Bitmap = LyricsShareCard.painter(ShareFakes.request(), style, true, ShareFakes.cover()).render(null)

    @Test fun theCardIsWrittenToTheShareFolderOverTheLastOne() {
        val first = ShareFiles.writePicture(context, card(LyricsCardStyles.COVER))
        val firstBytes = first.length()
        val second = ShareFiles.writePicture(context, card(LyricsCardStyles.STORY))
        assertEquals(File(context.cacheDir, "share/lyrics.png"), second)
        assertEquals(first, second)
        assertNotEquals(firstBytes, second.length())
        assertEquals(listOf("lyrics.png"), ShareFiles.dir(context).list()!!.toList())
    }

    @Test fun itIsOfferedByTheAppsOwnFileProvider() {
        val file = ShareFiles.writePicture(context, card(LyricsCardStyles.CLEAR))
        val uri = ShareFiles.uriFor(context, file)
        assertEquals("content", uri.scheme)
        assertEquals(context.packageName + ".share", uri.authority)
        assertTrue(uri.toString(), uri.path!!.endsWith("/lyrics.png"))
    }

    @Test fun throughTheChooserWithReadAccess() {
        val file = ShareFiles.writePicture(context, card(LyricsCardStyles.COVER))
        val chooser = ShareFiles.chooser(context, file, ShareFiles.PICTURE_MIME, "Share lyrics")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        @Suppress("DEPRECATION")
        val stream = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(ShareFiles.uriFor(context, file), stream)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(stream, send.clipData!!.getItemAt(0).uri)
    }

    @Test fun aSavedPictureIsNamedAfterTheSong() {
        assertEquals("onemusic-lyrics-paper-boats", ShareFiles.nameFor("Paper Boats!"))
        assertEquals("onemusic-lyrics", ShareFiles.nameFor("..."))
    }
}
