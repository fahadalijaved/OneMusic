package com.fahadali.onemusic.report

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What a problem report holds, and what must never be in it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ProblemReportTest {

    private val before = Thread.getDefaultUncaughtExceptionHandler()

    @After
    fun back() = Thread.setDefaultUncaughtExceptionHandler(before)

    private fun text() = runBlocking { ProblemReport.text(Screens.app()) }

    @Test
    fun `it names the version, the phone and the settings that were changed`() {
        Screens.prepare()
        val settings = Screens.app().graph.settings
        settings[Keys.SKIP_SILENCE] = true
        settings[Keys.PARTY_SERVER] = "https://my.own.server/secret"
        settings[Keys.HIDDEN_FOLDERS] = listOf("/storage/emulated/0/Private")
        val said = text()
        assertTrue(said, said.startsWith("OneMusic ${BuildConfig.VERSION_NAME}"))
        assertTrue(said, "${Keys.SKIP_SILENCE.name}=true" in said)
        assertFalse("nothing typed", "my.own.server" in said)
        assertFalse("no folders", "Private" in said)
    }

    @Test
    fun `addresses, e-mails and keys do not travel with the messages`() {
        TrackLog.w("OM/Test", "failed https://rr3---sn-x.googlevideo.com/videoplayback?expire=1&ip=10.0.0.7&sig=abc for some.body@example.com")
        TrackLog.w("OM/Test", "token ya29a0AfH6SMBx1234567890abcdefghijklmnopqrstuvwxyz end")
        val said = text()
        assertTrue(said, "https://rr3---sn-x.googlevideo.com/…" in said)
        for (secret in listOf("10.0.0.7", "some.body", "example.com", "ya29a0")) assertFalse(secret, secret in said)
        assertTrue("the rest is there", "end" in said)
    }

    @Test
    fun `class names and song ids stay readable`() {
        val line = "at com.fahadali.onemusic.engine.playback.video.VideoStreamsAndSomethingLonger2.invokeSuspend(VideoStreams.kt:120) dQw4w9WgXcQ"
        assertEquals(line, ProblemReport.clean(line))
    }

    @Test
    fun `a crash is kept, handed on, and stands in the report`() {
        var handedOn: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, e -> handedOn = e }
        CrashKeeper.install(Screens.app())
        val crash = IllegalStateException("broken on purpose, by some.body@example.com")
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), crash)
        assertEquals("Android still hears of it", crash, handedOn)
        val said = text()
        assertTrue(said, "Last crash:" in said && "broken on purpose" in said && "ProblemReportTest" in said)
        assertFalse("some.body" in said)
        File(Screens.app().noBackupFilesDir, "last_crash.txt").delete()
    }

    @Test
    fun `the form on GitHub gets the version and the phone`() {
        val to = ProblemReport.onGitHub().data!!
        assertEquals("github.com", to.host)
        assertEquals(BuildConfig.VERSION_NAME, to.getQueryParameter("version"))
        assertEquals("bug_report.yml", to.getQueryParameter("template"))
        assertTrue(to.getQueryParameter("phone")!!.contains("Android"))
    }
}
