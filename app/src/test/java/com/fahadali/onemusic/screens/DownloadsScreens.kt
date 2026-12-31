package com.fahadali.onemusic.screens

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadUsage
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.PartialInfo
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.ui.downloads.DownloadsViewModel
import com.fahadali.onemusic.ui.settings.FakeSongCache
import com.fahadali.onemusic.ui.settings.SettingsActivity.Page
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Downloads page and where downloads show elsewhere (an album's Download action, a playlist's menu, Favourites' badges, the
 * settings rows), on made-up downloads; shared by the phone, dark and unfolded picture classes. Nothing is downloaded.
 */
object DownloadsScreens {

    private const val MB = 1024L * 1024
    private const val GB = 1024 * MB

    /** The downloads as a page reads them: fixed, nothing runs. */
    class FakePort(snapshot: DownloadSnapshot, progress: Map<String, DownloadProgress> = emptyMap(), stopped: WaitReason? = null, private val free: Long = 22 * GB + 300 * MB) :
        DownloadsViewModel.DownloadsPort {
        override val snapshot = MutableStateFlow(snapshot)
        override val progress = MutableStateFlow(progress)
        override val stoppedFor = MutableStateFlow(stopped)
        override suspend fun usage() = DownloadUsage(snapshot.value.totalBytes, snapshot.value.count, free, 128 * GB)
        override fun pause(ids: Set<String>) = Unit
        override fun resume(ids: Set<String>) = Unit
        override suspend fun pauseAll() = Unit
        override fun resumeAll() = Unit
        override fun retry(ids: Set<String>) = Unit
        override fun cancel(ids: Set<String>) = Unit
    }

    private val TRACKS = listOf(
        "Paper Lanterns" to "The Quiet Hours", "Low Tide" to "Marlow Fen", "Glasshouse" to "Ada Mire", "Northbound" to "Kestrel Lane",
        "Slow Bloom" to "Juniper Vale", "Static Hearts" to "The Pale Coast", "After Rain" to "Ada Mire", "Ember" to "Ottoline",
        "Satellite Sky" to "Marlow Fen", "Halflight" to "The Quiet Hours", "Copper Moon" to "Rowan Field", "Drift" to "Kestrel Lane",
    )

    fun song(i: Int): Song {
        val (title, artist) = TRACKS[i % TRACKS.size]
        return Song("vdl%08d".format(i), title, artist, "https://lh3.googleusercontent.com/fake-dl-$i=w120-h120", durationText = "3:2$i")
    }

    private fun done(i: Int, size: Long = (5 * MB + i * 700_000L), at: Long = 1_000L - i, single: Boolean = true) =
        DownloadedSong(SongMeta.of(song(i)), uri = "file:///screens/${song(i).videoId}.m4a", mime = "audio/mp4", sizeBytes = size, addedAt = at, single = single)

    private fun job(i: Int, state: String = DownloadJob.STATE_QUEUED, failure: String? = null, partial: PartialInfo? = null) =
        DownloadJob(SongMeta.of(song(i)), collectionId = null, state = state, failure = failure, sequence = i.toLong(), partial = partial)

    private val album = DownloadCollection(
        "MPREb_dlscreens01", "Harbour Lights", "Marlow Fen", "https://lh3.googleusercontent.com/fake-album=w544-h544",
        DownloadCollection.KIND_ALBUM, songIds = (20..31).map { song(it).videoId }, addedAt = 2_000,
    )
    private val playlist = DownloadCollection(
        "VLPLdlscreens0001", "Evening Drive", "Playlist", "https://lh3.googleusercontent.com/fake-playlist=w544-h544",
        DownloadCollection.KIND_PLAYLIST, songIds = (40..47).map { song(it).videoId }, addedAt = 1_500,
    )

    /** 86 songs, about 1.4 GB: an album and a playlist downloaded whole, and songs on their own. */
    private fun downloaded(): Map<String, DownloadedSong> {
        val out = LinkedHashMap<String, DownloadedSong>()
        (0 until 60).forEach { i -> out[song(i + 100).videoId] = done(i + 100, size = 12 * MB + i * 60_000L) }
        (20..31).forEach { i -> out[song(i).videoId] = done(i, single = false) }
        (40..47).forEach { i -> out[song(i).videoId] = done(i, single = false) }
        // The newest songs on their own, listed first.
        (0..5).forEach { i -> out[song(i).videoId] = done(i, at = 5_000L - i) }
        return out
    }

