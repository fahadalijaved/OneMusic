package com.fahadali.onemusic.ui.player.lyrics

import android.annotation.SuppressLint
import android.content.res.Resources
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.TypedValue
import com.fahadali.onemusic.engine.lyrics.LyricAlignment
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.isSectionHeader
import com.fahadali.onemusic.engine.settings.LyricsSizes
import com.fahadali.onemusic.ui.common.OneUiFont
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** How the lines are set: synced lyrics large and heavy, plain text a little smaller. All sizes in px. */
data class LyricsStyle(
    val synced: Boolean,
    val textSizePx: Float,
    val lineHeightPx: Float,
    val weight: Int,
    val trackingEm: Float,
    val backingSizePx: Float,
    val backingLineHeightPx: Float,
    /** The text's inset from the list's sides. */
    val gutterPx: Int,
    /** The lane kept clear on the far side of a duet line. */
    val lanePx: Int,
    /** Room above and below each line. */
    val rowPadPx: Int,
    val subSizePx: Float = 0f,
    val subLineHeightPx: Float = 0f,
    /** How far a sub line is tucked up under its line. */
    val subTuckPx: Float = 0f,
    val face: Typeface? = null,
) {
    companion object {
        fun of(resources: Resources, synced: Boolean, gutterPx: Int, lighter: Boolean = false, size: String = LyricsSizes.MEDIUM): LyricsStyle {
            val dm = resources.displayMetrics
            val scale = LyricsSizes.scale(size)
            fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v * scale, dm)
            fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm)
            return LyricsStyle(
                synced = synced,
                textSizePx = sp(if (synced) LyricsMotion.SYNCED_SIZE_SP else LyricsMotion.UNSYNCED_SIZE_SP),
                lineHeightPx = sp(if (synced) LyricsMotion.SYNCED_LINE_HEIGHT_SP else LyricsMotion.UNSYNCED_LINE_HEIGHT_SP),
                weight = when {
                    !synced -> LyricsMotion.UNSYNCED_WEIGHT
                    lighter -> LyricsMotion.LIGHTER_SYNCED_WEIGHT
                    else -> LyricsMotion.SYNCED_WEIGHT
                },
                trackingEm = if (synced) LyricsMotion.SYNCED_TRACKING_EM else 0f,
                backingSizePx = sp(LyricsMotion.BACKING_SIZE_SP),
                backingLineHeightPx = sp(LyricsMotion.BACKING_LINE_HEIGHT_SP),
                gutterPx = gutterPx,
                lanePx = dp(LyricsMotion.DUET_LANE_DP).roundToInt(),
                rowPadPx = dp(LyricsMotion.ROW_PAD_DP).roundToInt(),
                subSizePx = sp(LyricsMotion.SUB_SIZE_SP),
                subLineHeightPx = sp(LyricsMotion.SUB_LINE_HEIGHT_SP),
                subTuckPx = dp(LyricsMotion.SUB_TUCK_DP),
            )
        }
    }
}

/** One line set for drawing: its StaticLayouts (the lead and the answering vocal), where they sit in the row, and their sweep data. */
class LineLayout(
    val line: LyricLine,
    val main: StaticLayout,
    val mainGeometry: SweepGeometry,
    val mainTiming: LineTiming,
    val backing: StaticLayout?,
    val backingGeometry: SweepGeometry?,
    val backingTiming: LineTiming?,
    /** The layouts' left edge in the row. */
    val textLeft: Float,
    val mainTop: Float,
    val backingTop: Float,
    /** The edge the line is written from (and scales about): the right one for an end-aligned voice. */
    val alignRight: Boolean,
    /** The x the row scales about. */
    val pivotX: Float,
    /** The row's height with no sub line open. */
    val height: Int,
    /** The translation or pronunciation under the line (null: none, or the same words), its sweep data and where it sits. */
    val sub: StaticLayout? = null,
    val subGeometry: SweepGeometry? = null,
    val subTiming: LineTiming? = null,
    val subTop: Float = 0f,
    /** The room the sub line adds to the row once fully open (px). */
    val subRoom: Int = 0,
) {
    /** Some of it is in letters that overlap where they join ([SweepGeometry.joined]). */
    val joined: Boolean = mainGeometry.joined || backingGeometry?.joined == true || subGeometry?.joined == true

    /** The row's height with the sub lines [open] (0..1). */
    fun heightAt(open: Float): Int = if (sub == null || open <= 0f) height else height + (subRoom * open).roundToInt()
}

