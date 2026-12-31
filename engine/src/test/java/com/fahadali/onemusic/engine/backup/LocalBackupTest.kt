package com.fahadali.onemusic.engine.backup

import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.search.SearchHistoryStore
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.settings.ThemeModes
import com.fahadali.onemusic.engine.stats.ListeningStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

class LocalBackupTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    /** One phone's stores, in a folder of its own. */
    private inner class Phone(name: String) {
        val root: File = folder.newFolder(name)
        val prefs = MemoryPrefs()
        val settings = SettingsStore(prefs)
        val playlists = PlaylistStore(File(root, PlaylistStore.FILE_NAME), scope)
        val favourites = FavouritesStore(File(root, FavouritesStore.FILE_NAME), scope)
        val searches = SearchHistoryStore(File(root, SearchHistoryStore.FILE_NAME), scope)
        val listening = ListeningStore(File(root, ListeningStore.DIRECTORY), scope, clock = { 1_796_342_400_000L }, zone = { ZoneOffset.UTC })
        val backup = LocalBackup(settings, playlists, favourites, searches, listening, clock = { 0L })
    }

    private fun song(id: String) = Song(
        videoId = "content://media/external/audio/media/$id",
        title = "Song $id",
        artist = "Artist",
        thumbnailUrl = null,
        albumName = "Album",
        localUri = "content://media/external/audio/media/$id",
    )

    private fun bytes(block: suspend (ByteArrayOutputStream) -> Unit) = runBlocking {
        ByteArrayOutputStream().also { block(it) }.toByteArray()
    }

    @Test
    fun everythingComesBackOnAnotherPhone() = runBlocking {
        val old = Phone("old")
        old.settings[Keys.THEME_MODE] = ThemeModes.DARK
        old.settings[Keys.PLAY_SPEED] = 1.25f
        old.settings[Keys.HIDDEN_FOLDERS] = listOf("/storage/emulated/0/Podcasts")
        old.settings[Keys.TRACKS_SORT] = "duration"
        val playlist = old.playlists.create("Gym", listOf(song("1"), song("2")))!!
        old.favourites.toggle(song("3"))
        old.searches.recordQuery("queen")
        old.listening.record(song("1"), 30_000L, countsAsPlay = true)
        val file = bytes { old.backup.export(it, versionName = "0.2.0") }

        val new = Phone("new")
        new.settings[Keys.SKIP_SILENCE] = true
        new.playlists.create("Will be replaced")
        val result = new.backup.import(ByteArrayInputStream(file))
        assertTrue(result.toString(), result is ImportResult.Ok)
        result as ImportResult.Ok
        assertEquals("0.2.0", result.from)
        assertEquals(1, result.playlists)

        assertEquals(ThemeModes.DARK, new.settings[Keys.THEME_MODE])
        assertEquals(1.25f, new.settings[Keys.PLAY_SPEED])
        assertEquals(listOf("/storage/emulated/0/Podcasts"), new.settings[Keys.HIDDEN_FOLDERS])
        assertEquals("duration", new.settings[Keys.TRACKS_SORT])
        // Not in the backup: back to its default.
        assertFalse(new.settings[Keys.SKIP_SILENCE])
        assertEquals(listOf("Gym"), new.playlists.load().map { it.title })
        assertEquals(listOf("Song 1", "Song 2"), new.playlists.get(playlist)!!.entries.map { it.song.title })
        assertEquals(listOf("Song 3"), new.favourites.load().map { it.song.title })
        assertEquals(listOf("queen"), new.searches.load().map { it.key })
        assertEquals(30_000L, new.listening.exportAll().single().tracks.single().ms)
        // Written to disk, not only held.
        assertEquals(listOf("Gym"), PlaylistStore(File(new.root, PlaylistStore.FILE_NAME), scope).load().map { it.title })
    }

    @Test
    fun thisPhonesOwnStateIsNeverInABackup() = runBlocking {
        val phone = Phone("phone")
        phone.prefs.values["onboarding_done"] = true
        phone.prefs.values["music_access_refused_for_good"] = true
        phone.settings[Keys.THEME_MODE] = ThemeModes.LIGHT
        val text = String(bytes { phone.backup.export(it, "1") })
        assertTrue(text.contains("\"theme_mode\""))
        assertFalse(text.contains("onboarding_done"))
        assertFalse(text.contains("music_access"))
    }

    @Test
    fun anotherAppsFileChangesNothing() = runBlocking {
        val phone = Phone("phone")
        phone.playlists.create("Mine")
        val foreign = """{"app":"someotherapp","schemaVersion":1,"playlists":{"playlists":[]}}"""
        assertEquals(ImportResult.NotOurs, phone.backup.import(ByteArrayInputStream(foreign.toByteArray())))
        assertEquals(listOf("Mine"), phone.playlists.load().map { it.title })
    }

    @Test
    fun aNewerOrBrokenFileChangesNothing() = runBlocking {
        val phone = Phone("phone")
        phone.settings[Keys.THEME_MODE] = ThemeModes.DARK
        val newer = """{"app":"onemusic","schemaVersion":2,"settings":{}}"""
        assertEquals(ImportResult.Newer, phone.backup.import(ByteArrayInputStream(newer.toByteArray())))
        assertEquals(ImportResult.Corrupt, phone.backup.import(ByteArrayInputStream("{ not json".toByteArray())))
        assertEquals(ImportResult.Corrupt, phone.backup.import(ByteArrayInputStream("""{"app":"onemusic"}""".toByteArray())))
        assertEquals(ThemeModes.DARK, phone.settings[Keys.THEME_MODE])
    }

    @Test
    fun unknownSettingsAndWrongTypesArePassedOver() = runBlocking {
        val phone = Phone("phone")
        val file = """{"app":"onemusic","schemaVersion":1,"settings":{
            "some_future_setting":{"type":"bool","value":"true"},
            "play_speed":{"type":"string","value":"fast"},
            "skip_silence":{"type":"bool","value":"true"},
            "crossfade_seconds":{"type":"int","value":"99"}}}"""
        val result = phone.backup.import(ByteArrayInputStream(file.toByteArray())) as ImportResult.Ok
        assertEquals(2, result.settings)
        assertFalse(phone.prefs.values.containsKey("some_future_setting"))
        assertEquals(1f, phone.settings[Keys.PLAY_SPEED])
        assertTrue(phone.settings[Keys.SKIP_SILENCE])
        // Kept in range.
        assertEquals(12, phone.settings[Keys.CROSSFADE_SECONDS])
    }

    @Test
    fun backupsAreNamedByDate() {
        assertEquals("onemusic-backup-2026-12-15.json", LocalBackup.suggestedName(LocalDate.of(2026, 12, 15)))
    }
}
