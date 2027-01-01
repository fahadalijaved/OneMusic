package com.fahadali.onemusic.widget

import android.annotation.SuppressLint
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.fahadali.onemusic.ui.player.now.ArtworkTint

/**
 * The home screen's wallpaper, as far as a phone tells every app: what the widgets' text stands on through the card.
 *
 * One UI says for its own home screen whether the wallpaper needs dark words ([DARK_WORDS]); its wallpaper's colours it may keep to
 * itself, so that Android's question has no answer. Other phones tell the colours.
 */
object WidgetWallpaper {

    /** The colour most of it has, or, where only that is known, one as dark or as light as it is; null: nothing is known of it. */
    fun colour(context: Context): Int? = pair(context)?.first

    /** Its main colour and the one beside it, for a stand-in (the settings page). */
    @SuppressLint("NewApi") // [colours] has none before Android 8.1.
    fun pair(context: Context): Pair<Int, Int>? {
        val told = colours(context)?.let { it.primaryColor.toArgb() to (it.secondaryColor ?: it.primaryColor).toArgb() }
        val light = needsDarkWords(context) ?: return told
        // Its colours too, unless they say otherwise: the home screen goes by One UI's word.
        return told?.takeIf { (ArtworkTint.luminance(it.first) >= MIDDLE) == light } ?: if (light) LIGHT else DARK
    }

    /** One UI's word on it; null: another phone. Dark ones in one place are enough: the other keeps to white for longer. */
    private fun needsDarkWords(context: Context): Boolean? {
        val words = DARK_WORDS.map { runCatching { Settings.System.getInt(context.contentResolver, it, -1) }.getOrDefault(-1) }
        return if (1 in words) true else if (0 in words) false else null
    }

    private fun colours(context: Context): WallpaperColors? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
        return runCatching { WallpaperManager.getInstance(context.applicationContext).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
    }

    /** Calls [changed] when the wallpaper does, until the returned call. */
    fun watch(context: Context, changed: () -> Unit): () -> Unit {
        val app = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        val word = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = changed()
        }
        for (name in DARK_WORDS) runCatching { app.contentResolver.registerContentObserver(Settings.System.getUriFor(name), false, word) }
        val unwatch = { runCatching { app.contentResolver.unregisterContentObserver(word) }; Unit }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return unwatch
        val manager = WallpaperManager.getInstance(app)
        val listener = WallpaperManager.OnColorsChangedListener { _, which -> if (which and WallpaperManager.FLAG_SYSTEM != 0) changed() }
        runCatching { manager.addOnColorsChangedListener(listener, handler) }
        return {
            unwatch()
            runCatching { manager.removeOnColorsChangedListener(listener) }
        }
    }

    /**
     * One UI's, for the screen in use: 1 where it is dark on the home screen's wallpaper, 0 where it is white. The icons' names, which have
     * a shadow and stay white on a medium wallpaper; the status bar, which on a foldable's inner screen does too; and the navigation bar,
     * dark on it by then.
     */
    internal val DARK_WORDS = listOf("need_dark_font", "need_dark_statusbar", "need_dark_navigationbar")

    /** Between a dark and a light wallpaper (relative luminance), as the widgets' ink has it. */
    private const val MIDDLE = 0.3f

    /** A wallpaper only known to be dark, or light. */
    private val DARK = 0xFF2B2B30.toInt() to 0xFF45454D.toInt()
    private val LIGHT = 0xFFE4E4EA.toInt() to 0xFFD0D0D8.toInt()
}
