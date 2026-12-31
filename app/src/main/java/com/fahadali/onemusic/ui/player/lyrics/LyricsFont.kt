package com.fahadali.onemusic.ui.player.lyrics

import android.content.Context
import android.graphics.Typeface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Load the bundled variable font off the UI thread only when enabled. */
internal object LyricsFont {
    @Volatile private var cached: Typeface? = null

    suspend fun load(context: Context): Typeface? = cached ?: withContext(Dispatchers.IO) {
        Typeface.Builder(context.assets, "one_ui_sans_flex.ttf").build()?.also { cached = it }
    }
}
