package com.fahadali.onemusic.ui.settings

import android.content.Context

/**
 * The legal texts the app carries in assets/legal: NOTICE.txt (the same text as the repository's NOTICE) and the licence texts in
 * licenses/. They are plain text wrapped at about 75 characters for a terminal; [paragraphs] rewraps them for a phone screen.
 */
object LegalText {

    const val NOTICE = "legal/NOTICE.txt"

    fun licence(file: String) = "legal/licenses/$file"

    fun read(context: Context, asset: String): String = context.assets.open(asset).bufferedReader().use { it.readText() }

    /**
     * [text] as paragraphs for a screen that wraps lines itself: blank lines separate paragraphs; inside one, a line is joined to the
     * line before it when that one was wrapped (at least [WRAPPED] characters) and this one does not start a list item. Lines keep
     * their own breaks otherwise (a title, a short line, list items), and leading spaces (indents, centring) are dropped.
     */
    fun paragraphs(text: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        var previous = ""
        fun finish() {
            if (current.isNotEmpty()) out += current.toString()
            current.clear()
            previous = ""
        }
        for (raw in text.replace("\r\n", "\n").split('\n')) {
            val line = raw.trim()
            if (line.isEmpty()) {
                finish()
                continue
            }
            when {
                current.isEmpty() -> current.append(line)
                previous.length >= WRAPPED && !LIST_ITEM.containsMatchIn(line) -> current.append(' ').append(line)
                else -> current.append('\n').append(line)
            }
            previous = line
        }
        finish()
        return out
    }

    /** A part of NOTICE as the Credits page shows it: a heading (none for the opening part) and its rows. */
    data class Section(val title: String?, val rows: List<String>)

    /**
     * NOTICE ([text]) as titled sections for the Credits page. A paragraph that is a short title of its own starts a section; a list
     * gives a row per item (its "- " dropped) after a row for the line that introduces it. Parts about the source tree only (the
     * paragraph that starts with [SOURCE_TREE]) are for the repository and left out.
     */
    fun noticeSections(text: String): List<Section> {
        val out = ArrayList<Section>()
        var title: String? = null
        val rows = ArrayList<String>()
        fun finish() {
            if (title != null || rows.isNotEmpty()) out += Section(title, rows.toList())
            rows.clear()
        }
        for (p in paragraphs(text)) {
            when {
                isHeading(p) -> { finish(); title = p }
                p.startsWith(SOURCE_TREE) -> Unit
                else -> {
                    val lines = p.split('\n')
                    val intro = lines.takeWhile { !it.startsWith("- ") }
                    if (intro.isNotEmpty()) rows += intro.joinToString("\n")
                    lines.drop(intro.size).forEach { rows += it.removePrefix("- ") }
                }
            }
        }
        finish()
        return out
    }

    /** A paragraph that is a title: one short line, not ending in punctuation. */
    fun isHeading(p: String) = '\n' !in p && p.length < 48 && p.last().isLetterOrDigit()

    private const val SOURCE_TREE = "In the source tree"

    /** A line at least this long was wrapped by its author's editor, so the next line continues it. */
    private const val WRAPPED = 40

    /** "- item", "* item", "a) item", "(b) item", "1. item". */
    private val LIST_ITEM = Regex("""^([-*•]\s|\(?[0-9a-z]{1,2}[.)]\s)""")
}
