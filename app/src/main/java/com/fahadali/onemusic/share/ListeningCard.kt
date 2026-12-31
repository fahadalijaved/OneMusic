package com.fahadali.onemusic.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.stats.Heard
import com.fahadali.onemusic.engine.stats.ListeningSummary
import com.fahadali.onemusic.ui.listening.ListeningText
import java.time.LocalDate

/**
 * Your listening as one picture for a story (1080 x 1920): the period and how long, the top song's cover, then the top songs and the
 * top artists, on that cover blurred and dimmed. Drawn on a software canvas, alike on every Android version.
 */
object ListeningCard {
    private const val WIDTH = 1080
    private const val HEIGHT = 1920
    private const val SIDE = 96f
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SOFT = 0xB3FFFFFF.toInt()
    private const val COVER = 420f
    private const val TOP = 5

    suspend fun draw(context: Context, summary: ListeningSummary, words: ListeningText, today: LocalDate): Bitmap {
        val covers = summary.songs.take(TOP).map { CardPaint.loadCover(context, it.art) }
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        CardPaint.drawBackdrop(canvas, covers.firstOrNull(), WIDTH, HEIGHT, dim = 0.42f)

        canvas.drawText(context.getString(R.string.listening_card_title, words.name(summary, today)), SIDE, 250f, CardPaint.text(46f, SOFT, 500))
        val total = CardPaint.text(120f, WHITE, 700)
        canvas.drawText(words.length(summary.totalMs), SIDE, 380f, total)

        CardPaint.drawArtwork(canvas, covers.firstOrNull(), SIDE, 460f, COVER, 40f)
        summary.songs.firstOrNull()?.let { first ->
            val x = SIDE + COVER + 48f
            val room = WIDTH - SIDE - x
            canvas.drawText(context.getString(R.string.listening_card_top), x, 650f, CardPaint.text(36f, SOFT, 500))
            val name = CardPaint.text(56f, WHITE, 700)
            canvas.drawText(CardPaint.ellipsised(first.name, name, room), x, 726f, name)
            val by = CardPaint.text(40f, SOFT, 400)
            canvas.drawText(CardPaint.ellipsised(first.line, by, room), x, 784f, by)
            canvas.drawText(words.plays(first.plays), x, 842f, by)
        }

        val column = (WIDTH - 2 * SIDE - 48f) / 2
        list(canvas, context.getString(R.string.listening_top_songs), summary.songs.take(TOP), SIDE, column) { it.line }
        list(canvas, context.getString(R.string.listening_top_artists), summary.artists.take(TOP), SIDE + column + 48f, column) { words.length(it.ms) }

        val height = 52f
        val mark = CardPaint.drawMark(canvas, SIDE, 1760f, height, WHITE)
        canvas.drawText(context.getString(R.string.app_name), SIDE + mark + 22f, 1754f, CardPaint.text(44f, WHITE, 700))
        return out
    }

    private inline fun list(canvas: Canvas, title: String, heard: List<Heard>, x: Float, width: Float, line: (Heard) -> String) {
        if (heard.isEmpty()) return
        canvas.drawText(title, x, 1010f, CardPaint.text(36f, SOFT, 500))
        val number = CardPaint.text(44f, SOFT, 700)
        val name = CardPaint.text(42f, WHITE, 600)
        val under = CardPaint.text(32f, SOFT, 400)
        heard.forEachIndexed { i, one ->
            val y = 1090f + i * 116f
            canvas.drawText((i + 1).toString(), x, y, number)
            canvas.drawText(CardPaint.ellipsised(one.name, name, width - 52f), x + 52f, y, name)
            canvas.drawText(CardPaint.ellipsised(line(one), under, width - 52f), x + 52f, y + 42f, under)
        }
    }
}
