package com.fahadali.onemusic

import com.fahadali.onemusic.engine.download.tag.LyricsRetag
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.widget.WidgetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Backups and phone-to-phone transfers leave out the phone's own state (first run, permission answers) and the web pages' folder
 * (the sign-in page's cookie jar): every backup rule file excludes exactly those two, in each of its sections, and the manifest uses
 * both files.
 */
class BackupRulesTest {

    private val excluded = "${SettingsStore.DEVICE_FILE}.xml"

    private fun excludes(file: String, section: String?): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/$file"))
        val parent = if (section == null) doc.documentElement else doc.getElementsByTagName(section).item(0) ?: error("no <$section> in $file")
        val nodes = (parent as org.w3c.dom.Element).getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }
    }

    private val expected = listOf(
        "sharedpref:$excluded", "root:app_webview/", "file:downloads/", "file:${LyricsRetag.FILE_NAME}", "file:song-edit/", "sharedpref:${WidgetStore.FILE}.xml",
    )

    /**
     * Also the downloads (songs, partials, their records): far too big to back up, and downloaded again instead; the journal of adding
     * lyrics to downloads (this phone's files, mid-rewrite); the pictures of songs being edited; and the widgets' prefs (this phone's
     * widget ids). The lyrics choices
     * (filesDir/lyrics/choices.json) are backed up.
     */
    @Test
    fun deviceStateAndThePagesCookieJarAreLeftOutOfEveryBackup() {
        assertEquals(expected, excludes("data_extraction_rules.xml", "cloud-backup"))
        assertEquals(expected, excludes("data_extraction_rules.xml", "device-transfer"))
        assertEquals(expected, excludes("backup_rules.xml", null))
    }

    @Test
    fun theLyricsChoicesAreBackedUpButTheRetagJournalIsNot() {
        val all = excludes("data_extraction_rules.xml", "cloud-backup")
        assertTrue(all.none { it.startsWith("file:lyrics/choices") || it == "file:lyrics/" })
        assertTrue("file:lyrics/retag.json" in all)
    }

    @Test
    fun theManifestUsesTheRules() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
    }
}
