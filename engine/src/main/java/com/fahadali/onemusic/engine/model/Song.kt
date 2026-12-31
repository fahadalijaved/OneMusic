package com.fahadali.onemusic.engine.model

/** Tier of an item in the playback queue. */
enum class QueueTier {
    /** Explicitly queued by user ("Play Next", "Add to Queue", or preserved user queue). */
    USER_QUEUE,
    /** Part of the active Album, Playlist, or Artist collection context. */
    CONTEXT,
    /** Dynamically generated radio recommendations appended when context/user queue ends. */
    AUTOPLAY,
}

/** Identity of one occurrence in a live queue, independent of its timeline index. */
data class QueueEntryIdentity(
    val mediaId: String,
    val queueEntryId: String?,
    /** Zero-based occurrence among entries with the same media and queue-entry ids. */
    val occurrence: Int,
)

/**
 * One credited artist, as YouTube Music itself states them.
 *
 * @property browseId The artist's own channel, so their page is the one that
 * opens. Null for the rare run that names an artist without linking one.
 */
data class ArtistRef(
    val name: String,
    val browseId: String? = null,
)

/**
 * A playable track: a file on the phone (B1), later a YouTube Music track too.
 *
 * [videoId] is the track's id in every source: the content URI for a local file, the video id for a YouTube track. The name stays
 * from the YouTube-first code it came from; it may become `id` before the YouTube engine arrives.
 */
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val durationText: String? = null,
    /** Browse ids lifted from the row, used by the long-press actions. */
    val artistId: String? = null,
    /**
     * Every credited artist, each with their own channel, where the row said so.
     *
     * [artistId] is the lead's and nothing else, which is why a collaboration
     * could only ever be opened at its first name. A track's byline carries one
     * navigation endpoint per artist, so the rest of them are here rather than
     * left in the response — and because a name is not an identity, this is the
     * only thing that can open the right page for the second and third credit.
     *
     * Empty on rows that state no per-artist links, which is most home cards
     * and anything read before its watch-queue entry has been looked up.
     */
    val artists: List<ArtistRef> = emptyList(),
    val albumId: String? = null,
    /** Names the album page header, which [albumId] alone can't. */
    val albumName: String? = null,
    /** A music-video upload rather than the catalogue track. */
    val isVideo: Boolean = false,
    /**
     * True for a video upload and for its manually selected catalogue match.
     * The latter remains video-origin so playback policies such as AutoMix do
     * not mistake a converted video for a normal music track.
     */
    val isVideoOrigin: Boolean = isVideo,
    /**
     * This track's identity *within one playlist*, which is not its [videoId]:
     * the same song added twice is two entries with two set-video-ids, and
     * removing one of them is only expressible in those terms. Present only on
     * rows parsed from a playlist page, which is the only place a removal can
     * be asked for from.
     */
    val setVideoId: String? = null,
    /** Which queue tier this track belongs to in the playback timeline. */
    val queueTier: QueueTier = QueueTier.CONTEXT,
    /**
     * Unique, strictly immutable queue-entry identity assigned when this track
     * enters the player's queue in QueueCoordinator. Preserved across all stream transformations
     * and persistence.
     */
    val queueEntryId: String? = null,
    /**
     * The seed title of an explicitly started radio queue. Every item in that
     * queue carries the same value, so the player can keep naming the station
     * across skips and queue edits without holding UI-only session state.
     */
    val radioName: String? = null,
    /**
     * Explicit content or file URI for local device tracks or downloaded audio.
     */
    val localUri: String? = null,
    /** A premium rendition marker recorded for the Downloads list. */
    val downloadFormat: String? = null,
    /**
     * Real filesystem path backing [localUri], when MediaStore exposes one.
     * Lets playback swap a content:// row for a raw file:// path on formats
     * that need it — see [com.fahadali.onemusic.engine.playback.toMediaItem].
     */
    val localPath: String? = null,
    /** MediaStore timestamps used only to sort device and downloaded libraries. */
    val localDateAddedSeconds: Long? = null,
    val localDateModifiedSeconds: Long? = null,
    /**
     * Track number within its album, from the file's own tags (`TRACK` in
     * MediaStore, `CD_TRACK_NUMBER` via retriever). Null when the tags don't
     * say — remote catalogue rows never carry one.
     *
     * Lets a local album list in release order instead of whatever the library
     * sort left standing, and lets its rows show the release's own numbers
     * rather than their position in that list.
     */
    val trackNumber: Int? = null,
    /**
     * What a non-YouTube source says it can serve this recording at, as one of
     * `LOSSLESS`, `HIGH` or `LOW` — null for every row that didn't come from
     * one.
     *
     * Carried on the row rather than discovered at stream time because it is
     * the only thing that distinguishes two catalogues holding the same track,
     * and the choice between them has to be made *before* either is asked for
     * a URL. Without it a lossy row and a 16-bit FLAC row look identical to the
     * picker, and a tie-break on artist spelling can pick the lossy one.
     */
    val sourceQuality: String? = null,
    /**
     * Whether a `LOSSLESS` [sourceQuality] row said it was the hi-res tier
     * (`HI_RES_LOSSLESS`, `hires-96`, `24-bit`). Display only — the resolver
     * ranks on [sourceQuality], where 16-bit and 24-bit are one tier.
     */
    val sourceHiRes: Boolean = false,
    /** Explicit-content state from the catalogue; null when that source does not say. */
    val isExplicit: Boolean? = null,
    /**
     * The page, collection, or feed section that put this track in the queue.
     *
     * This is deliberately separate from [albumName]: a song can belong to an
     * album while it was actually played from Search, History, a playlist, or
     * a recommendation shelf. Kept on every queue item so Now Playing can name
     * that origin after skips and after the playback service restores a queue.
     */
    val playbackSource: String? = null,
    /** Where tapping [playbackSource] should return in the app. */
    val playbackSourceType: PlaybackSourceType? = null,
    /** Browse id for an album, playlist, or other source page. */
    val playbackSourceId: String? = null,
    /**
     * Feedback token extracted from the watch-queue row's menu — used to remove
     * this entry from the account's listening history on YouTube Music. Null on
     * non-history rows (e.g. search results, library).
     */
    val feedbackToken: String? = null,
    /** MediaStore's row id (`_ID`) of a file on the phone: the stable id its list rows use. Null for anything else. */
    val localId: Long? = null,
    /** MediaStore's album id (`ALBUM_ID`) of a file on the phone, for the album's own cover. Not what groups an album. */
    val localAlbumId: Long? = null,
    /** The album artist tag, where the file has one (MediaStore lists it from Android 11). */
    val albumArtist: String? = null,
    /** The release year from the file's tags; null when it has none. */
    val year: Int? = null,
    val genre: String? = null,
    val composer: String? = null,
    /** The disc of a multi-disc album the file says it is on; null when it does not say. */
    val discNumber: Int? = null,
    /** The file's size in bytes, as MediaStore records it. */
    val sizeBytes: Long? = null,
) {
    /** Legacy derived property: true if and only if [queueTier] is [QueueTier.AUTOPLAY]. */
    val fromAutoplay: Boolean get() = queueTier == QueueTier.AUTOPLAY

    /** Backward-compatibility constructor for callers passing legacy [fromAutoplay]. */
    constructor(
        videoId: String,
        title: String,
        artist: String,
        thumbnailUrl: String?,
        durationText: String? = null,
        artistId: String? = null,
        artists: List<ArtistRef> = emptyList(),
        albumId: String? = null,
        albumName: String? = null,
        isVideo: Boolean = false,
        isVideoOrigin: Boolean = isVideo,
        setVideoId: String? = null,
        fromAutoplay: Boolean,
        radioName: String? = null,
        localUri: String? = null,
        downloadFormat: String? = null,
        localPath: String? = null,
        localDateAddedSeconds: Long? = null,
        localDateModifiedSeconds: Long? = null,
        trackNumber: Int? = null,
        sourceQuality: String? = null,
        isExplicit: Boolean? = null,
        playbackSource: String? = null,
        playbackSourceType: PlaybackSourceType? = null,
        playbackSourceId: String? = null,
    ) : this(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText,
        artistId = artistId,
        artists = artists,
        albumId = albumId,
        albumName = albumName,
        isVideo = isVideo,
        isVideoOrigin = isVideoOrigin,
        setVideoId = setVideoId,
        queueTier = if (fromAutoplay) QueueTier.AUTOPLAY else QueueTier.CONTEXT,
        queueEntryId = null,
        radioName = radioName,
        localUri = localUri,
        downloadFormat = downloadFormat,
        localPath = localPath,
        localDateAddedSeconds = localDateAddedSeconds,
        localDateModifiedSeconds = localDateModifiedSeconds,
        trackNumber = trackNumber,
        sourceQuality = sourceQuality,
        isExplicit = isExplicit,
        playbackSource = playbackSource,
        playbackSourceType = playbackSourceType,
        playbackSourceId = playbackSourceId,
    )
}

