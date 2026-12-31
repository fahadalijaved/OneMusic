package com.fahadali.onemusic.screens

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.tags.SongFiles
import com.fahadali.onemusic.tags.TagFiles
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.library.edit.EditSongActivity
import java.io.File

/** Edit song info, on a song whose tags are made up here (the real ones are read by a library made for phones). */
object EditSongScreens {

    private val uri = Uri.parse("content://media/external/audio/media/1000")

    private class Tags(private val cover: ByteArray?, private val properties: Map<String, List<String>>) : TagFiles {
        override fun read(open: () -> Int) = TagFiles.Contents(
            properties,
            listOfNotNull(cover?.let { TagFiles.Picture(it, "", "Front Cover", "image/png") }),
            lengthMs = 200_000,
        )

        override fun write(open: () -> Int, properties: Map<String, List<String>>?, pictures: List<TagFiles.Picture>?) = true
    }

    private val tags = mapOf(
        "TITLE" to listOf("Tidewater"),
        "ARTIST" to listOf("Ada Ferreira"),
        "ALBUM" to listOf("Harbour Songs"),
        "ALBUMARTIST" to listOf("Ada Ferreira"),
        "GENRE" to listOf("Folk"),
        "DATE" to listOf("2021-05-07"),
        "TRACKNUMBER" to listOf("3/12"),
    )

    private fun page(name: String, tagged: Boolean = true, step: (EditSongActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        SongFiles.install { File(Screens.app().cacheDir, "song.flac").apply { if (!exists()) writeText("song") } }
        val cover = LibraryScreens.songs()[0].thumbnailUrl?.let { File(it.removePrefix("file://")).readBytes() }
        Screens.app().graph.tagFiles = if (tagged) Tags(cover, tags) else Tags(null, emptyMap())
        val open = Intent(Screens.app(), EditSongActivity::class.java)
            .putExtra(EditSongActivity.EXTRA_URI, uri.toString())
            .putExtra(EditSongActivity.EXTRA_PATH, "/storage/emulated/0/Music/03 Tidewater.flac")
            // As it is opened on a large screen, though here it has the whole of it.
            .putExtra(SubPages.EXTRA_POP_OVER, Screens.app().resources.configuration.smallestScreenWidthDp >= SubPages.LARGE_SCREEN_DP)
        ActivityScenario.launch<EditSongActivity>(open).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1200)
                step(a)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    fun tagged() = page("edit-song")

    /** Nothing known about the song yet. */
    fun untagged() = page("edit-song-empty", tagged = false)

    /** The last field with the keyboard up: Cancel and Save stay over it. */
    fun keyboard() = page("edit-song-keyboard") { a ->
        val d = a.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (36 * d).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (20 * d).toInt()))
            .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, (36 * d).toInt(), 0, (20 * d).toInt()))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (320 * d).toInt()))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
        val content = a.window.decorView.findViewById<ViewGroup>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, _ -> ViewCompat.onApplyWindowInsets(v, insets) }
        ViewCompat.dispatchApplyWindowInsets(content, insets)
        Screens.settle(400)
        a.findViewById<EditText>(R.id.edit_track).apply {
            requestFocus()
            setSelection(text.length)
        }
        Screens.settle(600)
    }

    fun pictureMenu() = page("edit-song-picture") { a ->
        a.findViewById<View>(R.id.edit_art_box).performClick()
        Screens.settle(800)
    }

    /** The last save of the song was cut short. */
    fun unfinished() {
        val kept = File(Screens.app().filesDir, "song-edit").apply { mkdirs() }
        File(kept, "song1.flac").writeText("song")
        File(kept, "song1.flac.for").writeText("$uri\n/storage/emulated/0/Music/03 Tidewater.flac")
        page("edit-song-unfinished")
    }

    /** Leaving with something changed. */
    fun leave() = page("edit-song-leave") { a ->
        a.findViewById<EditText>(R.id.edit_title).setText("High Tide")
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(800)
    }
}
