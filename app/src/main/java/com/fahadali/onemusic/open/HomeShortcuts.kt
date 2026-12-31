package com.fahadali.onemusic.open

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.list.SmartList
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.widget.WidgetArt
import dev.oneuiproject.oneui.R as OneUiR

/**
 * The app's shortcuts on the home screen: the ones its icon shows when it is held (Play, Favourites, Recently added), and one for a
 * playlist, album, artist or folder, put there from its More options.
 */
object HomeShortcuts {

    /** The icon's own shortcuts, in the language the app is in now. Reads and draws: off the main thread. */
    fun publish(context: Context) {
        val app = context.applicationContext
        val shortcuts = listOf(
            ShortcutInfoCompat.Builder(app, "play")
                .setShortLabel(app.getString(R.string.action_play_all_short))
                .setIcon(glyph(app, OneUiR.drawable.ic_oui_control_play))
                .setIntent(OpenMusicActivity.play(app)),
            ShortcutInfoCompat.Builder(app, "favourites")
                .setShortLabel(app.getString(R.string.tab_favorites))
                .setIcon(glyph(app, OneUiR.drawable.ic_oui_heart))
                .setIntent(main(app).putExtra(MainActivity.EXTRA_TAB, MainTab.FAVORITES.id)),
            ShortcutInfoCompat.Builder(app, "recently_added")
                .setShortLabel(app.getString(R.string.smart_recently_added))
                .setIcon(glyph(app, OneUiR.drawable.ic_oui_recent))
                .setIntent(page(app, SmartList.RECENTLY_ADDED.key)),
        )
        // Refused while the launcher limits how often shortcuts change: the ones there stay until the next start.
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(app, shortcuts.mapIndexed { i, it -> it.setRank(i).build() }) }
    }

    /** Whether the launcher takes shortcuts from apps. */
    fun canPin(context: Context): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /**
     * Asks the launcher to put [title] on the home screen (it shows its own confirmation). [key] is the page it opens, as
     * [DetailFragment] takes it; [cover] its picture, OneMusic's note without one.
     */
    suspend fun pin(context: Context, key: String, title: String, cover: String?, @DrawableRes fallback: Int = OneUiR.drawable.ic_oui_audio_filled): Boolean {
        val app = context.applicationContext
        val size = iconSize(app)
        val art = WidgetArt.load(app, cover, size, size)
        val icon = art?.let { IconCompat.createWithAdaptiveBitmap(drawCover(it.bitmap, size, it.colour ?: Color.DKGRAY)) } ?: glyph(app, fallback)
        val shortcut = ShortcutInfoCompat.Builder(app, "page:$key")
            .setShortLabel(title.ifBlank { app.getString(R.string.app_name) })
            .setIcon(icon)
            .setIntent(page(app, key))
            .build()
        return runCatching { ShortcutManagerCompat.requestPinShortcut(app, shortcut, null) }.getOrDefault(false)
    }

    private fun main(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** The page [key] over the main screen, so Back from it stays in the app. */
    private fun page(context: Context, key: String): Intent =
        DetailFragment.page(key).intent(context, alone = true).setAction(Intent.ACTION_VIEW)

    /** [res] in white on the app icon's blue. */
    internal fun glyph(context: Context, @DrawableRes res: Int): IconCompat = IconCompat.createWithAdaptiveBitmap(drawGlyph(context, res))

    internal fun drawGlyph(context: Context, @DrawableRes res: Int): Bitmap {
        val size = iconSize(context)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        canvas.drawColor(context.getColor(R.color.shortcut_background))
        AppCompatResources.getDrawable(context, res)?.mutate()?.apply {
            setTint(Color.WHITE)
            val side = (size * GLYPH).toInt()
            val at = (size - side) / 2
            setBounds(at, at, at + side, at + side)
            draw(canvas)
        }
        return bitmap
    }

    /** [cover] whole inside what the launcher shows, over its own colour [behind] (seen only when the launcher moves the icon's layers). */
    internal fun drawCover(cover: Bitmap, size: Int, behind: Int): Bitmap {
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        canvas.drawColor(behind or (0xFF shl 24))
        val edge = size / 6
        canvas.drawBitmap(cover, null, Rect(edge, edge, size - edge, size - edge), Paint(Paint.FILTER_BITMAP_FLAG))
        return bitmap
    }

    /** An adaptive icon's full canvas (108dp); the launcher shows its middle two thirds. */
    private fun iconSize(context: Context): Int = (108 * context.resources.displayMetrics.density).toInt()

    /** The glyph's side against the canvas: about half of what the launcher shows. */
    private const val GLYPH = 0.34f
}
