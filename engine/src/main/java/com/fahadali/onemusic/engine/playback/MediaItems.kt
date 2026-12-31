package com.fahadali.onemusic.engine.playback

import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.fahadali.onemusic.engine.model.ArtistRef
import com.fahadali.onemusic.engine.model.NOTIFICATION_ART_PX
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.engine.playback.queue.autoplaySectionStart
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap

/*
 * How a [Song] travels as a Media3 [MediaItem] and back.
 *
 * The queue belongs to the player, and the UI only ever sees it back through a MediaController, so everything a queue row needs
 * about itself rides in the item's metadata extras: its tier, its entry id, where it was played from. A field dropped here is lost
 * as soon as a song passes through the session.
 */

/** The prefix of every metadata extra OneMusic puts on a queue item. */
private const val EXTRA = "com.fahadali.onemusic.extra."

/** Public metadata keys for queue categorisation and immutable queue entry identity. */
const val EXTRA_QUEUE_TIER = EXTRA + "queueTier"
const val EXTRA_QUEUE_ENTRY_ID = EXTRA + "queueEntryId"
const val EXTRA_CANONICAL_INDEX = EXTRA + "canonicalIndex"

/** Session extras the service publishes after it moved a queue row, so controllers re-read that row's tier. */
const val EXTRA_QUEUE_REFRESH_REVISION = EXTRA + "queueRefresh.revision"
const val EXTRA_QUEUE_REFRESH_ENTRY_ID = EXTRA + "queueRefresh.entryId"
const val EXTRA_QUEUE_REFRESH_MEDIA_ID = EXTRA + "queueRefresh.mediaId"
const val EXTRA_QUEUE_REFRESH_TIER = EXTRA + "queueRefresh.tier"

/**
 * Marks a queue entry as AutoPlay's rather than the user's. Carried on the item so it survives the trip through the session.
 */
private const val EXTRA_FROM_AUTOPLAY = EXTRA + "fromAutoplay"

/** @see Song.radioName */
private const val EXTRA_RADIO_NAME = EXTRA + "radioName"

/** @see Song.playbackSource */
private const val EXTRA_PLAYBACK_SOURCE = EXTRA + "playbackSource"
private const val EXTRA_PLAYBACK_SOURCE_TYPE = EXTRA + "playbackSourceType"
private const val EXTRA_PLAYBACK_SOURCE_ID = EXTRA + "playbackSourceId"

/**
 * The artist and album pages this track hangs under, when they are known. A queue restored after a restart, or a track read back by
 * the service, has only what the item carries.
 */
private const val EXTRA_ARTIST_ID = EXTRA + "artistId"
private const val EXTRA_ALBUM_ID = EXTRA + "albumId"

/** @see Song.setVideoId */
private const val EXTRA_SET_VIDEO_ID = EXTRA + "setVideoId"

/** @see Song.localUri */
internal const val EXTRA_LOCAL_URI = EXTRA + "localUri"

/** @see Song.localPath */
internal const val EXTRA_LOCAL_PATH = EXTRA + "localPath"

/**
 * How long the track runs, as the row that queued it said. [MediaMetadata.durationMs] is the player's to state (it takes the
 * decoder's figure); this is the row's claim, given back to the live queue by [toSong].
 */
private const val EXTRA_DURATION = EXTRA + "durationText"
private const val EXTRA_EXPLICIT = EXTRA + "explicit"
private const val EXTRA_SOURCE_QUALITY = EXTRA + "sourceQuality"
private const val EXTRA_SOURCE_HI_RES = EXTRA + "sourceHiRes"
private const val EXTRA_IS_VIDEO = EXTRA + "isVideo"
private const val EXTRA_VIDEO_ORIGIN = EXTRA + "isVideoOrigin"

// Song <-> Bundle, for session command arguments.

private const val ARTISTS_NAMES = "artistNames"
private const val ARTISTS_IDS = "artistIds"

