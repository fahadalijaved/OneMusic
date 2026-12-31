package com.fahadali.onemusic.engine.lyrics.letters

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricSyllable
import com.fahadali.onemusic.engine.lyrics.LyricWord
import java.text.Normalizer

/**
 * Hindi and Punjabi lyrics in letters the listener reads: the same words, written in Urdu's letters or in Latin ones the way people type
 * them ("tere bina zindagi"). Not a translation, and made on the phone, so the lines keep their words and those their timing.
 *
 * - A word is taken apart into its sounds ([Sound]); the vowel that Hindi writes in none of its letters is left out where nobody says it
 *   ("samajhna", not "samajhana"). Punjabi's letters are Hindi's under other numbers and go the same way.
 * - [HindiWords] knows how the common words of songs are spelled. Urdu writes one sound with several letters (z with four, s with three),
 *   and which one is the word's own history: no rule can tell.
 * - For the rest of a song's words, Urdu spelling can be taken from a translation of the song into Urdu, word by word where it is the same
 *   word ([spelling]); where the translation says something else the rules' spelling stays.
 */
object HindiLetters {

    enum class Letters(val word: String) {
        AS_THEY_ARE("as_is"), URDU("urdu"), ROMAN("roman");

        companion object {
            fun of(word: String): Letters = entries.firstOrNull { it.word == word } ?: AS_THEY_ARE
        }
    }

    /** Hindi's and Punjabi's letters, without their full stops and digits. */
    private val WORD = Regex("[\\u0900-\\u0963\\u0970-\\u097F\\u0A01-\\u0A65\\u0A70-\\u0A75]+")

    fun isIn(text: String): Boolean = WORD.containsMatchIn(text)

    fun isIn(lines: List<LyricLine>): Boolean = lines.any { isIn(it.text) || it.background?.let { b -> isIn(b.text) } == true }

    /** [lines] in [letters]; [spelling]: Urdu spellings known for this song's words ([HindiLetters.spelling]). The same list when nothing changes. */
    fun write(lines: List<LyricLine>, letters: Letters, spelling: Map<String, String> = emptyMap()): List<LyricLine> {
        if (letters == Letters.AS_THEY_ARE || !isIn(lines)) return lines
        return lines.map { write(it, letters, spelling) }
    }

    private fun write(line: LyricLine, letters: Letters, spelling: Map<String, String>): LyricLine = line.copy(
        text = write(line.text, letters, spelling),
        words = line.words.map { write(it, letters, spelling) },
        background = line.background?.let { write(it, letters, spelling) },
    )

    /** A word sung in pieces keeps them: each piece takes its share of the new letters. */
    private fun write(word: LyricWord, letters: Letters, spelling: Map<String, String>): LyricWord {
        val text = write(word.text, letters, spelling)
        if (text == word.text) return word
        fun moved(at: Int) = at * text.length / word.text.length.coerceAtLeast(1)
        val pieces = word.syllables.map { it.copy(startChar = moved(it.startChar), endChar = moved(it.endChar)) }
        return word.copy(text = text, syllables = LyricSyllable.normalized(pieces, text.length))
    }

    fun write(text: String, letters: Letters, spelling: Map<String, String> = emptyMap()): String {
        if (letters == Letters.AS_THEY_ARE) return text
        val out = StringBuilder(text.length * 2)
        var from = 0
        for (match in WORD.findAll(text)) {
            out.append(text, from, match.range.first)
            val word = plain(match.value)
            // A sign that is no word (om) stays what it is.
            out.append((if (letters == Letters.URDU) spelling[word] ?: urdu(word) else roman(word)).ifEmpty { match.value })
            from = match.range.last + 1
            // What stands right behind the word goes with it; behind a word in other letters it stays as it is.
            while (from < text.length) {
                out.append(mark(text[from], letters) ?: break)
                from++
            }
        }
        return out.append(text, from, text.length).toString()
    }

