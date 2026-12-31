package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistFilesTest {

    private fun song(n: Int, title: String, artist: String, path: String) = Song(
        videoId = "content://media/external/audio/media/$n",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationText = "3:20",
        localUri = "content://media/external/audio/media/$n",
        localPath = path,
    )

    private val songs = listOf(
        song(1, "Hello", "Adele", "/storage/emulated/0/Music/Adele/01 Hello.mp3"),
        song(2, "River", "Adele", "/storage/emulated/0/Music/Adele/02 River.mp3"),
        song(3, "Intro", "One", "/storage/emulated/0/Music/One/intro.mp3"),
        song(4, "Intro", "Two", "/storage/emulated/0/Music/Two/intro.mp3"),
    )
    private val library = LibraryState.Ready(songs, emptyList(), emptyList(), emptyList(), revision = 1, fromCache = false)

    private fun read(name: String, text: String) = PlaylistFiles.read(name, text.toByteArray())

    private fun found(file: PlaylistFile) = file.entries.map { PlaylistFiles.find(it, library)?.videoId?.substringAfterLast('/') }

    @Test
    fun `an smpl playlist reads in its order`() {
        val file = read(
            "Road.smpl",
            """{"version":1,"name":"Road trip","sortBy":4,"recentlyPlayedDate":0,"members":[
                {"type":65537,"title":"River","artist":"Adele","info":"/storage/emulated/0/Music/Adele/02 River.mp3","order":1},
                {"type":65537,"title":"Hello","artist":"Adele","info":"/storage/emulated/0/Music/Adele/01 Hello.mp3","order":0}]}""",
        )!!
        assertEquals("Road trip", file.name)
        assertFalse(file.favourites)
        assertEquals(listOf("1", "2"), found(file))
    }

    @Test
    fun `a player's own favourites file is told from a playlist`() {
        val file = read("!#Player_favorites_auto_backup#!.smpl", """{"name":"!#Player_favorites_auto_backup#!","members":[{"title":"Hello","info":"/a/b.mp3"}]}""")!!
        assertTrue(file.favourites)
        assertEquals("", file.name)
    }

    @Test
    fun `an m3u with lengths, names and a title`() {
        val file = read(
            "x.m3u8",
            "﻿#EXTM3U\r\n#PLAYLIST:Evening\r\n#EXTINF:200,Adele - Hello\r\nMusic\\Adele\\01 Hello.mp3\r\n\r\n#EXTINF:-1,Radio\r\nhttp://radio.example/stream\r\n",
        )!!
        assertEquals("Evening", file.name)
        assertEquals(listOf(PlaylistFile.Entry("Music/Adele/01 Hello.mp3", "Hello", "Adele", 200_000)), file.entries)
        assertEquals(listOf("1"), found(file))
    }

    @Test
    fun `a file from another phone is found by title and artist, then by name and the folders that agree`() {
        val moved = PlaylistFile.Entry(path = "/storage/1A2B-3C4D/Songs/whatever.mp3", title = "river", artist = "ADELE")
        assertEquals("2", PlaylistFiles.find(moved, library)?.videoId?.substringAfterLast('/'))
        val named = PlaylistFile.Entry(path = "/sdcard/Backup/Two/intro.mp3")
        assertEquals("4", PlaylistFiles.find(named, library)?.videoId?.substringAfterLast('/'))
        assertNull(PlaylistFiles.find(PlaylistFile.Entry(path = "/x/none.mp3", title = "None"), library))
    }

    @Test
    fun `a wrong length doesn't hide the song`() {
        val entry = PlaylistFile.Entry(title = "Hello", artist = "Adele", durationMs = 1_000)
        assertEquals("1", PlaylistFiles.find(entry, library)?.videoId?.substringAfterLast('/'))
    }

    @Test
    fun `a common file name is not enough when the playlist names another song`() {
        val other = PlaylistFile.Entry(path = "/sdcard/Elsewhere/intro.mp3", title = "Track 01", artist = "Nobody")
        assertNull(PlaylistFiles.find(other, library))
    }

    @Test
    fun `of two songs with one title the folder decides`() {
        val entry = PlaylistFile.Entry(path = "/storage/1A2B/Music/Two/intro.mp3", title = "Intro")
        assertEquals("4", PlaylistFiles.find(entry, library)?.videoId?.substringAfterLast('/'))
    }

    @Test
    fun `a radio address takes its name with it`() {
        val file = read("x.m3u", "#EXTM3U\n#EXTINF:-1,Radio One\nhttp://radio.example/1\nsong.mp3\n")!!
        assertEquals(PlaylistFile.Entry(path = "song.mp3"), file.entries.single())
    }

    @Test
    fun `a file address is decoded`() {
        val file = read("x.m3u", "#EXTM3U\nfile:///storage/emulated/0/Music/Adele/01%20Hello.mp3\n")!!
        assertEquals("/storage/emulated/0/Music/Adele/01 Hello.mp3", file.entries.single().path)
    }

    @Test
    fun `old western text is read too`() {
        val file = PlaylistFiles.read("x.m3u", "#EXTM3U\n#EXTINF:10,Beyoncé - Halo\nhalo.mp3\n".toByteArray(charset("windows-1252")))!!
        assertEquals("Beyoncé", file.entries.single().artist)
    }

    @Test
    fun `what is no playlist is refused`() {
        assertNull(read("notes.txt", "milk\neggs\n"))
        assertNull(read("backup.json", """{"playlists":[]}"""))
        assertNull(read("broken.smpl", "{\"members\": ["))
        assertNull(read("empty.m3u", "#EXTM3U\n"))
        assertNotNull(read("bare.m3u", "a.mp3\nb.flac\n"))
    }

    @Test
    fun `what is written reads back, YouTube Music tracks included`() {
        val online = Song(videoId = "dQw4w9WgXcQ", title = "Never", artist = "Rick", thumbnailUrl = null, durationText = "3:33")
        val text = PlaylistFiles.writeM3u("My\nlist", listOf(songs[0], online))
        val file = read("ignored.m3u8", text)!!
        assertEquals("My list", file.name)
        assertEquals(listOf(songs[0].videoId, "dQw4w9WgXcQ"), file.entries.map { PlaylistFiles.find(it, library)?.videoId })
        assertEquals("Never", PlaylistFiles.find(file.entries[1], library)?.title)
    }

    @Test
    fun `a playlist's name becomes a safe file name`() {
        assertEquals("AC_DC_ live_.m3u8", PlaylistFiles.fileName("AC/DC: live?"))
        assertEquals("playlist.m3u8", PlaylistFiles.fileName("..."))
    }
}
