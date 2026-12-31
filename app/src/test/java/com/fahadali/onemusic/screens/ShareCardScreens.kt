package com.fahadali.onemusic.screens

import android.graphics.Bitmap
import com.fahadali.onemusic.engine.settings.LyricsCardStyles
import com.fahadali.onemusic.share.LyricsShareCard
import com.fahadali.onemusic.share.ShareFakes
import java.io.File

/**
 * The lyrics cards themselves, as the share sheet sends them (the bitmap, not a screenshot): Cover, Story and Clear, each with made-up
 * lines and their made-up translation, the second line part way through its sweep. Pictures: app/build/screens/share-card-*.png.
 */
object ShareCardScreens {

    private fun save(name: String, style: String) {
        Screens.watchdog(name)
        Screens.prepare()
        val painter = LyricsShareCard.painter(ShareFakes.request(translated = true), style, showLogo = true, cover = ShareFakes.cover())
        val bitmap = painter.render(null)
        File(Screens.out).mkdirs()
        val file = File(Screens.out, "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENS: wrote ${file.path} ${bitmap.width}x${bitmap.height}")
    }

    fun cover() = save("share-card-cover", LyricsCardStyles.COVER)

    fun story() = save("share-card-story", LyricsCardStyles.STORY)

    fun clear() = save("share-card-clear", LyricsCardStyles.CLEAR)
}