/**
 * Artwork at a given pixel size.
 *
 * YouTube serves every size from one URL via a `w<n>-h<n>` hint, so the size
 * an image is fetched at is the caller's to choose, and worth choosing in both
 * directions. Up: the size YouTube advertises is far short of what a
 * full-screen player draws, and the source images run to about 1400px, so
 * asking for more is free and sharper. Down: a row thumbnail left at the
 * advertised size costs an order of magnitude more bytes than the square it
 * fills — 84kB against 7.8kB, measured on the same cover.
 *
 * Video thumbnails carry no hint and are returned unchanged.
 */
fun Song.artworkAt(px: Int): String? = thumbnailUrl.artworkAt(px)

/**
 * Whether a row is the track the player is on, for the now-playing highlight.
 *
 * Title and credit, matched exactly, and nothing else. Every id a row could be
 * matched on instead is scoped to where the row came from and so lies when
 * asked across that boundary: a set-video-id names a slot in one playlist, and
 * two playlists hand the same one to unrelated tracks, which is what used to
 * light up a stranger's row while something else played. A video id is no
 * better across catalogues — the same recording arrives with a different id
 * from a local file, a download and a module source, and the highlight would
 * simply go missing.
 *
 * The cost is that name and credit are not unique: an album track and its
 * appearance on a compilation are one and the same to this, and both light up.
 * That is the trade the highlight is meant to make — it says "this is the song
 * you are hearing", not "this is the queue entry you are hearing".
 *
 * The one place that must not use this is the player's own queue, where the
 * entry, not the song, is what the row stands for — that list matches on
 * position. Any other list asks [playingRowMatcher], which tries identity
 * before this.
 */
