package com.fahadali.onemusic.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The legal texts the app ships are complete and current: the licence list covers exactly the libraries the build packs into the APK
 * (the list of them comes from the build, app/build.gradle.kts runtimeModules), every licence text it names is there, and the
 * in-app copies of NOTICE and LICENSE match the repository's.
 */
class OpenSourceLibrariesTest {

    private val modules: List<Pair<String, String>> by lazy {
        val path = requireNotNull(System.getProperty("onemusic.runtimeModules")) { "run through Gradle: the module list comes from the build" }
        File(path).readLines().filter { it.isNotBlank() }.map { line -> line.substringBefore(':') to line.substringAfter(':') }
    }

    /** Unit tests run in the app module's folder. */
    private val assets = File("src/main/assets")

    @Test
    fun everyLibraryInTheApkIsListed() {
        assertTrue("no modules read", modules.isNotEmpty())
        val missing = modules.filter { (g, m) -> OpenSourceLibraries.all.none { it.covers(g, m) } }
        assertEquals("libraries in the APK without an entry in OpenSourceLibraries (and NOTICE)", emptyList<Pair<String, String>>(), missing)
    }

    @Test
    fun everyListedLibraryIsInTheApk() {
        val stale = OpenSourceLibraries.all.filter { lib ->
            val inModules = modules.any { (g, m) -> lib.covers(g, m) }
            val inFiles = lib.files.isNotEmpty() && lib.files.all { File("src/main", it).isFile }
            !inModules && !inFiles
        }.map { it.name }
        assertEquals("entries for libraries the APK no longer holds", emptyList<String>(), stale)
        for (lib in OpenSourceLibraries.all) for (file in lib.files) assertTrue("missing src/main/$file (${lib.name})", File("src/main", file).isFile)
    }

    /** The app's own fonts and font resources: each one is listed, so its licence is shown. */
    @Test
    fun everyFontTheAppCarriesIsListed() {
        val listed = OpenSourceLibraries.all.flatMap { it.files }.toSet()
        val fonts = File("src/main").walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf", "ttc", "otc") }
            .map { it.relativeTo(File("src/main")).invariantSeparatorsPath }
            .toList()
        assertTrue("no fonts found", fonts.isNotEmpty())
        assertEquals("fonts without an entry in OpenSourceLibraries (and NOTICE)", emptyList<String>(), fonts.filter { it !in listed })
    }

    @Test
    fun everyLicenceTextIsShipped() {
        val texts = OpenSourceLibraries.all.map { it.text } + OpenSourceLibraries.GPL_TEXT
        for (text in texts.distinct()) {
            val file = File(assets, LegalText.licence(text))
            assertTrue("missing $file", file.isFile && file.length() > 0)
        }
        assertEquals(OpenSourceLibraries.all.size, OpenSourceLibraries.all.map { it.name }.distinct().size)
    }

    @Test
    fun inAppCopiesMatchTheRepository() {
        assertEquals(File("../NOTICE").readText(), File(assets, LegalText.NOTICE).readText())
        assertEquals(File("../LICENSE").readText(), File(assets, LegalText.licence(OpenSourceLibraries.GPL_TEXT)).readText())
    }

    @Test
    fun patternsMatchWholeNamesOrPrefixes() {
        val lib = OpenSourceLibraries.Library("x", "y", OpenSourceLibraries.Licence.MIT, "t", listOf("a.b*:c", "d:e*"))
        assertTrue(lib.covers("a.b", "c"))
        assertTrue(lib.covers("a.bc", "c"))
        assertTrue(lib.covers("d", "e-f"))
        assertTrue(!lib.covers("a.b", "cd"))
        assertTrue(!lib.covers("dd", "e"))
    }
}
