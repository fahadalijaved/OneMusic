package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.net.OfflineModeException
import com.fahadali.onemusic.engine.playback.stream.unplayableIn
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Why a download stopped, as the screens word it (app strings, through this enum: the engine holds no user-facing text).
 *
 *  - [NO_SPACE]: the phone is full ("Not enough free storage").
 *  - [UNAVAILABLE]: YouTube Music has no downloadable copy of the song.
 *  - [NETWORK]: the connection failed; trying again later may work.
 *  - [STORAGE_ACCESS]: Android would not let the file be written where it goes.
 *  - [STOPPED]: the transfer was stopped before it finished (it carries on from its partial).
 *  - [UNKNOWN]: anything else.
 */
enum class DownloadFailure { NO_SPACE, UNAVAILABLE, NETWORK, STORAGE_ACCESS, STOPPED, UNKNOWN }

/** The song has no downloadable copy, and asking again will not find one. */
class DownloadUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Android refused the destination (the media store would not take the file, or the folder could not be made). */
class DownloadStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** What [error] means for the person waiting on the download. */
fun failureOf(error: Throwable): DownloadFailure = when {
    error is CancellationException -> DownloadFailure.STOPPED
    error.isOutOfSpace() -> DownloadFailure.NO_SPACE
    error.causes().any { it is DownloadStore.InsufficientSpaceException } -> DownloadFailure.NO_SPACE
    error.causes().any { it is DownloadUnavailableException } || unplayableIn(error) != null -> DownloadFailure.UNAVAILABLE
    error.causes().any { it is DownloadStorageException || it is SecurityException } -> DownloadFailure.STORAGE_ACCESS
    error.causes().any { it is OfflineModeException || it is UnknownHostException || it is SocketTimeoutException } ->
        DownloadFailure.NETWORK
    error.causes().any { it is IOException } -> DownloadFailure.NETWORK
    else -> DownloadFailure.UNKNOWN
}

/**
 * Whether [this], or anything it wraps, is the device running out of room: ENOSPC under any of the wordings the layers between the
 * write and here use for it. A full device is not a connection problem, and must not be reported as one.
 */
fun Throwable.isOutOfSpace(): Boolean = causes().any { cause ->
    val message = cause.message?.lowercase().orEmpty()
    "enospc" in message || "no space left" in message || "not enough space" in message
}

/** The storage-fault wording for [error], or null when it was not one. */
fun storageFailureMessage(error: Throwable): String? =
    if (error.isOutOfSpace()) "Not enough free storage to finish this download" else null

/** [this] and its causes, at most [MAX_DEPTH] deep (a cause chain that loops ends there). */
internal fun Throwable.causes(): Sequence<Throwable> = sequence {
    var current: Throwable? = this@causes
    var depth = 0
    while (current != null && depth++ < MAX_DEPTH) {
        yield(current)
        current = current.cause?.takeIf { it !== current }
    }
}

private const val MAX_DEPTH = 8
