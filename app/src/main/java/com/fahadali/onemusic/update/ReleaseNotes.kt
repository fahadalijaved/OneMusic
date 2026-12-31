package com.fahadali.onemusic.update

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan

/**
 * A release's words from GitHub, as the update page says them: its marks for headings, points, bold words, code and links become what they
 * stand for. What comes after a rule (---) is for GitHub's own page, such as how to install it the first time, and is left out.
 */
object ReleaseNotes {
    private val HEADING = Regex("^#{1,6}\\s+(.*?)\\s*#*$")
    private val POINT = Regex("^\\s*[-*+]\\s+(.*)$")
    private val RULE = Regex("^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$")
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val LINK = Regex("!?\\[([^\\]]*)]\\([^)]*\\)")
    private val BOLD = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__")

    /** [indent]: how far a point's later lines stand in, in pixels. [dots]: the colour of the points' dots, 0 for the words' own. */
    fun read(markdown: String, indent: Int, dots: Int = 0): CharSequence {
        val out = SpannableStringBuilder()
        var gap = false
        for (raw in COMMENT.replace(markdown, "").lines()) {
            if (RULE.matches(raw)) break
            val line = raw.trim()
            if (line.isEmpty()) {
                gap = out.isNotEmpty()
                continue
            }
            // The release's own name over all of it: the page has said it already.
            if (out.isEmpty() && line.startsWith("# ")) continue
            if (out.isNotEmpty()) out.append(if (gap) "\n\n" else "\n")
            gap = false
            val heading = HEADING.matchEntire(line)?.groupValues?.get(1)
            val point = if (heading == null) POINT.matchEntire(raw)?.groupValues?.get(1) else null
            val start = out.length
            if (point != null) out.append("•  ")
            if (point != null && dots != 0) out.setSpan(ForegroundColorSpan(dots), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            words(out, heading ?: point ?: line)
            if (heading != null) out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (point != null) out.setSpan(LeadingMarginSpan.Standard(0, indent), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    private fun words(out: SpannableStringBuilder, text: String) {
        val plain = LINK.replace(text) { it.groupValues[1] }.replace("`", "")
        var at = 0
        for (bold in BOLD.findAll(plain)) {
            out.append(plain, at, bold.range.first)
            val start = out.length
            out.append(bold.groupValues[1].ifEmpty { bold.groupValues[2] })
            out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            at = bold.range.last + 1
        }
        out.append(plain, at, plain.length)
    }
}
