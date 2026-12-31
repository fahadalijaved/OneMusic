package com.fahadali.onemusic.engine.lyrics.letters

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricSyllable
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters.Letters.AS_THEY_ARE
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters.Letters.ROMAN
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters.Letters.URDU
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hindi and Punjabi words in Urdu's letters and in Latin ones, as people write them. */
class HindiLettersTest {

    private fun check(write: (String) -> String, pairs: Map<String, String>) {
        val wrong = pairs.mapNotNull { (hindi, wanted) -> write(hindi).takeIf { it != wanted }?.let { "$hindi: $it, wanted $wanted" } }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun romanByTheRules() = check(
        { HindiLetters.roman(it) },
        mapOf(
            "समझना" to "samajhna", "धड़कता" to "dharakta", "बचपन" to "bachpan", "कितना" to "kitna", "कहना" to "kehna", "रहता" to "rehta",
            "पहचान" to "pehchan", "महक" to "mehak", "चाहता" to "chahta", "करूँ" to "karoon", "जाओ" to "jao", "जाएगा" to "jayega", "गई" to "gayi",
            "गए" to "gaye", "हुई" to "hui", "हुए" to "hue", "भाई" to "bhai", "नींद" to "neend", "रातें" to "raatein", "बातों" to "baaton", "गीत" to "geet",
            "दूर" to "door", "तेरे" to "tere", "देखो" to "dekho", "पत्थर" to "patthar", "मक्खन" to "makkhan", "ज्ञान" to "gyaan", "लंबा" to "lamba",
            "मुस्कुराना" to "muskurana", "नयन" to "nayan", "मित्र" to "mitr", "उसने" to "usne", "आज़माना" to "aazmana", "हवाएँ" to "hawaein", "मिलकर" to "milkar",
        ),
    )

    @Test
    fun urduByTheRules() = check(
        { HindiLetters.urdu(it) },
        mapOf(
            "समझना" to "سمجھنا", "कितना" to "کتنا", "पत्थर" to "پتھر", "मक्खी" to "مکھی", "बड़ा" to "بڑا", "गई" to "گئی", "गए" to "گئے", "हुई" to "ہوئی",
            "हुए" to "ہوئے", "आओ" to "آؤ", "जाऊँ" to "جاؤں", "भाई" to "بھائی", "रोए" to "روئے", "ऐसा" to "ایسا", "नींद" to "نیند", "लंबा" to "لمبا", "रातें" to "راتیں",
            "जाएगा" to "جائے گا", "करूँगा" to "کروں گا", "देखेंगे" to "دیکھیں گے", "आगे" to "آگے", "जोगी" to "جوگی", "शक्ति" to "شکتی", "छुआ" to "چھوا",
            "उड़ना" to "اڑنا", "इतना" to "اتنا", "ऊपर" to "اوپر", "ओस" to "اوس", "काँपना" to "کانپنا", "आइए" to "آئیے", "मुझसे" to "مجھ سے", "उसने" to "اس نے", "मिलकर" to "مل کر", "लेकर" to "لے کر", "नौकर" to "نوکر", "आएगा" to "آئے گا", "आओगे" to "آؤ گے", "होगे" to "ہوگے", "साफ" to "صاف".replace("ص", "س"), "फिर" to "پھر", "फैसला" to "فیسلا",
        ),
    )

    @Test
    fun wordsOfSongsAreSpelledAsPeopleKnowThem() {
        check({ HindiLetters.urdu(it) }, mapOf("ज़िंदगी" to "زندگی", "जिंदगी" to "زندگی", "इश्क" to "عشق", "नज़रें" to "نظریں", "ख़्वाबों" to "خوابوں", "सनम" to "صنم", "राज" to "راز", "मैंने" to "میں نے", "काफी" to "کافی", "सजा" to "سجا"))
        check({ HindiLetters.roman(it) }, mapOf("ज़िंदगी" to "zindagi", "जिंदगी" to "zindagi", "इश्क" to "ishq", "नज़रें" to "nazarein", "ख़्वाबों" to "khwabon", "मैं" to "main", "में" to "mein"))
    }

    @Test
    fun punjabiGoesTheSameWay() {
        check({ HindiLetters.roman(it) }, mapOf("ਦਿਲ" to "dil", "ਨੱਚ" to "nacch", "ਗੱਲ" to "gall", "ਤੇਰਾ" to "tera", "ਕੁੜੀ" to "kuri", "ਥੋੜਾ" to "thora", "ਸ਼ਾਮ" to "shaam", "ਇਸ਼ਕ" to "ishq"))
        check({ HindiLetters.urdu(it) }, mapOf("ਕੁੜੀ" to "کڑی", "ਜੋੜੀ" to "جوڑی", "ਸ਼ਾਮ" to "شام", "ਦਿਲ" to "دل", "ਗੱਲ" to "گل", "ਤੇਰਾ" to "تیرا"))
    }

    @Test
    fun aLineKeepsWhatIsNotHindiAndItsMarksTurnWithIt() {
        assertEquals("baby, دل کہاں؟", HindiLetters.write("baby, दिल कहाँ?", URDU))
        assertEquals("baby, dil kahan?", HindiLetters.write("baby, दिल कहाँ?", ROMAN))
        assertEquals("Only you", HindiLetters.write("Only you", URDU))
        assertEquals("a sign that is no word", "ॐ", HindiLetters.write("ॐ", URDU))
        assertFalse(HindiLetters.isIn("Only you, ہم"))
    }

    @Test
    fun everyWordKeepsItsTimeAndItsPlaceInTheLine() {
        val words = listOf(LyricWord(0, 400, "समझना,", listOf(LyricSyllable(0, 200, 0, 3), LyricSyllable(200, 400, 3, 6))), LyricWord(400, 900, "दिल"))
        val line = LyricLine(0, "समझना, दिल", words)
        for (letters in listOf(URDU, ROMAN)) {
            val written = HindiLetters.write(listOf(line), letters).single()
            assertEquals(listOf(0L to 400L, 400L to 900L), written.words.map { it.startMs to it.endMs })
            assertEquals("every word where the line has it", written.words.map { it.text }, written.wordSpans.map { written.text.substring(it) })
            val pieces = written.words[0].syllables
            assertEquals(listOf(0L to 200L, 200L to 400L), pieces.map { it.startMs to it.endMs })
            assertEquals(written.words[0].text.length, pieces.last().endChar)
        }
        val english = listOf(LyricLine(0, "Only you"))
        assertSame(english, HindiLetters.write(english, URDU))
        val hindi = listOf(line)
        assertSame(hindi, HindiLetters.write(hindi, AS_THEY_ARE))
    }

    @Test
    fun aTranslationTeachesTheSpellingOfTheSameWordOnly() {
        // The translation spells "asl" with its own s, and says another word for "sundar".
        val spelling = HindiLetters.spelling(listOf("असल सुंदर ताज़ा", "अजीब रात मिल गई"), listOf("اصل خوبصورت تازہ", "عجیب رات ملا"))
        assertEquals("اصل", spelling["असल"])
        assertEquals("تازہ", spelling["ताज़ा"])
        assertEquals("عجیب", spelling["अजीब"])
        assertTrue("another word is not a spelling", "सुंदर" !in spelling)
        assertTrue("nor is another form of it", "मिल" !in spelling)
        assertEquals("اصل سندر تازہ", HindiLetters.write("असल सुंदर ताज़ा", URDU, spelling))
    }
}
