package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import kotlinx.serialization.Serializable

/** Who asked for a download: the listener ([USER]), Smart downloads ([SMART], D1d), or Download queue ([QUEUE]). */
object DownloadOrigin {
    const val USER = "user"
    const val SMART = "smart"
    const val QUEUE = "queue"
}

/** What a song is kept as, between the index, the journal and a restart: enough to show it and to make its [Song] again. */
@Serializable
data class SongMeta(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val artistId: String? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val isVideo: Boolean = false,
    val isExplicit: Boolean? = null,
) {
    fun toSong(): Song = Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName,
        isVideo = isVideo,
        isExplicit = isExplicit,
    )

    companion object {
        fun of(song: Song) = SongMeta(
            videoId = song.videoId,
            title = song.title,
            artist = song.artist,
            thumbnailUrl = song.thumbnailUrl,
            durationText = song.durationText,
            artistId = song.artistId,
            albumId = song.albumId,
            albumName = song.albumName,
            isVideo = song.isVideo,
            isExplicit = song.isExplicit,
        )
    }
}

/**
 * One finished download, as `downloads.json` keeps it.
 *
 * [uri] is where the file is: a media store row (`content://`, in Music/OneMusic) or a private file (`file://`, in
 * filesDir/downloads/files). [path] is the file's path when Android names one, which playback prefers for formats that seek badly
 * through a content address.
 */
@Serializable
data class DownloadedSong(
    val song: SongMeta,
    val uri: String,
    val path: String? = null,
    val mime: String,
    val sizeBytes: Long = 0,
    val kbps: Int = 0,
    val itag: Int = 0,
    /** Epoch ms of the commit. */
    val addedAt: Long = 0,
    /** The artwork sidecar's `file://` address, when one was kept. */
    val art: String? = null,
    val origin: String = DownloadOrigin.USER,
    /** The file is this install's own (false: found again after a reinstall, D1d). */
    val owned: Boolean = true,
    /** Playback found the file gone; the screens offer to download it again. */
    val missing: Boolean = false,
    /** Downloaded on its own (not only as part of an album or playlist): removing a collection keeps it. */
    val single: Boolean = false,
) {
    val videoId: String get() = song.videoId
}

/** An album or playlist downloaded as a whole: its card on the Downloads page, and what removing it removes. */
@Serializable
data class DownloadCollection(
    /** The browse id (`MPREb…`, `VL…`), or `local:playlist:<id>` for one of the user's own playlists. */
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    /** [KIND_ALBUM], [KIND_PLAYLIST], [KIND_LOCAL_PLAYLIST] or [KIND_FAVORITES]. */
    val kind: String = KIND_ALBUM,
    /** Its songs, in the collection's order. */
    val songIds: List<String> = emptyList(),
    val addedAt: Long = 0,
) {
    companion object {
        const val KIND_ALBUM = "album"
        const val KIND_PLAYLIST = "playlist"
        const val KIND_LOCAL_PLAYLIST = "local_playlist"

        /** The Favourites tab's YouTube Music songs, downloaded together ([FAVORITES_ID]; Smart downloads follows it, D1d). */
        const val KIND_FAVORITES = "favorites"

        /** The id of the Favourites collection. */
        const val FAVORITES_ID = "favorites"

        /** The id prefix of one of the user's own playlists downloaded whole. */
        const val LOCAL_PLAYLIST_PREFIX = "local:playlist:"
    }
}

/** The whole of `downloads.json`. */
@Serializable
data class DownloadIndexFile(
    val songs: Map<String, DownloadedSong> = emptyMap(),
    val collections: Map<String, DownloadCollection> = emptyMap(),
)

/** Why a download is not running: the setting, the network or the phone holds it. */
enum class WaitReason {
    /** Downloads are set to Wi-Fi only and the phone is on mobile data. */
    WIFI,

    /** No network that reaches the internet. */
    NETWORK,

    /** Offline mode is on. */
    OFFLINE_MODE,

    /** Too little free storage to start. */
    STORAGE,

    /** Android's time limit for downloads in the background ran out; continues later. */
    TIME_LIMIT,