    private fun inProgress(stopped: Boolean = false): Pair<Map<String, DownloadJob>, Map<String, DownloadProgress>> {
        val jobs = linkedMapOf(
            song(6).videoId to job(6),
            song(7).videoId to job(7),
            // A song Smart downloads queued: it waits for its own job (Wi-Fi and charging).
            song(8).videoId to job(8).let { if (stopped) it else it.copy(origin = DownloadOrigin.SMART) },
            song(9).videoId to job(9, DownloadJob.STATE_PAUSED, partial = PartialInfo("p", bytes = 2 * MB, length = 6 * MB)),
            song(10).videoId to job(10, DownloadJob.STATE_FAILED, failure = "NETWORK"),
        )
        val progress = if (stopped) emptyMap() else mapOf(song(6).videoId to DownloadProgress((3.2 * MB).toLong(), (7.1 * MB).toLong()))
        return jobs to progress
    }

    /** The page reads [port], and every list its marks; the song cache holds 640 MB. */
    fun install(port: FakePort) {
        val graph = Screens.app().graph
        graph.downloadsPort = port
        graph.downloadMarks = MutableStateFlow(DownloadMarks.of(port.snapshot.value, port.progress.value))
        graph.songCacheWork = FakeSongCache(640 * MB).work()
        OfflineFakes.install()
    }

