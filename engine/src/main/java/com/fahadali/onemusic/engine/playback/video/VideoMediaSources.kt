package com.fahadali.onemusic.engine.playback.video

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.playback.stream.ChunkedDataSource
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris

/**
 * The player's media sources with music videos' pictures: a queue row whose address asks for its picture ([PictureUris.withPicture])
 * plays the song's own audio, exactly as without it, merged ([MergingMediaSource]) with the video-only stream of the same track.
 * Every other row is [audio]'s alone.
 *
 * The picture is read over its own chain ([pictureSources]): ranged reads straight from the network, never through the song cache,
 * so video never takes the place of songs kept for offline, and nothing of it stays once it has been shown.
 */
@OptIn(UnstableApi::class)
class VideoMediaSources(
    private val audio: MediaSource.Factory,
    private val pictures: DataSource.Factory,
) : MediaSource.Factory {

    private var errorPolicy: LoadErrorHandlingPolicy? = null
    private var drm: DrmSessionManagerProvider? = null

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        drm = drmSessionManagerProvider
        audio.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        errorPolicy = loadErrorHandlingPolicy
        audio.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = audio.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val sound = audio.createMediaSource(mediaItem)
        val address = mediaItem.localConfiguration?.uri?.toString()
        val height = PictureUris.pictureHeightOf(address) ?: return sound
        val videoId = YouTubeUris.videoIdOf(address) ?: return sound
        val picture = ProgressiveMediaSource.Factory(pictures)
            .apply {
                errorPolicy?.let(::setLoadErrorHandlingPolicy)
                drm?.let(::setDrmSessionManagerProvider)
            }
            .createMediaSource(MediaItem.fromUri(PictureUris.picture(videoId, height)))
        // The audio first: the merged source reports its item and timeline, so the row is the song it always was.
        return MergingMediaSource(/* adjustPeriodTimeOffsets = */ false, /* clipDurations = */ false, sound, picture)
    }

    companion object {
        /** The pictures' chain: [streams] answers picture addresses, read in bounded ranges over the app's one HTTP client. */
        fun pictureSources(streams: VideoStreams): DataSource.Factory = ResolvingDataSource.Factory(
            ChunkedDataSource.Factory(OkHttpDataSource.Factory(Http.client), refused = streams::onRefused),
        ) { spec -> if (streams.handles(spec.uri)) streams.resolve(spec) else spec }
    }
}
