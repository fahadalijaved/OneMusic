package com.fahadali.onemusic.share

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.model.Song

/**
 * One picked line, as it goes on the card: text, not a [LyricLine], because the card is handed what the reader was looking at
 * (translation and all) and nothing else.
 *
 * @property subText the translation or pronunciation drawn small under it, or null when the lyrics showed the original alone.
 * @property isGap stands for the lines skipped between two picked ones, drawn as "…" rather than as words.
 * @property startMs where the line is sung in the song (synced lyrics only): the share video plays this stretch and lights the line.
 * @property timing the line as the lyrics animate it (word and syllable times), so the video's sweep matches the player's.
 */
data class LyricsShareLine(
    val text: String,
    val subText: String?,
    val isGap: Boolean = false,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val timing: LyricLine? = null,
)

/** Everything a card or a video needs, gathered once when Share is pressed. */
data class LyricsShareRequest(
    val song: Song,
    /** The cover (a URL or a file on the phone), drawn small on the card and blurred behind it. */
    val artworkUrl: String?,
    val lines: List<LyricsShareLine>,
) {
    /** The lines carry times: a video can follow them. */
    val timed: Boolean get() = lines.any { !it.isGap && it.startMs != null && it.endMs != null }
}

/**
 * How much text one card holds: the picked words, in characters. About five short lines, where the type ladder still lands near its
 * top and stays readable in a chat. Past it the pick refuses the line (nothing picked is ever dropped) rather than the card shrinking
 * its type or growing past 9:16.
 */
const val SHARE_CARD_CHAR_BUDGET = 250

/**
 * Whether a line of [text] can still join a card already holding [taken] characters. Only the words count: a translation under each
 * line costs height, which the ladder pays for, and counting it would make the same verse pickable or not by a toggle.
 */
fun fitsOnCard(taken: Int, text: String?): Boolean = taken + (text?.length ?: 0) <= SHARE_CARD_CHAR_BUDGET

/**
 * Where line [index] is sung, for the video: from its stamp to the next line's when the next one is picked too ([nextPicked]), so a
 * run of picked lines plays as one take; the last line of a run stops where the source says it was sung until (plus a beat), or at
 * the next stamp, never past [SHARE_LINE_MAX_MS].
 */
fun singWindow(lines: List<LyricLine>, index: Int, nextPicked: Int?): Pair<Long, Long>? {
    val line = lines.getOrNull(index) ?: return null
    val start = line.timeMs.coerceAtLeast(0L)
    val nextStamp = lines.getOrNull(index + 1)?.timeMs?.takeIf { it > start }
    val end = if (nextPicked == index + 1 && nextStamp != null) {
        nextStamp
    } else {
        val tail = line.sungUntilMs?.takeIf { it > start }?.plus(SHARE_TAIL_MS) ?: nextStamp ?: (start + SHARE_LINE_FALLBACK_MS)
        minOf(tail, nextStamp ?: Long.MAX_VALUE, start + SHARE_LINE_MAX_MS)
    }
    return start to end
}

/** A beat after a line's own end, so its last word is not clipped. */
private const val SHARE_TAIL_MS = 400L

/** A last line with nothing after it to time it by. */
private const val SHARE_LINE_FALLBACK_MS = 5_000L

/** The longest one line is held for when it ends a run: no minute-long outros. */
private const val SHARE_LINE_MAX_MS = 9_000L

/**
 * Picking lines to share: whether the mode is on, which lines are chosen (indices into the lyrics' lines), and the card the chosen
 * ones make. Adding is held to [SHARE_CARD_CHAR_BUDGET] across everything chosen; gaps and section names cannot be picked.
 */
class LyricsPicker {

    /** What a tap on a line did. */
    enum class Outcome { ADDED, REMOVED, REFUSED, IGNORED }

    var picking = false
        private set

    private val chosen = sortedSetOf<Int>()

    val picks: Set<Int> get() = chosen

    val count: Int get() = chosen.size

    /** Starts picking with nothing chosen (More > Share lyrics). */
    fun begin() {
        picking = true
        chosen.clear()
    }

    /** A long press on line [index]: starts picking with it, or (already picking) works as a tap. */
    fun press(lines: List<LyricLine>, index: Int): Outcome {
        if (!picking) begin()
        return toggle(lines, index)
    }

    /** A tap on line [index] while picking: adds or drops it; a line past the card's budget is refused. */
    fun toggle(lines: List<LyricLine>, index: Int): Outcome {
        if (!picking) return Outcome.IGNORED
        val line = lines.getOrNull(index) ?: return Outcome.IGNORED
        if (line.isGap || line.text.isBlank()) return Outcome.IGNORED
        if (chosen.remove(index)) return Outcome.REMOVED
        val used = chosen.sumOf { lines.getOrNull(it)?.text?.length ?: 0 }
        if (!fitsOnCard(used, line.text)) return Outcome.REFUSED
        chosen += index
        return Outcome.ADDED
    }

    fun cancel() {
        picking = false
        chosen.clear()
    }

    /**
     * The chosen lines as a card for [song]; null when nothing is chosen. [subs] are the lines drawn under each (translation or
     * pronunciation), index for index; [synced] lyrics carry each line's window for the video. A jump over unchosen lines becomes a
     * gap ("…"), so two distant halves never read as running on.
     */
    fun request(song: Song, artworkUrl: String?, lines: List<LyricLine>, subs: List<LyricLine>?, synced: Boolean): LyricsShareRequest? {
        val order = chosen.toList()
        val picked = buildList {
            order.forEachIndexed { position, index ->
                if (position > 0 && index > order[position - 1] + 1) add(LyricsShareLine(text = "", subText = null, isGap = true))
                val line = lines.getOrNull(index) ?: return@forEachIndexed
                val sub = subs?.getOrNull(index)?.text
                val window = if (synced) singWindow(lines, index, order.getOrNull(position + 1)) else null
                add(
                    LyricsShareLine(
                        text = line.text,
                        subText = sub?.takeIf { it.isNotBlank() && !it.trim().equals(line.text.trim(), ignoreCase = true) },
                        startMs = window?.first,
                        endMs = window?.second,
                        timing = line.takeIf { synced },
                    ),
                )
            }
        }.filter { it.isGap || it.text.isNotBlank() }
        if (picked.none { !it.isGap }) return null
        return LyricsShareRequest(song, artworkUrl, picked)
    }
}
