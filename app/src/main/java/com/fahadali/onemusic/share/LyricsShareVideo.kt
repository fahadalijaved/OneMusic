package com.fahadali.onemusic.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import java.io.File
import kotlin.coroutines.resume

/**
 * The picked lines as an MP4 for a story or a chat: the card over the song's blurred, dimmed cover, each line lit by the sweep as the
 * song reaches it, with the song's own sound for those lines when it is on the phone ([ShareAudioSource]: the download, the song
 * cache, the phone's file; never the network) and silent otherwise. Timed lyrics only ([ShareTimeline]).
 *
 * The backdrop is one still picture held for the video's length; the card is a [BitmapOverlay] redrawn into ONE bitmap per frame, at
 * the song position that frame plays. 30 fps, H.264 at 10 Mbps, AAC. Output: cacheDir/share/lyrics.mp4 (over the last one).
 */
@OptIn(UnstableApi::class)
object LyricsShareVideo {

    private const val TAG = "OM/Lyrics"
    private const val FRAME_RATE = 30
    private const val VIDEO_BITRATE = 10_000_000
    private const val BACKDROP_FILE = "backdrop.png"
    private const val PROGRESS_POLL_MS = 200L

    /**
     * Makes the video for [request] in [style] (a Clear card is laid on the Cover backdrop: a video has no transparency), with
     * [audio]'s sound; [progress] hears 0..100 on the main thread. Null when it could not be made; cancelling the caller stops the
     * export.
     */
    suspend fun export(
        context: Context,
        request: LyricsShareRequest,
        style: String,
        showLogo: Boolean,
        cover: Bitmap?,
        audio: ShareAudioSource.Choice,
        progress: (Int) -> Unit,
    ): File? {
        val timeline = ShareTimeline.of(request.lines) ?: return null
        val dir = ShareFiles.dir(context).apply { mkdirs() }
        val out = File(dir, ShareFiles.VIDEO)
        val painter = withContext(Dispatchers.Default) { LyricsShareCard.overlay(request, style, showLogo, cover) }
        // H.264 wants even sides.
        val width = painter.width and 1.inv()
        val height = painter.height and 1.inv()
        val backdrop = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(dir, BACKDROP_FILE)
                val picture = CardPaint.backdrop(cover, width, height)
                file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
                picture.recycle()
                out.delete()
                file
            }.getOrNull()
        } ?: return null

        val still = EditedMediaItem.Builder(
            MediaItem.Builder()
                .setUri(Uri.fromFile(backdrop))
                .setMimeType(MimeTypes.IMAGE_PNG)
                .setImageDurationMs(timeline.durationMs)
                .build(),
        )
            .setFrameRate(FRAME_RATE)
            .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))))
            .build()
        val sequences = mutableListOf(EditedMediaItemSequence.Builder(still).build())
        if (audio is ShareAudioSource.Choice.Uri) {
            val pieces = timeline.segments.map { segment ->
                EditedMediaItem.Builder(
                    MediaItem.Builder()
                        .setUri(Uri.parse(audio.uri))
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(segment[0]).setEndPositionMs(segment[1]).build(),
                        )
                        .build(),
                ).setRemoveVideo(true).build()
            }
            sequences += EditedMediaItemSequence.Builder(pieces).build()
        }
        val overlay = CardOverlay(painter, timeline, width, height)
        val composition = Composition.Builder(sequences)
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of<androidx.media3.effect.TextureOverlay>(overlay)))))
            .build()
        val done = transform(context, composition, out, progress)
        return if (done) out else null
    }

    /** The card over every frame at the song position that frame plays: one bitmap and one canvas, redrawn in place. */
    private class CardOverlay(
        private val painter: LyricsCardPainter,
        private val timeline: ShareTimeline,
        width: Int,
        height: Int,
    ) : BitmapOverlay() {
        private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(bitmap)
        private var drawnAt = Long.MIN_VALUE

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val at = timeline.songMsAt(presentationTimeUs)
            if (at != drawnAt) {
                bitmap.eraseColor(0)
                painter.drawOn(canvas, at)
                drawnAt = at
            }
            return bitmap
        }
    }

    private suspend fun transform(context: Context, composition: Composition, out: File, progress: (Int) -> Unit): Boolean =
        withContext(Dispatchers.Main) {
            coroutineScope {
                var transformer: Transformer? = null
                val poll = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        delay(PROGRESS_POLL_MS)
                        val t = transformer ?: continue
                        if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress)
                    }
                }
                val result = suspendCancellableCoroutine { cont ->
                    val t = Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(
                            DefaultEncoderFactory.Builder(context)
                                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(VIDEO_BITRATE).build())
                                .build(),
                        )
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(true)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                Log.w(TAG, "lyrics video export failed", exportException)
                                if (cont.isActive) cont.resume(false)
                            }
                        })
                        .build()
                    transformer = t
                    t.start(composition, out.path)
                    // The sheet closed mid-export: stop encoding, on the thread it runs on.
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { t.cancel() } }
                }
                poll.cancel()
                if (result) progress(100)
                result
            }
        }
}
