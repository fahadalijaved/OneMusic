package com.fahadali.onemusic.share

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.model.Song

/** A made-up song and lines for the share tests and pictures (written for them, not from any song). */
object ShareFakes {
    val song = Song(videoId = "madeup00001", title = "Paper Boats", artist = "The Quiet Canal", thumbnailUrl = null)

    val lines = listOf(
        LyricLine(70_000L, "Paper boats along the quiet canal"),
        LyricLine(73_000L, "The lamps come on one by one"),
        LyricLine(77_000L, "I counted every window on the street"),
        LyricLine(81_000L, "and every one was gold"),
        LyricLine(85_000L, "Slow moon over the harbour wall"),
    )

    val subs = listOf(
        LyricLine(70_000L, "Des bateaux de papier le long du canal tranquille"),
        LyricLine(73_000L, "Les lampes s'allument une à une"),
        LyricLine(77_000L, "J'ai compté chaque fenêtre de la rue"),
        LyricLine(81_000L, "et chacune était dorée"),
        LyricLine(85_000L, "Lune lente sur le mur du port"),
    )

    /** Lines 0, 1 and 3 picked (a gap between them), with translations when [translated]. */
    fun request(translated: Boolean = false, synced: Boolean = true): LyricsShareRequest {
        val picker = LyricsPicker()
        picker.begin()
        listOf(0, 1, 3).forEach { picker.toggle(lines, it) }
        return requireNotNull(picker.request(song, null, lines, if (translated) subs else null, synced))
    }

    /** A cover-like picture: a warm diagonal wash. */
    fun cover(size: Int = 512): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
        Canvas(b).drawPaint(Paint().apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), 0xFFE07A3F.toInt(), 0xFF3B2E8C.toInt(), Shader.TileMode.CLAMP)
        })
    }
}