/**
 * Every line's StaticLayouts for one list, built on a worker (never the main thread) for a (lines, width, style) and swapped in on
 * the main thread whole. A width change (folding, rotating) builds again in the background and keeps drawing the old layouts until
 * the new ones are in; a song's rows never measure text when they are bound.
 */
class LyricsLayouts(private val scope: CoroutineScope, var worker: CoroutineDispatcher) {

    private var lines: List<LyricLine> = emptyList()
    private var subs: List<LyricLine>? = null
    private var builtSubs: List<LyricLine>? = null
    private var built: Array<LineLayout?> = emptyArray()
    private var builtWidth = 0
    private var builtStyle: LyricsStyle? = null
    private var wantedWidth = 0
    private var wantedStyle: LyricsStyle? = null
    private var job: Job? = null

    /** Called on the main thread when a build has been swapped in. */
    var onReady: (() -> Unit)? = null

    /** How many builds ran (tests). */
    var builds = 0
        private set

    /** The thread the last build ran on (tests). */
    @Volatile
    var lastBuildThread: Thread? = null
        private set

    /** Whether layouts for the current lines are in (possibly for an older width). */
    val ready: Boolean get() = built.size == lines.size && lines.isNotEmpty() && builtStyle != null

    /** The current lines' layouts are for this width and style. */
    val current: Boolean get() = ready && builtWidth == wantedWidth && builtStyle == wantedStyle && builtSubs === subs

    /** The sub lines the layouts in use were built with (null: none). */
    val shownSubs: List<LyricLine>? get() = builtSubs

    /** The sub lines asked for. */
    val wantedSubs: List<LyricLine>? get() = subs

    val size: Int get() = lines.size

    fun lineAt(index: Int): LyricLine = lines[index]

    /** Line [index]'s layout, null for a gap, a section header, or before the first build is in. */
    fun at(index: Int): LineLayout? = if (index in built.indices) built[index] else null

    /** New lines: the old layouts are dropped at once (they were for other words). */
    fun setLines(lines: List<LyricLine>) {
        if (lines === this.lines) return
        job?.cancel()
        this.lines = lines
        subs = null
        builtSubs = null
        built = emptyArray()
        builtStyle = null
        builtWidth = 0
        rebuild()
    }

    /**
     * The lines drawn under the lyrics (index for index; null: none): built in the background with them, the layouts in use kept
     * meanwhile.
     */
    fun setSubs(subs: List<LyricLine>?) {
        if (subs === this.subs) return
        this.subs = subs?.takeIf { it.size == lines.size }
        rebuild()
    }

    /** The list's width or style: built again in the background when either changed. */
    fun request(width: Int, style: LyricsStyle) {
        if (width == wantedWidth && style == wantedStyle) return
        wantedWidth = width
        wantedStyle = style
        rebuild()
    }

    /** Builds again if the last build was cancelled (the view left the window before it was in). */
    fun retry() = rebuild()

    private fun rebuild() {
        val style = wantedStyle ?: return
        val width = wantedWidth
        val lines = lines
        val subs = subs
        if (width <= 0 || lines.isEmpty()) return
        if (ready && builtWidth == width && builtStyle == style && builtSubs === subs) return
        job?.cancel()
        job = scope.launch {
            val result = withContext(worker) {
                lastBuildThread = Thread.currentThread()
                build(lines, width, style, subs)
            }
            if (lines !== this@LyricsLayouts.lines || subs !== this@LyricsLayouts.subs) return@launch
            built = result
            builtWidth = width
            builtStyle = style
            builtSubs = subs
            builds++
            onReady?.invoke()
        }
    }

