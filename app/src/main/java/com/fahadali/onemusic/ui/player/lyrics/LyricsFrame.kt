package com.fahadali.onemusic.ui.player.lyrics

import android.content.res.Resources
import android.graphics.RenderEffect
import android.os.Build
import android.util.TypedValue

/**
 * What every row of one lyrics list draws from on the current frame: where the song is, which line is being sung and which the list
 * is heading for, whether it is being browsed, and the shared painter and blurs. Plain fields, written once per frame by [LyricsView]
 * and read by the rows, so a frame creates nothing.
 */
class LyricsFrame(resources: Resources) {
    private val density = resources.displayMetrics.density

    /** Where the lyrics are drawn (song ms, offset applied). */
    var positionMs = 0L

    /** The last line started ([LyricFocus.latestAt]); -1 before the first. */
    var latest = -1

    /** The line the list anchors on and the brightness falls away from ([LyricFocus.firstActive]); -1 before the first. */
    var scrollLine = -1

    /** The line the list is heading for (a beat ahead of [scrollLine]). */
    var focusLine = -1

    /** The lines have times (false: plain text to read, nothing in focus). */
    var synced = true

    /** Scrolled by hand: the stack is one brightness, nothing blurred, nothing followed. */
    var browsing = false

    /** Animations are off (Reduce motion): no blur, no scale, no stagger, no swell; the sweep steps a word at a time. */
    var reduceMotion = false

    var currentWordOnly = false

    /** The blur falloff is wanted (Settings > Lyrics) and possible (Android 12+). */
    var blurOn = false

    /** The words being sung glow (Settings > Lyrics, Android 12+), in [glowColor]. */
    var glowOn = false
    var glowColor = 0xFFFFFFFF.toInt()

    /** Draws the glow's letters: [painter]'s colour is the lines' own. */
    val glowPainter = SweepPainter()

    /** A wide pane: the line is held in the middle, with the wide falloff. */
    var wide = false

    var focus: LyricFocus = LyricFocus(emptyList())

    /** How far open the lines under the lyrics (translation, pronunciation) are, 0..1. */
    var subOpen = 0f

    /** Picking lines to share: follow stops, each line shows a check, picked ones are lit. */
    var picking = false

    /** How far into the picking look the rows are (0..1): the step back from the far edge and the checks. */
    var pickAmount = 0f

    /** The lines picked (indices), read while [picking]. */
    var picks: Set<Int> = emptySet()

    /** A picked line's check: its fill and its tick (the page's accent and the colour on it). */
    var checkFill = 0xFFFFFFFF.toInt()
    var checkTick = 0xFF000000.toInt()

    fun isPicked(index: Int): Boolean = picking && index in picks

    /** The lines' text colour (white on a dark frost, near-black on a light one). */
    var color = 0xFFFFFFFF.toInt()

    val painter = SweepPainter()

    val featherPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, LyricsMotion.WIPE_FEATHER_DP, resources.displayMetrics)
    val backingRisePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, LyricsMotion.BACKING_RISE_DP, resources.displayMetrics)

    /** Made on Android 12+ only, where lines are blurred. */
    val blurs: LyricsBlurTable<RenderEffect>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LyricsBlurTable.renderEffects() else null

    fun isActive(index: Int): Boolean = synced && focus.isActive(index, positionMs, latest)

    /** Line [index]'s target brightness. */
    fun alphaOf(index: Int): Float {
        // The colour says which lines are picked (lit or unsung); every line stays readable.
        if (picking) return 1f
        if (!synced) return LyricsMotion.UNSYNCED_ALPHA
        if (isActive(index)) return 1f
        if (browsing) return LyricsMotion.BROWSING_ALPHA
        val falloff = if (wide) LyricsMotion.FALLOFF_ALPHA_WIDE else LyricsMotion.FALLOFF_ALPHA_PHONE
        return falloff[stepOf(index, falloff.size)]
    }

    /** Line [index]'s target scale. */
    fun scaleOf(index: Int): Float =
        if (!synced || picking || reduceMotion || isActive(index)) 1f else LyricsMotion.INACTIVE_SCALE

    /** Line [index]'s target blur radius (px). */
    fun blurOf(index: Int): Float {
        if (!synced || picking || !blurOn || reduceMotion || browsing || isActive(index)) return 0f
        val blur = LyricsMotion.FALLOFF_BLUR_DP
        return blur[stepOf(index, blur.size)] * density
    }

    /** How far line [index] is from the line being sung, kept within a table of [size]. */
    private fun stepOf(index: Int, size: Int): Int {
        val distance = if (scrollLine < 0) 0 else kotlin.math.abs(index - scrollLine)
        return if (distance >= size) size - 1 else distance
    }

    /** Whether line [index] has been left behind (sung): its words are all lit. */
    fun isSung(index: Int): Boolean = scrollLine >= 0 && index < scrollLine
}