    private fun mark(c: Char, letters: Letters): String? = when {
        c == '।' || c == '॥' -> if (letters == Letters.URDU) "۔" else "."
        letters != Letters.URDU -> null
        c == ',' -> "،"
        c == '?' -> "؟"
        c == ';' -> "؛"
        else -> null
    }

    fun roman(word: String): String {
        val key = HindiWords.dotted(plain(word))
        HindiWords.roman(key)?.let { return it }
        HindiWords.withEnding(key)?.let { (stem, ending) -> HindiWords.roman(stem)?.let { return it + ending.roman } }
        return RomanSpelling.of(Sound.of(key))
    }

    fun urdu(word: String): String {
        val key = HindiWords.dotted(plain(word))
        HindiWords.urdu(key)?.let { return it }
        HindiWords.pair(key)?.let { (first, second) -> return urdu(first) + " " + urdu(second) }
        HindiWords.withEnding(key)?.let { (stem, ending) -> HindiWords.urdu(stem)?.takeIf { it.last() !in "اہی" }?.let { return it + ending.urdu } }
        return UrduSpelling.of(Sound.of(key))
    }

    /**
     * How a translation into Urdu spells [hindi]'s words, from the lines of it that belong to them (index for index). A word counts as the
     * same one when it sounds the same, whichever of a sound's letters it is written with; the spelling most of the song uses wins.
     */
    fun spelling(hindi: List<String>, urdu: List<String>): Map<String, String> {
        val votes = HashMap<String, HashMap<String, Int>>()
        for (i in 0 until minOf(hindi.size, urdu.size)) {
            val said = URDU_WORD.findAll(urdu[i]).map { it.value }.toMutableList()
            for (match in WORD.findAll(hindi[i])) {
                val word = plain(match.value)
                if (HindiWords.urdu(word) != null) continue
                val ours = heard(urdu(word))
                val same = said.firstOrNull { heard(it) == ours } ?: continue
                said.remove(same)
                votes.getOrPut(word) { HashMap() }.merge(same, 1, Int::plus)
            }
        }
        return votes.mapValues { (_, spelled) -> spelled.maxBy { it.value }.key }
    }

    private val URDU_WORD = Regex("[\\u0621-\\u06D3]+")

    /** An Urdu word by its sounds alone: letters that sound the same are one, and those that say nothing are gone. */
    private fun heard(urdu: String): String = buildString {
        urdu.forEachIndexed { i, c -> when (c) {
            'ط' -> append('ت')
            'ص', 'ث' -> append('س')
            'ح', 'ۂ' -> append('ہ')
            'ذ', 'ض', 'ظ', 'ژ', 'ز' -> append('ج')
            'ق', 'خ' -> append('ک')
            'غ' -> append('گ')
            'ف' -> append('پ')
            'ڑ' -> append('ڈ')
            'ں' -> append('ن')
            'ئ', 'ے', 'ي', 'ۓ' -> append('ی')
            'ؤ' -> append('و')
            'آ', 'أ' -> append('ا')
            'ك' -> append('ک')
            'ه' -> append('ہ')
            // Said as an a, or at a word's end not at all.
            '\u0639' -> if (i < urdu.lastIndex) append('ا')
            // A breath after another letter, and the marks over them.
            '\u06BE', '\u0621', in '\u064B'..'\u0655' -> Unit
            else -> append(c)
        } }
        // "zamana" ends in a letter that is an h elsewhere.
        if (length > 2 && last() == 'ہ') setCharAt(length - 1, 'ا')
    }

