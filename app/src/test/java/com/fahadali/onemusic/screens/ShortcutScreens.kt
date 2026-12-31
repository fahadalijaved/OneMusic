package com.fahadali.onemusic.screens

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Color
import androidx.core.graphics.createBitmap
import com.fahadali.onemusic.open.HomeShortcuts
import dev.oneuiproject.oneui.R as OneUiR
import java.io.File
import java.io.FileOutputStream

/** The app icon's shortcuts as a launcher shows them: the middle two thirds of each icon, in One UI's rounded shape. */
object ShortcutScreens {

    /** A made-up cover with a frame at its very edge, to see that nothing of it is cut off. */
    private fun cover(): android.graphics.Bitmap {
        val size = 300
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(0xD8, 0x5C, 0x45))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xFF, 0xD2, 0x9A) }
        canvas.drawCircle(size * 0.62f, size * 0.42f, size * 0.24f, paint)
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 14f
        canvas.drawRect(7f, 7f, size - 7f, size - 7f, paint)
        return bitmap
    }

    fun icons() {
        Screens.watchdog("home-shortcuts")
        val app = Screens.app()
        val icons = listOf(OneUiR.drawable.ic_oui_control_play, OneUiR.drawable.ic_oui_heart, OneUiR.drawable.ic_oui_recent, OneUiR.drawable.ic_oui_audio_filled)
            .map { HomeShortcuts.drawGlyph(app, it) } + cover().let { HomeShortcuts.drawCover(it, (108 * app.resources.displayMetrics.density).toInt(), Color.rgb(0xB0, 0x4A, 0x3A)) }
        val full = icons.first().width
        val shown = full * 2 / 3
        val gap = shown / 4
        val out = createBitmap(gap + (shown + gap) * icons.size, shown + gap * 2)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(0xF2, 0xF2, 0xF7))
        icons.forEachIndexed { i, icon ->
            val left = (gap + (shown + gap) * i).toFloat()
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(left, gap.toFloat(), left + shown, (gap + shown).toFloat(), shown * 0.32f, shown * 0.32f, Path.Direction.CW) })
            canvas.drawBitmap(icon, left - (full - shown) / 2f, gap - (full - shown) / 2f, null)
            canvas.restore()
        }
        val file = File("build/screens/home-shortcuts.png").apply { parentFile?.mkdirs() }
        FileOutputStream(file).use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
