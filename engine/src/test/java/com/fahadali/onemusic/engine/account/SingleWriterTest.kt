package com.fahadali.onemusic.engine.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The YouTube session is changed in one place: [AccountManager] (through its [YouTubeSession.Live]). A second writer of the cookie, the
 * channel or the page scope could sign one account's requests with another's identity, so the sources are searched for them.
 */
class SingleWriterTest {

    /** The engine's and the app's main sources (the tests run in the engine's folder). */
    private val sources: List<File> = listOf(File("src/main/java"), File("../app/src/main/java"))
        .filter { it.isDirectory }
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    private fun writersOf(pattern: Regex): Set<String> =
        sources.filter { file -> file.readLines().any { line -> !line.trimStart().startsWith("*") && pattern.containsMatchIn(line) } }
            .map { it.name }
            .toSet()

    @Test
    fun theSourcesAreThere() {
        assertTrue(sources.any { it.name == "AccountManager.kt" })
        assertTrue(sources.any { it.name == "AppGraph.kt" })
    }

    @Test
    fun onlyTheAccountManagerSetsTheCookie() {
        assertEquals(setOf("AccountManager.kt"), writersOf(Regex("""\bInnertube\.cookie\s*=(?!=)""")))
    }

    @Test
    fun onlyTheAccountManagerChangesTheScopeAndTheChannel() {
        assertEquals(setOf("AccountManager.kt"), writersOf(Regex("""\bInnertube\.(adoptSessionScope|selectChannel)\(""")))
    }

    @Test
    fun onlyTheAccountManagerTellsTheResolverTheSessionChanged() {
        assertEquals(setOf("AccountManager.kt"), writersOf(Regex("""\bStreamResolver\.onSessionChanged\(""")))
    }
}