/**
 * The credited artists read back out of a bundle. A credit with no page of its own comes back with a null id: the name still reads;
 * it simply has no page to open.
 *
 * Shorter of the two lists wins, and they are written together, so a bundle that has been through something which dropped one of
 * them yields what is left rather than a list of names with no ids or ids with no names.
 */
private fun Bundle.artistsFromBundle(): List<ArtistRef> {
    val names = getStringArrayList(ARTISTS_NAMES).orEmpty()
    val ids = getStringArrayList(ARTISTS_IDS).orEmpty()
    if (names.isEmpty() || ids.isEmpty()) return emptyList()
    return names.indices.map { index ->
        ArtistRef(name = names[index], browseId = ids.getOrNull(index)?.ifBlank { null })
    }
}

fun Song.toSongBundle(): Bundle = bundleOf(
    "videoId" to videoId,
    "title" to title,
    "artist" to artist,
    "thumbnailUrl" to thumbnailUrl,
    "durationText" to durationText,
    "artistId" to artistId,
    "albumId" to albumId,
    "albumName" to albumName,
    "isVideo" to isVideo,
    "isVideoOrigin" to isVideoOrigin,
    "setVideoId" to setVideoId,
    "fromAutoplay" to fromAutoplay,
    "radioName" to radioName,
    "localUri" to localUri,
    "downloadFormat" to downloadFormat,
    "localPath" to localPath,
    "sourceQuality" to sourceQuality,
    "playbackSource" to playbackSource,
    "playbackSourceType" to playbackSourceType?.name,
    "playbackSourceId" to playbackSourceId,
    "isExplicit" to (isExplicit ?: false),
    "queueTier" to queueTier.name,
    "queueEntryId" to queueEntryId,
    // `bundleOf` has no overload for a list of strings, so the two halves of the credits go in afterwards.
).apply {
    putStringArrayList(ARTISTS_NAMES, ArrayList(artists.map { it.name }))
    putStringArrayList(ARTISTS_IDS, ArrayList(artists.map { it.browseId.orEmpty() }))
}

fun songFromBundle(b: Bundle): Song {
    val queueTier = b.getString("queueTier")?.let {
        runCatching { QueueTier.valueOf(it) }.getOrNull()
    } ?: if (b.getBoolean("fromAutoplay")) QueueTier.AUTOPLAY else QueueTier.CONTEXT
    return Song(
        videoId = b.getString("videoId").orEmpty(),
        title = b.getString("title").orEmpty(),
        artist = b.getString("artist").orEmpty(),
        thumbnailUrl = b.getString("thumbnailUrl"),
        durationText = b.getString("durationText"),
        artistId = b.getString("artistId"),
        artists = b.artistsFromBundle(),
        albumId = b.getString("albumId"),
        albumName = b.getString("albumName"),
        isVideo = b.getBoolean("isVideo"),
        isVideoOrigin = b.getBoolean("isVideoOrigin"),
        setVideoId = b.getString("setVideoId"),
        radioName = b.getString("radioName"),
        localUri = b.getString("localUri"),
        downloadFormat = b.getString("downloadFormat"),
        localPath = b.getString("localPath"),
        sourceQuality = b.getString("sourceQuality"),
        playbackSource = b.getString("playbackSource"),
        playbackSourceType = b.getString("playbackSourceType")?.let { runCatching { PlaybackSourceType.valueOf(it) }.getOrNull() },
        playbackSourceId = b.getString("playbackSourceId"),
        isExplicit = if (b.containsKey("isExplicit")) b.getBoolean("isExplicit") else null,
        queueTier = queueTier,
        queueEntryId = b.getString("queueEntryId"),
    )
}

/**
 * Restores a [Song] from a queue item.
 *
 * It has to round-trip the fields used by the live queue UI and playback service. A field dropped here disappears as soon as a Song
 * passes through Media3, because controllers and service helpers read it back through this.
 */
