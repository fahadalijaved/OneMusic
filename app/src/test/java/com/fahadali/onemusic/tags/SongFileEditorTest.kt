package com.fahadali.onemusic.tags

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.tags.SongFileEditor.CoverEdit
import com.fahadali.onemusic.tags.SongFileEditor.Result
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Saving into a song's file: the edited copy takes its place only when it holds what was asked for and all of the song. The "tags" here
 * are a line of text at the head of the file, and the "song" is what follows.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SongFileEditorTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uri = Uri.parse("content://media/external/audio/media/7")
    private val file = File(context.filesDir, "song.mp3")
    private val sound = "x".repeat(300)

    /** Tags as one line, "TITLE=a|b;DATE=c", a line of pictures, "Front Cover:bytes", then the song. [ruin]: what goes wrong. */
    private inner class Fake : TagFiles {
        var ruin: (File) -> Unit = {}
        var refuses = false
        val written = mutableListOf<File>()

        override fun read(open: () -> Int): TagFiles.Contents? {
            val lines = target(open).readText().split("\n", limit = 3)
            if (lines.size < 3) return null
            return TagFiles.Contents(
                properties = lines[0].split(";").filter(String::isNotEmpty).associate { it.substringBefore("=") to it.substringAfter("=").split("|") },
                pictures = lines[1].split(";").filter(String::isNotEmpty).map { TagFiles.Picture(it.substringAfter(":").toByteArray(), "", it.substringBefore(":"), "") },
                lengthMs = lines[2].length * 1000,
            )
        }

        override fun write(open: () -> Int, properties: Map<String, List<String>>?, pictures: List<TagFiles.Picture>?): Boolean {
            if (refuses) return false
            val copy = target(open)
            written += copy
            val lines = copy.readText().split("\n", limit = 3).toMutableList()
            if (properties != null) lines[0] = properties.entries.joinToString(";") { it.key + "=" + it.value.joinToString("|") }
            if (pictures != null) lines[1] = pictures.joinToString(";") { it.type + ":" + it.data.decodeToString() }
            copy.writeText(lines.joinToString("\n"))
            ruin(copy)
            return true
        }

        /** The file an opened descriptor is of. */
        private fun target(open: () -> Int): File = File("/proc/self/fd/${open()}").canonicalFile
    }

    private val tags = Fake()
    private val editor = SongFileEditor(context, tags, { it.readText().substringAfterLast("\n") }, Dispatchers.Unconfined, SongFiles::descriptor)
    private val before = "TITLE=Tidewater;DATE=2021-05-07\nBack Cover:b;Front Cover:f\n$sound"

    @Before
    fun aSongOnThePhone() {
        file.writeText(before)
        SongFiles.install({ mode -> if (writable) mode else "r" }) { file }
    }

    /** Off: the song opens, and then takes no bytes (a card pulled out, say). */
    private var writable = true
    private val kept = File(context.filesDir, "song-edit")

    private fun save(changes: Map<TagField, String> = emptyMap(), cover: CoverEdit = CoverEdit.Keep) =
        runBlocking { editor.save(uri, null, changes, cover) }

    @Test
    fun theFieldsAndTheFrontCoverAreRead() = runBlocking {
        val loaded = checkNotNull(editor.load(uri))
        assertEquals("Tidewater", loaded.fields[TagField.TITLE])
        assertEquals("2021", loaded.fields[TagField.YEAR])
        assertArrayEquals("the front cover, not the first picture", "f".toByteArray(), loaded.cover)
    }

    @Test
    fun aChangedTitleGoesIntoTheFileAndNothingElseDoes() {
        assertEquals(Result.Saved, save(mapOf(TagField.TITLE to "High Tide")))
        assertEquals("TITLE=High Tide;DATE=2021-05-07\nBack Cover:b;Front Cover:f\n$sound", file.readText())
        assertTrue("only a copy is ever edited", tags.written.none { it == file.canonicalFile })
        assertTrue("and it is cleaned up", tags.written.none(File::exists))
    }

    @Test
    fun aShorterFileEndsWhereItShould() {
        assertEquals(Result.Saved, save(mapOf(TagField.TITLE to "", TagField.YEAR to "")))
        assertEquals("\nBack Cover:b;Front Cover:f\n$sound", file.readText())
    }

    @Test
    fun aNewCoverReplacesTheFrontOne() {
        assertEquals(Result.Saved, save(cover = CoverEdit.Replace("new".toByteArray())))
        assertEquals("TITLE=Tidewater;DATE=2021-05-07\nFront Cover:new;Back Cover:b\n$sound", file.readText())
    }

    @Test
    fun removingTheCoverLeavesNoPicture() {
        assertEquals(Result.Saved, save(cover = CoverEdit.Remove))
        assertNull(runBlocking { editor.load(uri) }!!.cover)
    }

    @Test
    fun aCopyThatLostPartOfTheSongNeverReplacesIt() {
        tags.ruin = { it.writeText(it.readText().dropLast(100)) }
        assertEquals(Result.Failed, save(mapOf(TagField.TITLE to "High Tide")))
        assertEquals(before, file.readText())
    }

    @Test
    fun aCopyThatDidNotTakeTheChangeNeverReplacesIt() {
        tags.ruin = { it.writeText(before) }
        assertEquals(Result.Failed, save(mapOf(TagField.TITLE to "High Tide")))
        assertEquals(before, file.readText())
    }

    @Test
    fun aFileThatCannotBeWrittenStaysAsItWas() {
        tags.refuses = true
        assertEquals(Result.Failed, save(mapOf(TagField.TITLE to "High Tide")))
        assertEquals(before, file.readText())
    }

    @Test
    fun aCopyOfTheSameLengthThatSoundsDifferentNeverReplacesIt() {
        tags.ruin = { it.writeText(it.readText().dropLast(1) + "y") }
        assertEquals(Result.Failed, save(mapOf(TagField.TITLE to "High Tide")))
        assertEquals(before, file.readText())
    }

    @Test
    fun aTagTheListenerDidNotTouchIsNeverLost() {
        tags.ruin = { it.writeText(it.readText().replace(";DATE=2021-05-07", "")) }
        assertEquals(Result.Failed, save(mapOf(TagField.TITLE to "High Tide")))
        assertEquals(before, file.readText())
    }

    @Test
    fun aSaveCutShortKeepsAWholeCopyAndIsFinishedFromIt() = runBlocking {
        writable = false
        assertEquals(Result.Unfinished, editor.save(uri, null, mapOf(TagField.TITLE to "High Tide"), CoverEdit.Keep))
        assertTrue(editor.unfinished(uri))
        file.writeText("half of a so")

        assertEquals("still nothing to write to", Result.Unfinished, editor.finish(uri))
        writable = true
        assertEquals(Result.Saved, editor.finish(uri))
        assertEquals("TITLE=High Tide;DATE=2021-05-07\nBack Cover:b;Front Cover:f\n$sound", file.readText())
        assertFalse(editor.unfinished(uri))
        assertEquals("nothing is left behind", 0, kept.list()!!.size)
    }

    @Test
    fun theNextStartFinishesASaveCutShort() = runBlocking {
        writable = false
        editor.save(uri, "/storage/emulated/0/Music/song.mp3", mapOf(TagField.TITLE to "High Tide"), CoverEdit.Keep)
        // Closed while a copy was still being edited: the song was never touched, and the copy means nothing.
        File(kept, "song9.mp3").writeText("half edited")
        writable = true

        assertEquals(listOf(uri to "/storage/emulated/0/Music/song.mp3"), editor.finishAll())
        assertTrue(file.readText().startsWith("TITLE=High Tide"))
        assertEquals(0, kept.list()!!.size)
    }

    @Test
    fun aFileWithNoTagsToReadSaysSo() = runBlocking {
        file.writeText("nothing here")
        assertNull(editor.load(uri))
    }
}
