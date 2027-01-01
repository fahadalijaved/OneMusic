package com.fahadali.onemusic.engine.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * The cover for the system's media controls. One UI writes the song's name in white straight on it, along its lower edge (the opened
 * card in the Now Bar), and a lyric line there has to be read at a glance: once a song's lines are shown ([SwappablePlayer.say]), its
 * cover gets darker towards that edge. It stays so for the rest of the song, or the picture would change at every pause in the singing.
 */
@OptIn(UnstableApi::class)
class ReadableCover(private val covers: BitmapLoader) : BitmapLoader by covers {

    /** The song with lines that was seen last, its cover as it is, and the one for it. */
    private var song: Any? = null
    private var plain: ListenableFuture<Bitmap>? = null
    private var shaded: ListenableFuture<Bitmap>? = null

    @Synchronized
    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        val cover = covers.loadBitmapFromMetadata(metadata) ?: return null
        val asked = listOf(metadata.title?.toString(), metadata.artworkUri)
        if (metadata.displayTitle == null && asked != song) return cover
        // The same picture again is the same object: nothing is sent to the system anew.
        shaded?.takeIf { asked == song && plain === cover }?.let { return it }
        return Futures.transform(cover, { shade(checkNotNull(it)) }, MoreExecutors.directExecutor()).also {
            song = asked
            plain = cover
            shaded = it
        }
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = covers.loadBitmap(uri)

    companion object {
        /** From the top of the square that is shown: how dark it is there, in a soft curve without an edge. The words begin at three quarters. */
        private val STOPS = floatArrayOf(0.38f, 0.44f, 0.5f, 0.56f, 0.62f, 0.68f, 0.74f, 0.8f, 0.86f)
        private val DARK = floatArrayOf(0f, 0.03f, 0.1f, 0.21f, 0.33f, 0.45f, 0.56f, 0.63f, 0.66f)

        /** A copy of [cover], darker towards the lower edge of the square that is shown of it. */
        fun shade(cover: Bitmap): Bitmap {
            val out = checkNotNull(cover.copy(Bitmap.Config.ARGB_8888, true))
            val side = minOf(out.width, out.height).toFloat()
            val top = (out.height - side) / 2f
            val colours = IntArray(DARK.size) { Color.argb((DARK[it] * 255).toInt(), 0, 0, 0) }
            val paint = Paint(Paint.DITHER_FLAG)
            paint.shader = LinearGradient(0f, top, 0f, top + side, colours, STOPS, Shader.TileMode.CLAMP)
            Canvas(out).drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
            return out
        }
    }
}