fun MediaItem.toSong() = Song(
    videoId = mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString().orEmpty(),
    thumbnailUrl = mediaMetadata.artworkUri?.toString(),
    durationText = mediaMetadata.extras?.getString(EXTRA_DURATION),
    artistId = mediaMetadata.extras?.getString(EXTRA_ARTIST_ID),
    artists = mediaMetadata.extras?.artistsFromBundle() ?: emptyList(),
    albumId = mediaMetadata.extras?.getString(EXTRA_ALBUM_ID),
    albumName = mediaMetadata.albumTitle?.toString(),
    isExplicit = mediaMetadata.extras?.takeIf { it.containsKey(EXTRA_EXPLICIT) }
        ?.getBoolean(EXTRA_EXPLICIT),
    isVideo = mediaMetadata.extras?.getBoolean(EXTRA_IS_VIDEO) == true,
    isVideoOrigin = mediaMetadata.extras?.getBoolean(EXTRA_VIDEO_ORIGIN) == true ||
        mediaMetadata.extras?.getBoolean(EXTRA_IS_VIDEO) == true,
    setVideoId = mediaMetadata.extras?.getString(EXTRA_SET_VIDEO_ID),
    sourceQuality = mediaMetadata.extras?.getString(EXTRA_SOURCE_QUALITY),
    sourceHiRes = mediaMetadata.extras?.getBoolean(EXTRA_SOURCE_HI_RES) == true,
    queueTier = this.queueTier,
    queueEntryId = this.queueEntryId,
    radioName = mediaMetadata.extras?.getString(EXTRA_RADIO_NAME),
    playbackSource = mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE),
    playbackSourceType = mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE_TYPE)
        ?.let { runCatching { PlaybackSourceType.valueOf(it) }.getOrNull() },
    playbackSourceId = mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID),
    localUri = mediaMetadata.extras?.getString(EXTRA_LOCAL_URI),
    localPath = mediaMetadata.extras?.getString(EXTRA_LOCAL_PATH),
)

/*
 * The same queue metadata, kept by item identity in this process. The extras stay canonical (items rebuilt on the controller side
 * have only those); these maps answer for items whose extras cannot be read, which is the case in plain JVM tests, where Bundle is a
 * stub that returns nothing.
 */
internal val mediaItemTiers: MutableMap<MediaItem, QueueTier> = Collections.synchronizedMap(WeakHashMap())
internal val mediaItemEntryIds: MutableMap<MediaItem, String> = Collections.synchronizedMap(WeakHashMap())
internal val mediaItemCanonicalIndices: MutableMap<MediaItem, Int> = Collections.synchronizedMap(WeakHashMap())

/** @see Song.fromAutoplay */
val MediaItem.fromAutoplay: Boolean
    get() = queueTier == QueueTier.AUTOPLAY

/** @see Song.queueTier */
val MediaItem.queueTier: QueueTier
    get() {
        val tierFromExtras = when (mediaMetadata.extras?.getString(EXTRA_QUEUE_TIER)) {
            "USER_QUEUE" -> QueueTier.USER_QUEUE
            "CONTEXT" -> QueueTier.CONTEXT
            "AUTOPLAY" -> QueueTier.AUTOPLAY
            else -> if (mediaMetadata.extras?.getBoolean(EXTRA_FROM_AUTOPLAY) == true) {
                QueueTier.AUTOPLAY
            } else {
                null
            }
        }
        return tierFromExtras ?: mediaItemTiers[this] ?: QueueTier.CONTEXT
    }

/** @see Song.queueEntryId */
val MediaItem.queueEntryId: String?
    get() = mediaMetadata.extras?.getString(EXTRA_QUEUE_ENTRY_ID) ?: mediaItemEntryIds[this]

/** Provenance index within the canonical collection (0-based). */
val MediaItem.canonicalIndex: Int?
    get() {
        val extras = mediaMetadata.extras
        if (extras != null && extras.containsKey(EXTRA_CANONICAL_INDEX)) {
            val idx = extras.getInt(EXTRA_CANONICAL_INDEX, -1)
            if (idx >= 0) return idx
        }
        return mediaItemCanonicalIndices[this]
    }