fun Song.isSameTrackAs(other: Song?): Boolean {
    other ?: return false
    return title == other.title && artist == other.artist
}

/**
 * Which rows of one list get the now-playing highlight: the row that was
 * played, not every row that shares its name.
 *
 * [isSameTrackAs] alone lit up both a song and its music video in a search,
 * and both an addon's stereo and Atmos rows, whichever was tapped. So
 * identity is tried first, list-wide: when any row *is* the playing track —
 * same id, and the same playlist slot when the player knows it — only that
 * row lights. Only when none is does the name rule apply, for the
 * cross-catalogue case it exists for (a local file playing over a YouTube
 * album page), and then only the first row it matches.
 */
fun playingRowMatcher(rows: List<Song>, current: Song?): (Song) -> Boolean {
    current ?: return { false }
    val sameId = rows.filter { it.videoId == current.videoId }
    if (sameId.isNotEmpty()) {
        // A playlist holding the song twice: its slot says which one.
        val slot = current.setVideoId
        if (slot != null && sameId.any { it.setVideoId == slot }) {
            return { it.videoId == current.videoId && it.setVideoId == slot }
        }
        return { it.videoId == current.videoId }
    }
    val byName = rows.firstOrNull { it.isSameTrackAs(current) } ?: return { false }
    return { it == byName }
}

