package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import java.text.Normalizer
import java.util.Locale

/**
 * Typed-text matching for search, a page's filter and Add to playlist's find box: every word of the query, in any order, somewhere in
 * the text, case and accents set aside ("beyonce" finds "Beyoncé").
 */
object TextMatch {

    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("\\s+")

    /** [text] in lower case with accents and other marks dropped (NFKD), for comparing. */
    fun fold(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, "").lowercase(Locale.ROOT)

    /** The words of [query], folded; empty for a blank query. */
    fun words(query: String): List<String> = fold(query).split(spaces).filter { it.isNotEmpty() }

    /** Whether every one of [words] (from [words]) is in [haystack]. True for no words. */
    fun matches(haystack: String, words: List<String>): Boolean {
        if (words.isEmpty()) return true
        val folded = fold(haystack)
        return words.all { it in folded }
    }

    /** Whether [haystack] holds every word of [query]. */
    fun matches(haystack: String, query: String): Boolean = matches(haystack, words(query))

    /**
     * Whether every one of [words] (from [words]) begins a word of [haystack]: "sia" finds "Sia", not "Fantasia". For what was said
     * rather than typed. Scripts written without spaces match anywhere.
     */
    fun startsWords(haystack: String, words: List<String>): Boolean {
        val folded = fold(haystack)
        return words.all { word ->
            var at = folded.indexOf(word)
            while (at > 0 && folded[at - 1].isLetterOrDigit() && !isUnspaced(word.codePointAt(0))) at = folded.indexOf(word, at + 1)
            at >= 0
        }
    }

    private fun isUnspaced(codePoint: Int): Boolean = when (Character.UnicodeScript.of(codePoint)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI -> true
        else -> false
    }

    /** The items of [items] whose [text] holds every word of [query], in the order they came; all of them for a blank query. */
    fun <T> filter(items: List<T>, query: String, text: (T) -> String): List<T> {
        val words = words(query)
        if (words.isEmpty()) return items
        return items.filter { matches(text(it), words) }
    }

    /** What a song is found by: its title, artist and album together, so "queen bohemian" finds the song. */
    fun searchText(song: Song): String = buildString {
        append(song.title)
        append(' ')
        append(song.artist)
        song.albumName?.let { append(' ').append(it) }
        song.albumArtist?.let { append(' ').append(it) }
    }
}