/** Whether this item was selected from a music-video row, even after conversion. */
val MediaItem.isVideoOrigin: Boolean
    get() = mediaMetadata.extras?.getBoolean(EXTRA_VIDEO_ORIGIN) == true ||
        mediaMetadata.extras?.getBoolean(EXTRA_IS_VIDEO) == true

/** Keep album transitions intact, including local files without a catalogue id. */
internal fun MediaItem.sharesAlbumWith(next: MediaItem): Boolean {
    val first = mediaMetadata
    val second = next.mediaMetadata
    val id = first.extras?.getString(EXTRA_ALBUM_ID)
    val other = second.extras?.getString(EXTRA_ALBUM_ID)
    if (!id.isNullOrBlank() && !other.isNullOrBlank()) return id == other
    val source = first.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID)
    if (!source.isNullOrBlank() && source == second.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID) &&
        first.extras?.getString(EXTRA_PLAYBACK_SOURCE_TYPE) == PlaybackSourceType.ALBUM.name &&
        second.extras?.getString(EXTRA_PLAYBACK_SOURCE_TYPE) == PlaybackSourceType.ALBUM.name
    ) return true
    val title = first.albumTitle?.toString()
    val artist = first.artist?.toString()
    return !title.isNullOrBlank() && title.equals(second.albumTitle?.toString(), ignoreCase = true) &&
        !artist.isNullOrBlank() && artist.equals(second.artist?.toString(), ignoreCase = true)
}

/** Where AutoPlay's section of [items] begins, for a queue whose current entry is at [currentIndex]. */
fun autoplaySectionStart(items: List<MediaItem>, currentIndex: Int): Int =
    autoplaySectionStart(fromAutoplay = items.map { it.fromAutoplay }, currentIndex = currentIndex)

/**
 * MP4-family containers (m4a/aac/amr/wma/...) store their header or trailing metadata in a way that needs backward seeking to parse,
 * which the content:// route (ContentDataSource) does not reliably support; the same bytes read fine as a plain file. Formats like
 * flac/mp3/ogg/webm already seek correctly through content:// and are left alone.
 */
internal val DIRECT_FILE_URI_EXTENSIONS = setOf(
    "m4a", "m4b", "m4p", "mp4", "aac", "3ga", "3gp", "3gpp",
    "alac", "amr", "awb", "wma", "aif", "aiff", "ac3", "dts",
    // DSF keeps its tags at the end, so the extractor reads the tail first and seeks back to the audio; DFF walks every chunk to the
    // end before it starts, and seeks back the same way.
    "dsf", "dff",
)

/**
 * The URI a local track is played from: its content:// URI, or the plain file behind it for the formats in
 * [DIRECT_FILE_URI_EXTENSIONS] when that file can be read. [canRead] is the file check, replaceable in tests.
 */
internal fun resolvePlaybackUri(
    uriString: String,
    localPath: String?,
    canRead: (File) -> Boolean = { it.exists() && it.canRead() },
): String {
    if (localPath.isNullOrBlank() || !uriString.startsWith("content://")) return uriString
    val ext = localPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext !in DIRECT_FILE_URI_EXTENSIONS) return uriString
    val file = File(localPath)
    return if (canRead(file)) Uri.fromFile(file).toString() else uriString
}

/** Whether [id] names a file on the phone (a MediaStore row or a plain file) rather than a catalogue track. */
fun isLocalTrackId(id: String): Boolean = id.startsWith("content://") || id.startsWith("file://")

/**
 * Whether this song is a YouTube Music track rather than a file on the phone: it has no file ([Song.localUri]) and its id is a
 * YouTube video id (eleven characters of A-Z, a-z, 0-9, `-` and `_`).
 */
fun Song.isOnline(): Boolean = localUri == null && YouTubeUris.isVideoId(videoId)

