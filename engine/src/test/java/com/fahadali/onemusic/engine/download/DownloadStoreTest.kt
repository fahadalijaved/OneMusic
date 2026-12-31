package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The decisions a download makes before its file is kept: what it is called, and whether Android will keep one of it at all.
 *
 * Both fail late and badly. A wrong extension or MIME type is not a compile error and not a bad-sounding download: it is
 * `IllegalArgumentException: Unsupported MIME type` from inside a `ContentResolver.insert`, several frames from anything naming the
 * song, reported as a connection problem.
 */
class DownloadStoreTest {

    private fun song(title: String, artist: String, videoId: String = "abc123") =
        Song(videoId = videoId, title = title, artist = artist, thumbnailUrl = null)

    @Test
    fun `flac and wav map to the types the media store actually accepts`() {
        val flac = DownloadStore.storable("flac")
        assertEquals("flac", flac?.extension)
        assertEquals("audio/flac", flac?.mimeType)

        // The x- prefix is on the MIME type here and not on the extension.
        val wav = DownloadStore.storable("wav")
        assertEquals("wav", wav?.extension)
        assertEquals("audio/x-wav", wav?.mimeType)
    }

    @Test
    fun `alac and aac are filed as the mp4 they actually are`() {
        assertEquals("m4a", DownloadStore.storable("alac")?.extension)
        assertEquals("audio/mp4", DownloadStore.storable("alac")?.mimeType)
        assertEquals("audio/mp4", DownloadStore.storable("aac")?.mimeType)
    }

    @Test
    fun `ogg and opus are filed as ogg`() {
        assertEquals("ogg", DownloadStore.storable("opus")?.extension)
        assertEquals("audio/ogg", DownloadStore.storable("ogg")?.mimeType)
    }

    @Test
    fun `codecs are matched however a source spells them`() {
        assertEquals("flac", DownloadStore.storable("FLAC")?.extension)
        assertEquals("flac", DownloadStore.storable(" x-flac ")?.extension)
    }

    @Test
    fun `an unknown or absent codec is nothing to file`() {
        assertNull(DownloadStore.storable(null))
        assertNull(DownloadStore.storable(""))
        assertNull(DownloadStore.storable("webm"))
        assertNull(DownloadStore.storable("dsf"))
    }

    // ---- What the file is called -------------------------------------------

    @Test
    fun `the name is artist then title, and carries the extension asked for`() {
        assertEquals("Arijit Singh - Kesariya.m4a", DownloadStore.fileNameFor(song("Kesariya", "Arijit Singh"), "m4a"))
    }

    @Test
    fun `characters a volume or a shell would object to are replaced`() {
        assertEquals("D E - A B C.m4a", DownloadStore.fileNameFor(song("A/B: C?", "D|E"), "m4a"))
    }

    @Test
    fun `a row with nothing to name it falls back to the video id`() {
        assertEquals("xyz789.m4a", DownloadStore.fileNameFor(song("", "", "xyz789"), "m4a"))
    }

    @Test
    fun `the download location setting is read by its word, and anything else is Music`() {
        assertEquals(DownloadStore.Location.MUSIC, DownloadStore.Location.of("music"))
        assertEquals(DownloadStore.Location.APP, DownloadStore.Location.of("app"))
        assertEquals(DownloadStore.Location.MUSIC, DownloadStore.Location.of("sdcard"))
    }

    // ---- What a file really is ---------------------------------------------

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun sniffed(head: ByteArray, contentType: String = "", stated: String? = null) =
        Downloader.sniff(head, contentType, stated, totalBytes = null)

    private fun containerOf(head: ByteArray, stated: String? = null) =
        (sniffed(head, stated = stated) as? Downloader.Probe.File)?.container

    @Test
    fun `a file is filed by what its opening bytes are`() {
        assertEquals(Downloader.Container.FLAC, containerOf("fLaC\u0000\u0000".toByteArray()))
        assertEquals(Downloader.Container.MP4, containerOf("\u0000\u0000\u0000 ftypM4A ".toByteArray()))
        assertEquals(Downloader.Container.WAV, containerOf("RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray()))
        assertEquals(Downloader.Container.OGG, containerOf("OggS\u0000\u0002".toByteArray()))
        assertEquals(Downloader.Container.WEBM, containerOf(bytes(0x1A, 0x45, 0xDF, 0xA3, 0x01)))
        assertEquals(Downloader.Container.ADTS, containerOf(bytes(0xFF, 0xF1, 0x50, 0x80)))
        assertEquals(Downloader.Container.MP3, containerOf(bytes(0xFF, 0xFB, 0x90, 0x64)))
        assertEquals(Downloader.Container.MP3, containerOf("ID3\u0004\u0000".toByteArray()))
        assertEquals(Downloader.Container.ADTS, containerOf("ID3\u0004\u0000".toByteArray(), stated = "aac"))
        assertEquals("m4a", Downloader.Container.MP4.extension)
        assertEquals("audio/mpeg", Downloader.Container.MP3.mimeType)
    }

    @Test
    fun `a manifest is recognised whatever its URL or label says`() {
        assertEquals(Downloader.Probe.Manifest(dash = false), sniffed("#EXTM3U\n#EXT-X-VERSION:7\n".toByteArray(), stated = "flac"))
        assertEquals(
            Downloader.Probe.Manifest(dash = true),
            sniffed("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<MPD xmlns=".toByteArray()),
        )
        assertEquals(Downloader.Probe.Manifest(dash = false), sniffed("garbage".toByteArray(), contentType = "application/vnd.apple.mpegurl"))
    }

    @Test
    fun `bytes that are no audio container are not kept`() {
        assertNull(sniffed("<html><body>Not found".toByteArray()))
        assertNull(sniffed(ByteArray(0)))
        // AIFF has no extractor in the player, so a saved one could never play.
        assertNull(sniffed("FORM\u0000\u0000\u0000\u0000AIFFCOMM".toByteArray()))
    }

    @Test
    fun `an unstated bitrate is measured from the file's size`() {
        // 9.6 MB over four minutes is 320 kbps.
        assertEquals(320, DownloadPlanner.estimatedKbps(9_600_000, 240))
        assertNull(DownloadPlanner.estimatedKbps(null, 240))
        assertNull(DownloadPlanner.estimatedKbps(9_600_000, null))
        assertNull(DownloadPlanner.estimatedKbps(9_600_000, 0))
    }
}