/**
 * [Song.durationText] in milliseconds, or 0 when the row didn't state one.
 *
 * A row's duration is a display string — YouTube sends `"3:45"`, not a
 * number — and anything that has to *reason* about the length rather than draw
 * it needs it back as a quantity. Lyrics matching is the case that forced this
 * out into the open: LRCLIB keys its exact lookup on the track's length, and
 * falls back to whichever fuzzy hit is closest to it, so a duration of zero
 * doesn't miss — it silently matches the shortest edit of the song in the
 * database and hands back timings for a different recording.
 *
 * Zero is the answer for anything that isn't a duration, including null, so a
 * caller has one thing to check rather than a nullable *and* a range.
 */
fun Song.durationMillis(): Long = durationText.durationMillis()

/** As [Song.durationMillis], for a `M:SS` or `H:MM:SS` string on its own. */
fun String?.durationMillis(): Long {
    val parts = this?.trim()?.takeIf { it.isNotEmpty() }?.split(":") ?: return 0L
    val numbers = parts.map { it.trim().toLongOrNull() ?: return 0L }
    val seconds = when (numbers.size) {
        2 -> numbers[0] * 60 + numbers[1]
        3 -> numbers[0] * 3_600 + numbers[1] * 60 + numbers[2]
        else -> return 0L
    }
    return (seconds * 1_000).coerceAtLeast(0L)
}

/**
 * A card's or a row's artwork asked at [px]: as [artworkAt], except a YouTube video still, which stays as given (some uploads have
 * no larger still, and a card's image loader cannot fall back to a smaller one).
 */
fun String?.cardArtworkAt(px: Int): String? = if (this == null || isYouTubeThumbnailHost(this)) this else artworkAt(px)

/** As [Song.artworkAt], for artwork that isn't a track's. */
fun String?.artworkAt(px: Int): String? {
    if (this == null) return null
    val sized = this.replace(SIZE_HINT, "w$px-h$px")
    return when {
        isGoogleImageHost(this) -> sized.replace(PARAM_SIZE_HINT, "=s$px")
        isYouTubeThumbnailHost(this) -> upgradeYouTubeThumbnail(sized, px)
        else -> sized
    }
}

private fun isGoogleImageHost(url: String): Boolean {
    val host = url.substringAfter("://", "")
        .ifEmpty { url.substringAfter("//", "") }
        .substringBefore('/')
        .substringBefore(':')
        .substringBefore('?')
        .lowercase()
    return host == "ggpht.com" || host.endsWith(".ggpht.com") ||
        host == "googleusercontent.com" || host.endsWith(".googleusercontent.com")
}

internal fun isYouTubeThumbnailHost(url: String): Boolean {
    val host = url.substringAfter("://", "")
        .ifEmpty { url.substringAfter("//", "") }
        .substringBefore('/')
        .substringBefore(':')
        .substringBefore('?')
        .lowercase()
    return host == "i.ytimg.com" || host.endsWith(".ytimg.com") ||
        host == "img.youtube.com" || host.endsWith(".youtube.com")
}

/** YouTube's thumbnail renditions, smallest to largest. Every video has `hqdefault`. */
private val YT_THUMB_NAME_REGEX = Regex("/(default|mqdefault|hqdefault|sddefault|hq720|maxresdefault)\\.([a-zA-Z0-9]+)")

/** The renditions an old or low-resolution upload doesn't have: each answers 404 for it. */
private val YT_UPGRADED_RENDITIONS = setOf("sddefault", "hq720", "maxresdefault")

