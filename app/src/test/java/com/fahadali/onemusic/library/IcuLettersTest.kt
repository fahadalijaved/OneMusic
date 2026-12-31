package com.fahadali.onemusic.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.library.IcuLetters
import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.PlainLetters
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** The A-Z strip's letters from Android's own index (ICU), as the phone builds them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class IcuLettersTest {

    @Test
    fun latinNamesFileUnderTheirLetterAndTheRestUnderHash() {
        val letters = IcuLetters(Locale.ENGLISH)
        assertEquals("A", letters.label("alpha"))
        assertEquals("E", letters.label("Écho"))
        assertEquals("Z", letters.label("zebra"))
        assertEquals(PlainLetters.OTHER, letters.label("99 Problems"))
        assertEquals(PlainLetters.OTHER, letters.label("(Intro)"))
    }

    @Test
    fun aPhoneInAnotherLanguageGetsItsOwnLettersAndKeepsLatinOnes() {
        val russian = IcuLetters(Locale.forLanguageTag("ru"))
        assertEquals("Ж", russian.label("Жук"))
        assertEquals("B", russian.label("Beatles"))
        val german = IcuLetters(Locale.GERMAN)
        assertEquals("O", german.label("Ödland"))
    }

    @Test
    fun sectionsFollowASortedList() {
        val sorted = LibrarySort(Locale.ENGLISH).names().let { names -> listOf("Écho", "alpha", "1999", "Apple", "zed").sortedWith(names) }
        val letters = IcuLetters(Locale.ENGLISH)
        val sections = LibrarySort.sections(sorted) { letters.label(it) }
        assertEquals(listOf("#", "A", "E", "Z"), sections.labels)
    }
}