    companion object {

        /** Sets every line of [lines] for a list [width] px wide. Pure CPU work; runs on a worker. */
        fun build(lines: List<LyricLine>, width: Int, style: LyricsStyle, subs: List<LyricLine>? = null): Array<LineLayout?> {
            fun paint(sizePx: Float, weight: Int, tracking: Float) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                textSize = sizePx
                letterSpacing = tracking
                val face = style.face
                if (face != null) {
                    typeface = face
                    setFontVariationSettings("'wght' $weight")
                } else {
                    typeface = OneUiFont.of(weight)
                }
            }
            val main = paint(style.textSizePx, style.weight, style.trackingEm)
            val backing = paint(style.backingSizePx, style.weight, style.trackingEm)
            val subPaint = paint(style.subSizePx.takeIf { it > 0f } ?: style.backingSizePx, LyricsMotion.SUB_WEIGHT, 0f)
            val duet = lines.any { it.alignment == LyricAlignment.End }
            val content = (width - 2 * style.gutterPx).coerceAtLeast(1)
            val textWidth = if (duet) (content - style.lanePx).coerceAtLeast(1) else content
            return Array(lines.size) { index ->
                val line = lines[index]
                if (line.isGap || (!style.synced && isSectionHeader(line.text))) return@Array null
                val alignEnd = duet && line.alignment == LyricAlignment.End
                val left = style.gutterPx + if (alignEnd) style.lanePx else 0
                val mainRight = if (duet) alignEnd else isRtl(line.text)
                val mainLayout = layout(line.text, main, textWidth, style.lineHeightPx, mainRight)
                val back = line.background?.let { withoutBrackets(it) }?.takeIf { it.text.isNotBlank() }
                val backingLayout = back?.let { layout(it.text, backing, textWidth, style.backingLineHeightPx, if (duet) alignEnd else isRtl(it.text)) }
                val mainTop = style.rowPadPx.toFloat()
                val backingTop = mainTop + mainLayout.height
                val height = style.rowPadPx * 2 + mainLayout.height + (backingLayout?.height ?: 0)
                val alignRight = if (duet) alignEnd else mainRight
                // A line handed back unchanged (a name, an English line in a translated song) gets no second copy of itself.
                val subLine = subs?.getOrNull(index)?.takeIf {
                    it.text.isNotBlank() && it.text.trim().lowercase() != line.text.trim().lowercase() && !isSectionHeader(it.text)
                }
                val subLayout = subLine?.let { layout(it.text, subPaint, textWidth, style.subLineHeightPx, if (duet) alignEnd else isRtl(it.text)) }
                LineLayout(
                    line = line,
                    main = mainLayout,
                    mainGeometry = SweepGeometry.of(mainLayout),
                    mainTiming = LineTiming.of(line),
                    backing = backingLayout,
                    backingGeometry = backingLayout?.let { SweepGeometry.of(it) },
                    backingTiming = back?.let { LineTiming.of(it) },
                    textLeft = left.toFloat(),
                    mainTop = mainTop,
                    backingTop = backingTop,
                    alignRight = alignRight,
                    pivotX = if (alignRight) (left + textWidth).toFloat() else left.toFloat(),
                    height = height,
                    sub = subLayout,
                    subGeometry = subLayout?.let { SweepGeometry.of(it) },
                    subTiming = subLine?.let { LineTiming.of(it) },
                    subTop = backingTop - style.subTuckPx,
                    subRoom = subLayout?.let { (it.height - style.subTuckPx).roundToInt().coerceAtLeast(0) } ?: 0,
                )
            }
        }

        /** Lays [text] out [width] wide, [lineHeightPx] a row, flush with the right edge when [right]. */
        @SuppressLint("WrongConstant") // The same number under its name from before Android 10.
        private fun layout(text: String, paint: TextPaint, width: Int, lineHeightPx: Float, right: Boolean): StaticLayout {
            val rtl = isRtl(text)
            val alignment = if (right == rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
            val natural = paint.getFontMetricsInt(null)
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(alignment)
                .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                // The reveal clips at each line boundary. Negative leading cuts into descenders.
                .setLineSpacing((lineHeightPx - natural).coerceAtLeast(0f), 1f)
                .setIncludePad(false)
                .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
                .build()
        }

        /** The answering vocal without the brackets text sources wrap it in: its own row marks it already. */
        fun withoutBrackets(line: LyricLine): LyricLine = line.copy(
            text = line.text.replace("(", "").replace(")", "").trim(),
            words = line.words.mapNotNull { word -> word.withoutChars { it == '(' || it == ')' } },
            background = null,
        )

        /** Whether [text] is mostly right-to-left script (Hebrew, Arabic, Persian...). */
        fun isRtl(text: String): Boolean {
            var rtl = 0
            var ltr = 0
            for (ch in text) {
                if (ch.code in 0xFB1D..0xFB4F) return true
                when (Character.getDirectionality(ch)) {
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
                }
            }
            return rtl > ltr
        }
    }
}
