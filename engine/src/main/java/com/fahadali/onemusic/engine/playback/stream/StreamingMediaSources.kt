package com.fahadali.onemusic.engine.playback.stream

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.fahadali.onemusic.engine.dsd.DsdExtractorsFactory
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.download.DownloadedFiles
import com.fahadali.onemusic.engine.playback.cache.AudioCache
import com.fahadali.onemusic.engine.playback.stream.status.StreamTraffic

/**
 * The player's media sources, for files on the phone and YouTube tracks alike. From the top, a read goes:
 *
 *  0. to the song's download, when it has one ([DownloadedDataSource]): nothing below is asked;
 *  1. through the song cache ([AudioCache.playbackFactory]), which answers what it holds and passes files on the phone by;
 *  2. to Media3's default sources, which read `file://` and `content://` themselves and hand anything else on;
 *  3. to the resolving source, which asks the [StreamSource] for an `onemusic-src://` address's real stream;
 *  4. to ranged reads ([ChunkedDataSource]) over the app's one OkHttp client.
 *
 * The cache sits above the resolver on purpose: a track held in full never asks for a stream, so it plays with no connection at all.
 * No user agent is set on the HTTP factory: the right one depends on which client minted the URL, and the resolver puts it on each
 * request (a factory agent would be appended to it, and the request would carry two).
 */
@OptIn(UnstableApi::class)
object StreamingMediaSources {

    /** The media source factory the decks are built with. */
    fun factory(
        context: Context,
        sources: List<StreamSource>,
        cache: AudioCache?,
        traffic: StreamTraffic? = null,
        downloads: DownloadedFiles? = null,
    ): MediaSource.Factory =
        DefaultMediaSourceFactory(dataSources(context, sources, cache, traffic, downloads), DsdExtractorsFactory(RawFileExtractors()))
            .setLoadErrorHandlingPolicy(PermanentAwareLoadErrorPolicy())

    /**
     * The data source chain described above. With [traffic], every network read is counted against its track (the resolved request
     * carries a [StreamTraffic.Tag]) and every ask for a track's stream is timed.
     */
    fun dataSources(
        context: Context,
        sources: List<StreamSource>,
        cache: AudioCache?,
        traffic: StreamTraffic? = null,
        downloads: DownloadedFiles? = null,
    ): DataSource.Factory {
        val http = OkHttpDataSource.Factory(Http.client)
        if (traffic != null) http.setTransferListener(traffic)
        val resolving = ResolvingDataSource.Factory(ChunkedDataSource.Factory(http)) { spec ->
            val source = sources.firstOrNull { it.handles(spec.uri) } ?: return@Factory spec
            val id = YouTubeUris.videoIdOf(spec.uri)
            if (id != null) traffic?.resolveStarted(id)
            var served: String? = null
            try {
                val resolved = source.resolve(spec)
                if (id == null) return@Factory resolved
                // The one seam where the track and its real stream are both in hand.
                served = resolved.uri.toString()
                StreamContainer.served(id, served)
                cache?.recordServed(spec, served)
                if (traffic == null) resolved else resolved.buildUpon().setCustomData(StreamTraffic.Tag(id)).build()
            } finally {
                if (id != null) traffic?.resolveFinished(id, served)
            }
        }
        val local = DefaultDataSource.Factory(context, resolving)
        val cached = cache?.playbackFactory(local) ?: local
        return if (downloads == null) cached else DownloadedDataSource.Factory(context, downloads, cached)
    }
}

/**
 * Media3's default retry policy, except that a load failing on [UnplayableException] is not retried: the resolver has already
 * established that the answer cannot change. A shaped response or a dropped connection is still worth another go.
 */
@OptIn(UnstableApi::class)
class PermanentAwareLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (isUnplayable(loadErrorInfo.exception)) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

/** Whether [error], or anything it wraps, is an [UnplayableException] (Media3 and the coroutines both wrap; never deeper than 8). */
fun isUnplayable(error: Throwable?): Boolean = unplayableIn(error) != null

/** The [UnplayableException] in [error]'s cause chain, if there is one. */
fun unplayableIn(error: Throwable?): UnplayableException? {
    var cause = error
    var depth = 0
    while (cause != null && depth++ < CAUSE_DEPTH) {
        if (cause is UnplayableException) return cause
        cause = cause.cause?.takeIf { it !== cause }
    }
    return null
}

private const val CAUSE_DEPTH = 8
