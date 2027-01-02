package com.fahadali.onemusic.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/** Songs and covers the widget tests draw. */
object WidgetSamples {

    val playing = NowPlaying(
        mediaId = "yt:abc",
        title = "Golden Hour Drive",
        artist = "The Late Lights",
        artworkUrl = "https://example.invalid/cover.jpg",
        playing = true,
        hasNext = true,
        liked = true,
        canLike = true,
        positionMs = 75_000L,
        durationMs = 210_000L,
        upNext = listOf(
            NowPlaying.Line("Night Swim", "Harbour Echo", "https://example.invalid/next-1.jpg"),
            NowPlaying.Line("Paper Planes", "Sora Field", "https://example.invalid/next-2.jpg"),
            NowPlaying.Line("A Much Longer Name Than Any Row Has Room For", "Marrow & Moss", "https://example.invalid/next-3.jpg"),
            NowPlaying.Line("Low Tide", "Marlow Fen", "https://example.invalid/next-4.jpg"),
            NowPlaying.Line("Marigold", "Ada Ferreira"),
            NowPlaying.Line("Exit 21", "Northern Lines", "https://example.invalid/next-6.jpg"),
        ),
    )

    val paused = playing.copy(playing = false, liked = false)

    /** A cover: a warm diagonal gradient with a pale sun, opaque like a real one. */
    fun cover(size: Int = 400, from: Int = 0xFFE8743B.toInt(), to: Int = 0xFF6A2C91.toInt()): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRect(
            0f, 0f, size.toFloat(), size.toFloat(),
            Paint().apply { shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), from, to, Shader.TileMode.CLAMP) },
        )
        c.drawCircle(size * 0.62f, size * 0.38f, size * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFE1A8.toInt() })
        bmp.setHasAlpha(false)
        return bmp
    }

    /** [cover] as the widgets get it for [box]. */
    fun art(box: MusicWidgets.Cover, source: Bitmap = cover()): WidgetArt.Art =
        WidgetArt.fromBitmap(source, box.widthPx, box.heightPx, box.corner, box.strip)
}