    /** [word] with every letter written one way, and Punjabi's under Hindi's numbers. */
    internal fun plain(word: String): String {
        val one = Normalizer.normalize(word, Normalizer.Form.NFC)
        if (one.none { it in '਀'..'੿' }) return one.replace('ँ', 'ं')
        val punjabi = StringBuilder()
        with(punjabi) {
            var doubled = false
            for (c in one) when (c) {
                // The mark that doubles the letter after it.
                'ੱ' -> doubled = true
                'ੰ', 'ਁ', 'ਂ' -> append('ं')
                in 'ਃ'..'੯' -> {
                    val letter = c - 0x100
                    // Two letters that are one of Hindi's only with its dot, or without theirs.
                    if (c == '\u0A5C') {
                        append("ड\u093C")
                        doubled = false
                        continue
                    }
                    if (doubled && letter in 'क'..'ह') append(Sound.unbreathed(letter)).append('्')
                    doubled = false
                    append(letter)
                }
                else -> append(c)
            }
        }
        return punjabi.toString().replace("स\u093C", "श")
    }
}

/** What a word of Hindi is made of. */
internal sealed interface Sound {
    /** [letter] as Hindi writes it, without the dot of the sounds it took from Persian ([dotted]). */
    data class Consonant(val letter: Char, val dotted: Boolean) : Sound

    /** [mark]: the vowel's own sign (as it is written behind a consonant); [A] is the one nobody writes. [alone]: it has no consonant in front. */
    data class Vowel(val mark: Char, val alone: Boolean) : Sound

    /** Said through the nose. */
    data object Nasal : Sound

    companion object {
        const val A = 'अ'
        private const val DOT = '़'
        private const val JOINED = '्'
        private const val ALONE = "अआइईउऊऋएऐओऔऑऍ"
        private const val MARKS = "अािीुूृेैोौॉॅ"

        fun of(word: String): List<Sound> {
            val out = ArrayList<Sound>(word.length + 4)
            var i = 0
            while (i < word.length) {
                val c = word[i]
                when {
                    c in 'क'..'ह' -> {
                        val dotted = i + 1 < word.length && word[i + 1] == DOT
                        if (dotted) i++
                        out += Consonant(c, dotted)
                        val next = word.getOrNull(i + 1)
                        when {
                            next == JOINED -> i++
                            next != null && next != A && MARKS.indexOf(next) > 0 -> {
                                out += Vowel(next, alone = false)
                                i++
                            }
                            else -> out += Vowel(A, alone = false)
                        }
                    }
                    ALONE.indexOf(c) >= 0 -> out += Vowel(MARKS[ALONE.indexOf(c)], alone = true)
                    c == 'ं' || c == 'ँ' -> out += Nasal
                }
                i++
            }
            return out
        }

        /** The same consonant without the breath after it: kh is k. */
        fun unbreathed(letter: Char): Char = when (letter) {
            'ख', 'घ', 'छ', 'झ', 'ठ', 'ढ', 'थ', 'ध', 'फ', 'भ' -> letter - 1
            else -> letter
        }
    }
}

/** A word's sounds in the letters people type Urdu and Hindi with on a phone. */
internal object RomanSpelling {

    fun of(sounds: List<Sound>): String {
        val kept = said(sounds)
        val vowels = kept.count { it is Sound.Vowel }
        // "baaton": the stem has one vowel, as "baat" has.
        val plural = kept.size > 3 && kept.last() is Sound.Nasal && (kept[kept.size - 2] as? Sound.Vowel)?.mark in setOf('े', 'ो')
        val lone = vowels == 1 || plural && vowels == 2
        val first = kept.indexOfFirst { it is Sound.Vowel }
        return buildString {
            kept.forEachIndexed { i, sound ->
                val before = kept.getOrNull(i - 1)
                val next = kept.getOrNull(i + 1)
                when (sound) {
                    is Sound.Consonant -> append(consonant(sound, before as? Sound.Consonant, next as? Sound.Consonant))
                    is Sound.Vowel -> append(vowel(sound, before as? Sound.Vowel, nasalEnd = next is Sound.Nasal && i + 1 == kept.lastIndex, end = i == kept.lastIndex, lone, breath = i == first && breathes(kept, i)))
                    Sound.Nasal -> append(if (next is Sound.Consonant && next.letter in 'प'..'म') "m" else "n")
                }
            }
        }
    }

