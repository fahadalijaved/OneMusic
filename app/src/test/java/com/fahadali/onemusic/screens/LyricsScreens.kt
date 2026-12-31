package com.fahadali.onemusic.screens

import com.fahadali.onemusic.engine.lyrics.LyricAlignment
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.lyrics.LyricsSync
import com.fahadali.onemusic.ui.player.lyrics.LyricsContent
import com.fahadali.onemusic.ui.player.lyrics.LyricsHost

/**
 * The lyrics view's states, in a test-only host page (a frost-like gradient; dark with white text, light with near-black text) until
 * Now Playing hosts it. Made-up lines only; the song is paused at a fixed place, so the frame loop is idle and the picture holds.
 * Pictures: app/build/screens/lyrics-*.png.
 */
object LyricsScreens {

    /** Paused here: the line at 73 s is being sung, half way through its second word. */
    private const val AT_MS = 74_000L

    internal fun shoot(name: String, at: Long = AT_MS, show: (LyricsHost) -> Unit) {
        Screens.watchdog(name)
        Screens.prepare()
        // Animations on, as on a phone in use: the blur and the falloff are what is being looked at.
        animations(1f)
        val host = LyricsHost.open(dark = Screens.mode() == "dark")
        host.view.setReading(host.reading(at, playing = false))
        show(host)
        host.settleLayouts()
        host.pass(600)
        Screens.shot(host.activity, name)
        host.close()
        animations(0f)
    }

    private fun animations(scale: Float) {
        android.provider.Settings.Global.putFloat(Screens.app().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    /** Line-synced lyrics: the line being sung lit, the rest falling away and blurred below it. */
    fun synced() = shoot("lyrics-synced") { h ->
        h.view.show(LyricsContent.Lines("synced", LyricsHost.madeUpLines(count = 28, everyMs = 4_000L)))
    }

    /** Word-synced lyrics mid-sweep, with an answering vocal open under the line and a second voice in a duet lane. */
    fun word() = shoot("lyrics-word") { h ->
        val lines = LyricsHost.madeUpLines(count = 28, everyMs = 4_000L, worded = true).toMutableList()
        // The line being sung (73 s) gets an answering vocal; the next is sung by a second voice from the right.
        val current = lines[17]
        lines[17] = current.copy(background = LyricLine(73_400L, "(one by one)", words(73_400L, "(one by one)", 400L)))
        lines[18] = lines[18].copy(alignment = LyricAlignment.End)
        h.view.show(LyricsContent.Lines("word", lines))
    }

    /** Plain text: a caption, section names as pills, blank lines as small gaps, nothing in focus. */
    fun unsynced() = shoot("lyrics-unsynced") { h ->
        val text = listOf("[Verse 1]") + LyricsHost.MADE_UP.take(4) + "" + "[Chorus]" + LyricsHost.MADE_UP.drop(4).take(4) + "" +
            "[Verse 2]" + LyricsHost.MADE_UP.drop(8)
        h.view.show(LyricsContent.Lines("plain", text.map { LyricLine(0L, it) }, LyricsSync.NONE))
    }

    /** A translation under every line (made-up French), the line being sung lit in both. */
    fun translated() = shoot("lyrics-translated") { h ->
        val lines = LyricsHost.madeUpLines(count = 28, everyMs = 4_000L)
        val subs = lines.map { LyricLine(it.timeMs, MADE_UP_FRENCH[LyricsHost.MADE_UP.indexOf(it.text)]) }
        h.view.show(LyricsContent.Lines("translated", lines, subs = subs))
    }

    /** Picking lines to share: three picked (two together, one further on), the bar saying so. */
    fun pick() = shoot("lyrics-pick") { h ->
        h.view.show(LyricsContent.Lines("pick", LyricsHost.madeUpLines(count = 28, everyMs = 4_000L)))
        h.settleLayouts()
        val dark = Screens.mode() == "dark"
        h.view.setPickColors(0xFF6DA3FF.toInt(), 0xFF0B1A33.toInt(), if (dark) LyricsHost.DARK_BOTTOM else LyricsHost.LIGHT_BOTTOM)
        h.view.setPicking(true, setOf(17, 18, 20))
    }

    /** Made-up French for [LyricsHost.MADE_UP], line for line (written for these tests). */
    private val MADE_UP_FRENCH = listOf(
        "Des bateaux de papier le long du canal tranquille",
        "Les lampes s'allument une à une",
        "J'ai compté chaque fenêtre de la rue",
        "et chacune était dorée",
        "Lune lente sur le mur du port",
        "on gardait la radio basse",
        "Quelqu'un siffle un air que je connais presque",
        "Tiens la porte, la pluie entre",
        "Le matin nous trouve dans l'escalier",
        "avec la bouilloire qui chante",
        "Dis-moi où vont les trains après minuit",
        "Chaque gare dort sauf la nôtre",
    )

    fun loading() = shoot("lyrics-loading") { h -> h.view.show(LyricsContent.Loading) }

    fun notFound() = shoot("lyrics-not-found") { h -> h.view.show(LyricsContent.NotFound) }

    fun offline() = shoot("lyrics-offline") { h -> h.view.show(LyricsContent.Offline(offlineMode = true)) }

    private fun words(start: Long, text: String, each: Long): List<LyricWord> {
        var at = start
        return text.split(' ').map { w -> LyricWord(at, at + each, w).also { at += each } }
    }
}
