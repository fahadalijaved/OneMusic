package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.download.DownloadEngine
import com.fahadali.onemusic.engine.download.DownloadEngineTest
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * "Add lyrics to downloaded songs": this install's files only (the others counted), files with lyrics left alone, every write-back
 * checked (a bad one put back), a kill mid-write mended from the journal, and the cursor kept. Files are plain files here; made-up lines.
 */
class LyricsRetagTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() = scope.cancel()

    private val lines = listOf(LyricLine(1_000L, "Paper boats along the kerb"), LyricLine(3_000L, "Sail the rain to somewhere new"))

    /** Downloads as plain files, with knobs for a write that goes wrong. */
    private inner class FakeFiles : LyricsRetag.Files {
        val songs = mutableListOf<DownloadedSong>()
        override var busy = false
        var breakWrites = 0
        var writes = 0
        val resized = mutableMapOf<String, Long>()

        fun add(id: String, owned: Boolean = true, bytes: ByteArray = DownloadEngineTest.fakeMp4(2_000)): File {
            val file = File(folder.root, "$id.m4a").apply { writeBytes(bytes) }
            songs += DownloadedSong(
                song = SongMeta(id, "Song $id", "The Made Up Band"), uri = "file://${file.path}", path = file.path, mime = DownloadEngine.MIME,
                sizeBytes = file.length(), owned = owned,
            )
            return file
        }

        private fun fileOf(uri: String) = File(uri.removePrefix("file://"))

        override suspend fun records() = songs.toList()

        override fun copyOut(uri: String, to: File) = runCatching { fileOf(uri).copyTo(to, overwrite = true); true }.getOrDefault(false)

        override fun writeBack(uri: String, from: File): Boolean {
            writes++
            if (breakWrites > 0) {
                breakWrites--
                // Half written: cut short, as a kill or a full disk would leave it.
                fileOf(uri).writeBytes(from.readBytes().copyOf((from.length() / 2).toInt()))
                return true
            }
            fileOf(uri).writeBytes(from.readBytes())
            return true
        }

        override fun head(uri: String, max: Int) = fileOf(uri).takeIf { it.isFile }?.let { MediaTagger.readHead(it, max) }

        override fun lengthOf(uri: String) = fileOf(uri).takeIf { it.isFile }?.length()

        override suspend fun rewritten(videoId: String, sizeBytes: Long) {
            resized[videoId] = sizeBytes
        }
    }

    private val files = FakeFiles()
    private val journal get() = File(folder.root, "files/${LyricsRetag.FILE_NAME}")
    private val scratch get() = File(folder.root, "cache/${LyricsRetag.SCRATCH_DIR}")
    private var asked = 0

    private fun retag(found: Boolean = true) = LyricsRetag(
        files = files,
        tagger = { MediaTagger(File(folder.root, "art"), File(folder.root, "tmp"), mayFetch = { false }) },
        lyricsFor = { asked++; if (found) LyricsTag.embeddable(lines) else null },
        journalFile = journal,
        scratchDir = scratch,
        scope = scope,
        io = Dispatchers.Unconfined,
    )

    private fun hasLyrics(file: File) = EmbeddedLyrics.fromBytes(file.readBytes()) != null

    @Test
    fun `only this install's files are changed, the rest counted`() = runBlocking {
        val mine = files.add("aaaaaaaaaaa")
        val theirs = files.add("bbbbbbbbbbb", owned = false)
        val before = theirs.readBytes()
        val r = retag()
        assertEquals(LyricsRetag.Outcome.DONE, r.run())
        assertTrue(hasLyrics(mine))
        assertArrayEquals(before, theirs.readBytes())
        val done = r.state.value as LyricsRetag.State.Finished
        assertEquals(1, done.counts.added)
        assertEquals(1, done.counts.notOwned)
        assertEquals(mine.length(), files.resized["aaaaaaaaaaa"])
        assertTrue("scratch copies go", scratch.listFiles().isNullOrEmpty())
    }

    @Test
    fun `a file that already has lyrics is left alone and not looked up`() = runBlocking {
        val file = files.add("aaaaaaaaaaa")
        runBlocking { MediaTagger(folder.newFolder(), folder.newFolder()).embed(file, files.songs[0].song.toSong(), "m4a", null, LyricsTag.embeddable(lines)) }
        val before = file.readBytes()
        val r = retag()
        r.run()
        assertArrayEquals(before, file.readBytes())
        assertEquals(0, asked)
        assertEquals(1, (r.state.value as LyricsRetag.State.Finished).counts.already)
    }

    @Test
    fun `a song with no lyrics anywhere is left as it was`() = runBlocking {
        val file = files.add("aaaaaaaaaaa")
        val before = file.readBytes()
        val r = retag(found = false)
        r.run()
        assertArrayEquals(before, file.readBytes())
        assertEquals(1, (r.state.value as LyricsRetag.State.Finished).counts.none)
    }

    @Test
    fun `a write-back that does not check out is put back as it was`() = runBlocking {
        val file = files.add("aaaaaaaaaaa")
        val before = file.readBytes()
        files.breakWrites = 1
        val r = retag()
        r.run()
        assertArrayEquals("the original is written back", before, file.readBytes())
        assertEquals(1, (r.state.value as LyricsRetag.State.Finished).counts.failed)
        assertNull(files.resized["aaaaaaaaaaa"])
    }

    @Test
    fun `a kill mid-write is mended from the journal on the next start`() = runBlocking {
        val file = files.add("aaaaaaaaaaa")
        val before = file.readBytes()
        // The state a kill leaves: copies in scratch, the journal naming them, the file half written.
        scratch.mkdirs()
        val original = File(scratch, "aaaaaaaaaaa.original.m4a").apply { writeBytes(before) }
        val tagged = File(scratch, "aaaaaaaaaaa.tagged.m4a").apply { writeBytes(before + ByteArray(100)) }
        file.writeBytes(tagged.readBytes().copyOf(50))
        journal.parentFile!!.mkdirs()
        val pending = LyricsRetag.Pending("file://${file.path}", "aaaaaaaaaaa", original.path, tagged.path, tagged.length())
        journal.writeText(
            Json.encodeToString(LyricsRetag.Journal.serializer(), LyricsRetag.Journal(cursor = null, pending = pending))
                .replaceFirst("{", "{\"schemaVersion\":1,"),
        )
        retag().restore()
        assertArrayEquals(before, file.readBytes())
        assertFalse(original.exists())
        assertFalse(tagged.exists())
    }

    @Test
    fun `a write that finished before the kill is kept`() = runBlocking {
        val file = files.add("aaaaaaaaaaa")
        val before = file.readBytes()
        scratch.mkdirs()
        val original = File(scratch, "aaaaaaaaaaa.original.m4a").apply { writeBytes(before) }
        val tagged = File(scratch, "aaaaaaaaaaa.tagged.m4a").apply { writeBytes(before + ByteArray(100) { 9 }) }
        file.writeBytes(tagged.readBytes())
        journal.parentFile!!.mkdirs()
        val pending = LyricsRetag.Pending("file://${file.path}", "aaaaaaaaaaa", original.path, tagged.path, tagged.length())
        journal.writeText(
            Json.encodeToString(LyricsRetag.Journal.serializer(), LyricsRetag.Journal(pending = pending)).replaceFirst("{", "{\"schemaVersion\":1,"),
        )
        retag().restore()
        assertArrayEquals(before + ByteArray(100) { 9 }, file.readBytes())
        assertEquals(before.size + 100L, files.resized["aaaaaaaaaaa"])
    }

    @Test
    fun `a drain holding the queue stops the pass, which goes on from its cursor`() = runBlocking {
        val first = files.add("aaaaaaaaaaa")
        val second = files.add("bbbbbbbbbbb")
        var calls = 0
        val r = LyricsRetag(
            files = files,
            tagger = { MediaTagger(File(folder.root, "art"), File(folder.root, "tmp"), mayFetch = { false }) },
            lyricsFor = {
                calls++
                // A drain starts while the first song is being done.
                files.busy = true
                LyricsTag.embeddable(lines)
            },
            journalFile = journal, scratchDir = scratch, scope = scope, io = Dispatchers.Unconfined,
        )
        assertEquals(LyricsRetag.Outcome.WAITING, r.run())
        assertTrue(hasLyrics(first))
        assertFalse(hasLyrics(second))
        files.busy = false
        val again = retag()
        assertEquals(LyricsRetag.Outcome.DONE, again.run())
        assertTrue(hasLyrics(second))
        assertEquals("the first song was not asked again", 1, asked)
        val counts = (again.state.value as LyricsRetag.State.Finished).counts
        assertEquals(2, counts.added)
        assertEquals(1, calls)
    }
}