/**
 * This song as a queue item.
 *
 * A file on the phone plays from [Song.localUri], or from the [Song.videoId] when that is itself a content:// or file:// URI. A
 * YouTube Music track ([isOnline]) plays from its `onemusic-src://` address, which the data source chain resolves to a stream when
 * it needs bytes (and never, when the song cache holds it whole). A song that is neither gets no URI; the session resolves such items
 * (or refuses them) when they are added.
 */
fun Song.toMediaItem(): MediaItem {
    val offlineUri = localUri?.takeIf { it.isNotBlank() }
    val uriString = offlineUri?.let { resolvePlaybackUri(it, localPath) }
        ?: videoId.takeIf(::isLocalTrackId)?.let { resolvePlaybackUri(it, localPath) }
        ?: videoId.takeIf { isOnline() }?.let(YouTubeUris::watchString)
    return MediaItem.Builder()
        .setMediaId(videoId)
        .setUri(uriString)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                // A native field rather than an extra: Media3 bundles it across the session on its own, and the lock screen and
                // Android Auto both draw it.
                .setAlbumTitle(albumName)
                // What the lock screen, the notification and the Now Bar draw, all of them large.
                .setArtworkUri(artworkAt(NOTIFICATION_ART_PX)?.toUri())
                // System media surfaces (One UI's Now Bar, Android Auto, Assistant) classify a session by its media type; untyped
                // sessions are treated as generic audio and lose the music card.
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                // What a queue entry has to carry about itself: which section of the queue it belongs to, its entry id, whether it
                // plays off the device and how long the row said it runs. The URI above does not survive the trip to a controller
                // (Media3 leaves localConfiguration out of the bundle it sends), so this is the only copy the UI sees.
                .apply {
                    if (queueTier != QueueTier.CONTEXT || queueEntryId != null || fromAutoplay ||
                        offlineUri != null || durationText != null ||
                        artistId != null || albumId != null || setVideoId != null ||
                        isExplicit != null || isVideo || isVideoOrigin || radioName != null ||
                        sourceQuality != null || localPath != null ||
                        playbackSource != null || playbackSourceType != null || playbackSourceId != null
                    ) {
                        setExtras(
                            bundleOf(
                                EXTRA_QUEUE_TIER to queueTier.name,
                                EXTRA_QUEUE_ENTRY_ID to queueEntryId,
                                EXTRA_FROM_AUTOPLAY to fromAutoplay,
                                EXTRA_RADIO_NAME to radioName,
                                EXTRA_PLAYBACK_SOURCE to playbackSource,
                                EXTRA_PLAYBACK_SOURCE_TYPE to playbackSourceType?.name,
                                EXTRA_PLAYBACK_SOURCE_ID to playbackSourceId,
                                EXTRA_LOCAL_URI to offlineUri,
                                EXTRA_LOCAL_PATH to localPath,
                                EXTRA_DURATION to durationText,
                                EXTRA_ARTIST_ID to artistId,
                                EXTRA_ALBUM_ID to albumId,
                                EXTRA_SET_VIDEO_ID to setVideoId,
                                EXTRA_EXPLICIT to isExplicit,
                                EXTRA_IS_VIDEO to isVideo,
                                EXTRA_VIDEO_ORIGIN to isVideoOrigin,
                                EXTRA_SOURCE_QUALITY to sourceQuality,
                                EXTRA_SOURCE_HI_RES to sourceHiRes,
                            ),
                        )
                    }
                }
                .build(),
        )
        .build()
        .also { item ->
            queueEntryId?.let { mediaItemEntryIds[item] = it }
            mediaItemTiers[item] = queueTier
        }
}

/**
 * Where a new queue starts playing. The selected track is moved to the head when a new queue is shuffled, so playback must begin
 * there rather than at its index in the unshuffled list.
 */
fun queueStartIndex(requestedIndex: Int, itemCount: Int, shuffled: Boolean): Int =
    if (shuffled) 0 else requestedIndex.coerceIn(0, itemCount - 1)