    /** Without the vowels that are written (or rather, not even that) but not said. */
    internal fun said(sounds: List<Sound>): List<Sound> {
        val out = sounds.toMutableList()
        fun silentAt(i: Int) = (out.getOrNull(i) as? Sound.Vowel)?.let { it.mark == Sound.A && !it.alone } == true
        if (out.count { it is Sound.Vowel } > 1 && silentAt(out.lastIndex)) out.removeAt(out.lastIndex)
        // Between a syllable that is open and one that goes on: "samajh(a)na". From the end, so that of two in a row only one goes.
        var i = out.lastIndex - 2
        while (i >= 2) {
            if (silentAt(i) && out[i - 1] is Sound.Consonant && out[i - 2] is Sound.Vowel && out[i + 1] is Sound.Consonant && out[i + 2] is Sound.Vowel) out.removeAt(i)
            i--
        }
        return out
    }

    /** "kehna", "shehar": an a in front of an h with nothing, or nothing but an a, behind it is said e. */
    private fun breathes(sounds: List<Sound>, i: Int): Boolean {
        val vowel = sounds[i] as Sound.Vowel
        val h = sounds.getOrNull(i + 1) as? Sound.Consonant ?: return false
        if (vowel.mark != Sound.A || h.letter != 'ह') return false
        val after = sounds.getOrNull(i + 2)
        return after == null || after is Sound.Consonant || after is Sound.Vowel && after.mark == Sound.A
    }

    private fun consonant(c: Sound.Consonant, before: Sound.Consonant?, next: Sound.Consonant?): String {
        // "gyaan"; "achchha" is typed "accha".
        if (c.letter == 'ज' && next?.letter == 'ञ') return "g"
        if (c.letter == 'ञ' && before?.letter == 'ज') return "y"
        if (c.letter == 'च' && (next?.letter == 'च' || next?.letter == 'छ')) return "c"
        if (c.letter == 'छ' && before?.letter == 'च') return "ch"
        if (c.dotted) when (c.letter) {
            'क' -> return "q"
            'ग' -> return "gh"
            'ज', 'झ' -> return "z"
            'ड' -> return "r"
            'ढ' -> return "rh"
            'फ' -> return "f"
        }
        return CONSONANTS[c.letter - 'क']
    }

    private val CONSONANTS = listOf(
        "k", "kh", "g", "gh", "n", "ch", "chh", "j", "jh", "n", "t", "th", "d", "dh", "n", "t", "th", "d", "dh", "n", "n",
        "p", "ph", "b", "bh", "m", "y", "r", "r", "l", "l", "l", "w", "sh", "sh", "s", "h",
    )

    private fun vowel(v: Sound.Vowel, before: Sound.Vowel?, nasalEnd: Boolean, end: Boolean, lone: Boolean, breath: Boolean): String {
        // Two vowels in a row slide into each other: "gaye", "gayi", but "hue", "koi".
        val slide = if (before != null && (v.mark == 'े' && !nasalEnd && before.mark !in "ुू" || v.mark == 'ी' && before.mark == Sound.A)) "y" else ""
        return slide + when (v.mark) {
            Sound.A -> if (breath) "e" else "a"
            'ा' -> if (v.alone && before == null || lone && !end) "aa" else "a"
            'ि' -> "i"
            'ी' -> if (end || nasalEnd || v.alone && before != null) "i" else "ee"
            'ु' -> "u"
            'ू' -> if (end) "u" else "oo"
            'ृ' -> "ri"
            'े', 'ॅ' -> if (nasalEnd) "ei" else "e"
            'ै' -> "ai"
            'ौ' -> "au"
            else -> "o"
        }
    }
}

/** A word's sounds in Urdu's letters, by the rules of its spelling. */
internal object UrduSpelling {