    private fun page(name: String, port: FakePort, seed: () -> Unit = {}, musicAccess: Boolean = true, step: (DownloadsPageFragment) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare(musicAccess = musicAccess)
        OnlineFakes.install()
        install(port)
        seed()
        Pages.on<DownloadsPageFragment>(DownloadsPageFragment.page()) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1500)
            step(page)
            println("SCREENS $name: ${Screens.texts(page.requireView())}")
            Screens.shot(a, name)
        }
    }

    fun empty() = page("downloads_empty", FakePort(DownloadSnapshot(loaded = true)), seed = { smartDownloads(on = true) })

    // D1 chunk d.

    /** Nothing downloaded and Smart downloads off: the empty page offers it. */
    fun emptySmartOffer() = page("downloads_empty_smart_offer", FakePort(DownloadSnapshot(loaded = true)), seed = { smartDownloads(on = false) })

    /** After a reinstall with no access to music, a OneMusic folder in Music: "Find earlier downloads · Allow access to music". */
    fun relinkAccess() = page(
        "downloads_relink_access",
        FakePort(DownloadSnapshot(loaded = true)),
        seed = {
            @Suppress("DEPRECATION")
            java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC), "OneMusic").mkdirs()
        },
        musicAccess = false,
    )

    /** Settings > Downloads > Smart downloads, on, holding 28 songs it downloaded itself, last run at a fixed time. */
    fun smartDownloadsSettings() = SettingsScreens.page("smart_downloads_settings", Page.SMART_DOWNLOADS, before = {
        val graph = Screens.app().graph
        val songs = downloaded().entries.mapIndexed { i, (id, song) -> id to if (i < 28) song.copy(origin = DownloadOrigin.SMART) else song }.toMap()
        val port = FakePort(DownloadSnapshot(songs, loaded = true))
        graph.downloadsPort = port
        graph.downloadMarks = MutableStateFlow(DownloadMarks.of(port.snapshot.value, port.progress.value))
        smartDownloads(on = true)
        graph.device[DeviceKeys.SMART_LAST_RUN] = LAST_RUN
    })

    private fun smartDownloads(on: Boolean) {
        Screens.app().graph.settings[Keys.SMART_DOWNLOADS] = on
    }

    /** 16 December 2026, 07:40 UTC. */
    private const val LAST_RUN = 1_797_406_800_000L

    fun inProgressPage() {
        val (jobs, progress) = inProgress()
        page(
            "downloads_in_progress",
            FakePort(DownloadSnapshot(downloaded().filterKeys { it.startsWith("vdl0000000") }, emptyMap(), jobs, loaded = true), progress),
        )
    }

    fun done() = page(
        "downloads_done",
        FakePort(DownloadSnapshot(downloaded(), mapOf(album.id to album, playlist.id to playlist), loaded = true)),
    )

    fun selection() = page(
        "downloads_selection",
        FakePort(DownloadSnapshot(downloaded(), mapOf(album.id to album, playlist.id to playlist), loaded = true)),
    ) { page ->
        val list = page.find<RecyclerView>(R.id.library_list)
        // The first loose songs: after the storage card, the section, the header and the two collections.
        val rows = (0 until list.childCount).map { list.getChildAt(it) }.filter { it.findViewById<View>(R.id.row_more) != null }
        val songs = rows.drop(2)
        songs.getOrNull(0)?.performLongClick()
        Screens.settle(300)
        songs.getOrNull(2)?.performClick()
        songs.getOrNull(3)?.performClick()
        Screens.settle(800)
    }

    fun storageFull() {
        val (jobs, _) = inProgress(stopped = true)
        page(
            "downloads_storage_full",
            FakePort(DownloadSnapshot(downloaded(), emptyMap(), jobs, loaded = true), stopped = WaitReason.STORAGE, free = 40 * MB),
        )
    }

    // Offline (D1 chunk c).

    /** The downloads of [done], an album and a playlist downloaded whole and songs on their own. */
    fun donePort() = FakePort(DownloadSnapshot(downloaded(), mapOf(album.id to album, playlist.id to playlist), loaded = true))

    /** [count] songs downloaded on their own (at most 6). */
    fun fewPort(count: Int = 6) =
        FakePort(DownloadSnapshot(downloaded().filterKeys { it.startsWith("vdl0000000") }.entries.take(count).associate { it.key to it.value }, loaded = true))

    /** Songs whole in the song cache and never downloaded ("Also ready offline"). */
    fun cachedSongs(): List<Song> = (60..71).map { song(it).copy(videoId = "vch%08d".format(it)) }

    /** The Downloads page with a few downloads and the "Also ready offline" group, opened. */
    fun alsoReady() = page("downloads_also_ready", fewPort(2), seed = { OfflineFakes.install(cached = cachedSongs()) }) { page ->
        tapText(page.requireView(), page.getString(R.string.also_ready_show))
        Screens.settle(800)
        // The group comes after the downloads: scrolled to it, the bar collapsed.
        page.frame.appBarLayout.setExpanded(false, false)
        val list = page.find<RecyclerView>(R.id.library_list)
        list.scrollToPosition((list.adapter?.itemCount ?: 1) - 1)
        Screens.settle(800)
    }

    /** Clicks the first shown view whose text is [text]. */
    fun tapText(root: View, text: String): Boolean {
        if (root is android.widget.TextView && root.isShown && root.text?.toString() == text) return root.performClick()
        if (root is android.view.ViewGroup) for (i in 0 until root.childCount) if (tapText(root.getChildAt(i), text)) return true
        return false
    }

    // Settings.

    fun settingsDownloads() = SettingsScreens.page("settings_downloads", Page.DOWNLOADS, before = ::installSettings)

    fun storageWithDownloads() = SettingsScreens.page("storage_with_downloads", Page.STORAGE, before = ::installSettings)

    fun audioQualityDownloads() = SettingsScreens.page("audio_quality_downloads", Page.AUDIO_QUALITY, before = ::installSettings)

    private fun installSettings() {
        val graph = Screens.app().graph
        val port = FakePort(DownloadSnapshot(downloaded(), mapOf(album.id to album), loaded = true))
        graph.downloadsPort = port
        graph.downloadMarks = MutableStateFlow(DownloadMarks.of(port.snapshot.value, port.progress.value))
    }

    // Elsewhere.

    /** The marks for an album page whose songs are [ids]: none downloaded, coming in, or all here. */
    fun albumPort(ids: List<String>, state: String): FakePort {
        val metas = ids.mapIndexed { i, id -> SongMeta(id, "Song $i", "Marlow Fen") }
        val collection = DownloadCollection("MPREb_screens0001", "Harbour Lights", songIds = ids, addedAt = 1)
        fun downloadedSong(meta: SongMeta) = DownloadedSong(meta, uri = "file:///screens/${meta.videoId}.m4a", mime = "audio/mp4", sizeBytes = 6 * MB)
        val snapshot = when (state) {
            "running" -> DownloadSnapshot(
                songs = metas.take(3).associate { it.videoId to downloadedSong(it) },
                collections = mapOf(collection.id to collection),
                jobs = metas.drop(3).associate { it.videoId to DownloadJob(it, collectionId = collection.id) },
                loaded = true,
            )
            "done" -> DownloadSnapshot(
                songs = metas.associate { it.videoId to downloadedSong(it) },
                collections = mapOf(collection.id to collection),
                loaded = true,
            )
            else -> DownloadSnapshot(loaded = true)
        }
        val progress = if (state == "running") mapOf(ids[3] to DownloadProgress(3 * MB, 6 * MB)) else emptyMap()
        return FakePort(snapshot, progress)
    }

    /** Favourites' YouTube Music songs: downloaded, coming in, waiting and failed badges. */
    /** Favourites' downloads: two here, one coming in (none while [offline]: nothing arrives then), one waiting, one failed. */
    fun favouritesPort(liked: List<Song>, offline: Boolean = false): FakePort {
        fun meta(i: Int) = SongMeta.of(liked[i])
        val snapshot = DownloadSnapshot(
            songs = listOf(0, 3).associate { liked[it].videoId to DownloadedSong(meta(it), uri = "file:///s/$it.m4a", mime = "audio/mp4", sizeBytes = 5 * MB) },
            jobs = mapOf(
                liked[1].videoId to DownloadJob(meta(1), sequence = 1),
                liked[2].videoId to DownloadJob(meta(2), sequence = 2),
                liked[4].videoId to DownloadJob(meta(4), state = DownloadJob.STATE_FAILED, failure = "NETWORK", sequence = 3),
            ),
            loaded = true,
        )
        return FakePort(snapshot, if (offline) emptyMap() else mapOf(liked[1].videoId to DownloadProgress(2 * MB, 5 * MB)))
    }
}
