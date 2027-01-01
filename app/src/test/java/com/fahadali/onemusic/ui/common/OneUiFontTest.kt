package com.fahadali.onemusic.ui.common

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Android's default font is Roboto on a Galaxy too: every text has to ask for One UI's own. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class OneUiFontTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun everyTextStyleIsInOneUisFont() {
        val styles = R.style::class.java.fields.filter { it.name.startsWith("TextAppearance_OneMusic_") }
        assertTrue(styles.size > 30)
        assertEquals(emptyList<String>(), styles.filter { family(it.getInt(null)) != "sec" }.map { it.name })
    }

    @Test
    fun nothingAsksForAndroidsOwnFont() {
        val androids = Regex("""sans-serif|Typeface\.DEFAULT|Typeface\.SANS_SERIF""")
        val files = listOf("src/main/java", "src/main/res").flatMap { File(it).walk() }.filter { it.extension == "kt" || it.extension == "xml" }
        assertTrue(files.size > 100)
        assertEquals(emptyList<String>(), files.filter { androids.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** The home screen draws them, and knows none of the app's styles. */
    @Test
    fun widgetsNameTheFontOnEveryText() {
        val text = Regex("""<(TextView|Chronometer|TextClock)\b[^>]*>""")
        val widgets = File("src/main/res/layout").listFiles { file -> file.name.startsWith("widget_") }!!
        assertTrue(widgets.size > 10)
        val without = widgets.filter { file -> text.findAll(file.readText()).any { "@string/one_ui_font" !in it.value } }
        assertEquals(emptyList<String>(), without.map { it.name })
    }

    private fun family(style: Int): String? =
        listOf(android.R.attr.fontFamily, androidx.appcompat.R.attr.fontFamily).firstNotNullOfOrNull { name ->
            val read = context.obtainStyledAttributes(style, intArrayOf(name))
            read.getString(0).also { read.recycle() }
        }
}