    fun of(sounds: List<Sound>): String {
        futureOf(sounds)?.let { (verb, ending) -> return of(verb) + " " + of(ending) }
        val said = sounds.toMutableList()
        val last = said.lastOrNull()
        if (said.size > 2 && last is Sound.Vowel && last.mark == Sound.A && !last.alone) said.removeAt(said.lastIndex)
        return buildString {
            said.forEachIndexed { i, sound ->
                val before = said.getOrNull(i - 1)
                val next = said.getOrNull(i + 1)
                when (sound) {
                    // A doubled consonant is written once.
                    is Sound.Consonant -> if (next !is Sound.Consonant || Sound.unbreathed(next.letter) != sound.letter && next.letter != sound.letter) append(consonant(sound))
                    is Sound.Vowel -> append(vowel(sound, before as? Sound.Vowel, next, first = i == 0, end = next == null || next is Sound.Nasal && i + 1 == said.lastIndex))
                    Sound.Nasal -> append(if (next == null) 'ں' else if (next is Sound.Consonant && next.letter in "बभ") 'م' else 'ن')
                }
            }
        }
    }

    /** "karega", "jaoonga": Urdu writes what makes it the future as a word of its own. */
    private fun futureOf(sounds: List<Sound>): Pair<List<Sound>, List<Sound>>? {
        if (sounds.size < 4) return null
        val ending = sounds.takeLast(2)
        val g = ending[0] as? Sound.Consonant ?: return null
        val v = ending[1] as? Sound.Vowel ?: return null
        if (g.letter != 'ग' || g.dotted || v.mark !in "ाेी") return null
        val verb = sounds.dropLast(2)
        val core = if (verb.last() is Sound.Nasal) verb.dropLast(1) else verb
        val end = core.last() as? Sound.Vowel ?: return null
        val person = if (verb.last() is Sound.Nasal) end.mark in "ेू" else end.mark in "ेो"
        return if (person && core.count { it is Sound.Vowel } > 1) verb to ending else null
    }

    private fun consonant(c: Sound.Consonant): String {
        if (c.dotted) when (c.letter) {
            'क' -> return "ق"
            'ख' -> return "خ"
            'ग' -> return "غ"
            'ज' -> return "ز"
            'झ' -> return "ژ"
            'ड' -> return "ڑ"
            'ढ' -> return "ڑھ"
            'फ' -> return "ف"
        }
        return CONSONANTS[c.letter - 'क']
    }

    private val CONSONANTS = listOf(
        "ک", "کھ", "گ", "گھ", "ن", "چ", "چھ", "ج", "جھ", "ن", "ٹ", "ٹھ", "ڈ", "ڈھ", "ن", "ت", "تھ", "د", "دھ", "ن", "ن",
        "پ", "پھ", "ب", "بھ", "م", "ی", "ر", "ر", "ل", "ل", "ل", "و", "ش", "ش", "س", "ہ",
    )

    private fun vowel(v: Sound.Vowel, before: Sound.Vowel?, next: Sound?, first: Boolean, end: Boolean): String {
        val long = when (v.mark) {
            'ा', 'ॉ' -> "ا"
            'ी' -> "ی"
            'ू', 'ो', 'ौ' -> "و"
            'े', 'ै', 'ॅ' -> if (end && next == null) "ے" else "ی"
            'ृ' -> "ر"
            // The short ones are not written, but for one at the very end ("shakti") or in front of another vowel ("hua").
            'ि' -> if (end) "ی" else ""
            'ु' -> if (end || next is Sound.Vowel) "و" else ""
            else -> ""
        }
        if (!v.alone) return long
        if (first) return when (v.mark) {
            'ा' -> "آ"
            Sound.A, 'ि', 'ु' -> "ا"
            else -> "ا" + if (v.mark in "ेै") "ی" else long
        }
        // One vowel after another: a hamza carries the second.
        return when (v.mark) {
            'े', 'ै' -> if (before?.mark == 'ि') "ی$long" else "ئ$long"
            'ी' -> "ئی"
            'ि' -> "ئ"
            'ु', 'ू', 'ो', 'ौ' -> "ؤ"
            else -> long
        }
    }
}