internal fun upgradeYouTubeThumbnail(url: String, px: Int): String {
    val match = YT_THUMB_NAME_REGEX.find(url) ?: return url
    val current = match.groupValues[1]
    val target = when {
        px >= 480 -> "maxresdefault"
        px >= 240 -> "sddefault"
        // A row keeps the small copy it came with, but an upgraded URL — one
        // read back off the lock screen's artwork, say — comes back down to
        // the one every video has, rather than a list row loading a 1280px
        // cover, or nothing, where the video has no such size.
        current in YT_UPGRADED_RENDITIONS -> "hqdefault"
        else -> return url
    }
    return if (target == current) url else withRendition(url, match, target)
}

/**
 * The copy every YouTube video has, for a thumbnail [artworkAt] asked a larger
 * rendition of; null when [url] is no such thumbnail. Old and low-resolution
 * uploads have no `sddefault` or `maxresdefault` (YouTube answers 404), so
 * whatever loads one of those needs this to fall back on — and a loader that
 * can't fall back should be handed this instead.
 */
fun youTubeThumbnailFallback(url: String): String? {
    if (!isYouTubeThumbnailHost(url)) return null
    val match = YT_THUMB_NAME_REGEX.find(url) ?: return null
    if (match.groupValues[1] !in YT_UPGRADED_RENDITIONS) return null
    return withRendition(url, match, "hqdefault")
}

/**
 * [url] naming [rendition] instead. The query (`sqp=…&rs=…`) is dropped: it
 * signs the rendition it came with, and the bare path serves any of them.
 */
private fun withRendition(url: String, match: MatchResult, rendition: String): String =
    (url.substring(0, match.range.first) + "/$rendition.${match.groupValues[2]}" + url.substring(match.range.last + 1))
        .substringBefore('?')

private val SIZE_HINT = Regex("""w\d+-h\d+""")
private val PARAM_SIZE_HINT = Regex("""=s\d+""")

/**
 * Artwork for a list row — 52dp at most, so about 140px on a 3x screen.
 * Rounded up, and one value for every row in the app rather than one per
 * row height, so they share a cache entry instead of each fetching its own.
 */
const val ROW_ART_PX = 160

/** Artwork for a shelf card: 166dp wide, so a little under 450px at 3x. */
const val CARD_ART_PX = 480

/** Artwork for a page header, drawn near enough full width. */
const val HEADER_ART_PX = 720

/**
 * Artwork handed to the media session — the lock screen, the notification,
 * Android Auto. Generous because those surfaces draw it large and take one
 * copy: unlike a list row, nothing goes back for a better one later.
 */
const val NOTIFICATION_ART_PX = 544

/**
 * Artwork for the full player — the sleeve and the full-bleed banner both, and
 * the largest rung on the ladder.
 *
 * Named here rather than left as a private constant in the player because the
 * home-screen widget picks its own size off this ladder, and a size only one
 * surface asks for is a cache entry only that surface fills. A large widget and
 * an open player were fetching the same cover twice at two sizes, and either
 * fetch could fail on its own — so the two could disagree about whether the
 * track had artwork at all.
 */
const val PLAYER_ART_PX = 1200

/** Memory-cache namespace shared by the player and same-resolution widgets. */
const val PLAYER_ART_MEMORY_CACHE_KEY_EXTRA = "player_art_px"

/** A queue-level origin shown above Now Playing. */
enum class PlaybackSourceType {
    HOME,
    SEARCH,
    HISTORY,
    REPLAY,
    EXPLORE,
    BROWSE,
    SHARED_LINK,
    QUEUE,
    /** The songs on this phone (the Tracks tab). */
    LIBRARY,

    /** An album on this phone. */
    ALBUM,

    /** An artist's songs on this phone. */
    ARTIST,

    /** A folder on this phone. */
    FOLDER,

    /** One of the user's playlists. */
    PLAYLIST,

    /** The Favourites tab. */
    FAVOURITES,

    /** The songs of a genre on this phone. */
    GENRE,

    /** The songs of a composer on this phone. */
    COMPOSER,
}
