package com.fahadali.onemusic.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegalTextTest {

    @Test
    fun wrappedLinesJoinShortLinesAndListItemsStay() {
        val text = """
            |                    A Title
            |       Version 1, somewhere
            |
            |This first line is long enough to have been wrapped by an editor
            |and goes on here.
            |
            |In the list:
            |- one item that is long enough to have been wrapped by an editor
            |  continues here
            |- two
            |  (a) a lettered point that is long enough to have been wrapped
            |      by an editor
        """.trimMargin()
        assertEquals(
            listOf(
                "A Title\nVersion 1, somewhere",
                "This first line is long enough to have been wrapped by an editor and goes on here.",
                "In the list:\n- one item that is long enough to have been wrapped by an editor continues here\n- two\n" +
                    "(a) a lettered point that is long enough to have been wrapped by an editor",
            ),
            LegalText.paragraphs(text),
        )
    }

    @Test
    fun windowsLineEndsAndBlankRunsAreOneBreak() {
        assertEquals(listOf("a", "b"), LegalText.paragraphs("a\r\n\r\n\r\n   \nb\r\n"))
    }

    @Test
    fun noticeIsSplitIntoHeadedSectionsWithoutTheSourceTree() {
        val sections = LegalText.noticeSections(java.io.File("../NOTICE").readText())
        assertEquals("the opening part has no heading", null, sections.first().title)
        val titles = sections.mapNotNull { it.title }
        assertEquals(listOf("Third-party components"), titles.filter { it.startsWith("Third") })
        val rows = sections.flatMap { it.rows }
        assertEquals("the repository-only part is left out", emptyList<String>(), rows.filter { "gradlew" in it || it.startsWith("In the source tree") })
        assertEquals("list items lose their dash", emptyList<String>(), rows.filter { it.startsWith("- ") || "\n- " in it })
        assertTrue(rows.any { it.startsWith("AndroidX (Android Jetpack) libraries") && it.endsWith("Apache License 2.0.") })
        assertTrue(rows.any { it.startsWith("Roboto Bold") })
        assertTrue(rows.any { it.startsWith("One UI Sans Flex") && "OneUISansFlex" in it })
        assertTrue(rows.any { it.startsWith("oneui-icons") && "thatjoshguy67/oneui-icons" in it })
    }

    @Test
    fun noticeSectionsOfAShortText() {
        val text = "App\nCopyright me\n\nTitle\n\nIntro:\n- one\n- two\n\nIn the source tree:\n- x\n"
        assertEquals(
            listOf(LegalText.Section(null, listOf("App\nCopyright me")), LegalText.Section("Title", listOf("Intro:", "one", "two"))),
            LegalText.noticeSections(text),
        )
    }
}