    /** The background job's window ended; continues later. */
    JOB_STOPPED,

    /** A Smart downloads song: fetched only by Smart downloads' own job, on Wi-Fi while charging. */
    SMART,
}

/** A queued download's state, as the screens show it. */
sealed interface DownloadStatus {
    data object Queued : DownloadStatus

    data class Waiting(val reason: WaitReason) : DownloadStatus

    /** [bytes] of [total] are on the phone; [total] is 0 until the length is known. */
    data class Running(val bytes: Long, val total: Long) : DownloadStatus {
        val fraction: Float get() = if (total <= 0) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
    }

    /** Paused by the listener; stays so until they resume it. */
    data object Paused : DownloadStatus

    data class Failed(val reason: DownloadFailure) : DownloadStatus
}

/** What a partial file holds, so a later transfer can carry on from its last byte. */
@Serializable
data class PartialInfo(
    /** The file's name in filesDir/downloads/partial (`<videoId>.<itag>.part`). */
    val file: String,
    val bytes: Long = 0,
    /** The whole stream's length. */
    val length: Long = 0,
    val itag: Int = 0,
    val mime: String = "",
)

/** One download not yet finished, as `jobs.json` keeps it. */
@Serializable
data class DownloadJob(
    val song: SongMeta,
    /** The collection the download was asked for with, if any. */
    val collectionId: String? = null,
    val origin: String = DownloadOrigin.USER,
    val attempts: Int = 0,
    /** [STATE_QUEUED], [STATE_PAUSED] or [STATE_FAILED]. */
    val state: String = STATE_QUEUED,
    /** When [state] is failed: the [DownloadFailure] name. */
    val failure: String? = null,
    /** Ask order: jobs run oldest first. */
    val sequence: Long = 0,
    val enqueuedAt: Long = 0,
    val partial: PartialInfo? = null,
    /** The one-shot "Download now" over the Wi-Fi-only setting (D1b). */
    val allowMetered: Boolean = false,
) {
    val videoId: String get() = song.videoId

    companion object {
        const val STATE_QUEUED = "queued"
        const val STATE_PAUSED = "paused"
        const val STATE_FAILED = "failed"
    }
}

/** The whole of `jobs.json`. */
@Serializable
data class DownloadJournalFile(
    val jobs: List<DownloadJob> = emptyList(),
    /** The next [DownloadJob.sequence]. */
    val nextSequence: Long = 1,
)

/** A downloaded file as playback needs it: where to read it and what it is. */
data class DownloadedFile(val uri: String, val path: String?, val mime: String, val sizeBytes: Long = 0)

/** The finished downloads, immutable: what every screen and the data source read. Lookups are map reads, safe on any thread. */
data class DownloadSnapshot(
    val songs: Map<String, DownloadedSong> = emptyMap(),
    val collections: Map<String, DownloadCollection> = emptyMap(),
    /** Unfinished downloads by video id. */
    val jobs: Map<String, DownloadJob> = emptyMap(),
    /** The index has been read from disk (until then everything reads as not downloaded). */
    val loaded: Boolean = false,
) {
    val count: Int get() = songs.size
    val totalBytes: Long by lazy { songs.values.sumOf { it.sizeBytes } }

    fun isDownloaded(videoId: String): Boolean = songs[videoId]?.missing == false

    companion object {
        val EMPTY = DownloadSnapshot()
    }
}

/** Bytes of one running download, sampled for the screens. */
data class DownloadProgress(val bytes: Long, val total: Long) {
    val fraction: Float get() = if (total <= 0) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
}

/** What asking for downloads did. */
sealed interface EnqueueResult {
    /** [added] songs were queued; [already] were downloaded or queued before. */
    data class Queued(val added: Int, val already: Int) : EnqueueResult

    /** Nothing to download (no YouTube Music songs among those asked for). */
    data object Nothing : EnqueueResult
}

/** Storage as the Downloads page shows it. */
data class DownloadUsage(
    /** Bytes the downloads take. */
    val downloadBytes: Long,
    val count: Int,
    /** Free bytes on the volume new downloads go to. */
    val freeBytes: Long,
    /** That volume's size. */
    val totalBytes: Long,
)
