package com.fahadali.onemusic.party

import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.party.PartyInvite
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.open.OpenMusicActivity
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.ListenTogetherFragment
import com.fahadali.onemusic.ui.settings.QrReader
import com.fahadali.onemusic.ui.settings.ScanInviteActivity
import com.fahadali.onemusic.ui.settings.SessionCodePreference
import com.fahadali.onemusic.ui.settings.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.Random

/** An invitation to listen together: the QR code on one phone, read by the camera of another, and the link that opens the app. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class InviteTest {
    private val invite = PartyInvite("K7M2QX", "a-rather-long-name-for-a-server.run.example-tunnel.link")
    private val settings get() = Screens.app().graph.settings

    /**
     * What the scanner makes of half a second of a camera's pictures of [code]: some of each, turned by [degrees], over a grey table, with
     * the noise of a dark room and the tremble of a hand.
     */
    private fun scanned(code: Bitmap, degrees: Float, part: Float): String? {
        val w = 1280
        val h = 720
        val stride = w + 64
        val random = Random(7)
        val reader = QrReader()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        return (1..8).firstNotNullOfOrNull {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(90, 90, 96))
            val size = h * part * (1 + 0.02f * random.nextFloat())
            val room = size * 0.115f
            canvas.translate(w * 0.45f + 6 * random.nextFloat(), h * 0.51f + 6 * random.nextFloat())
            canvas.rotate(degrees + 3 * random.nextFloat() - 1.5f)
            canvas.drawRect(-size / 2 - room, -size / 2 - room, size / 2 + room, size / 2 + room, Paint().apply { color = Color.rgb(225, 228, 235) })
            val place = Matrix().apply { setScale(size / code.width, size / code.height); postTranslate(-size / 2, -size / 2) }
            canvas.drawBitmap(code, place, Paint(Paint.FILTER_BITMAP_FLAG))
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val light = ByteArray(stride * h)
            for (y in 0 until h) for (x in 0 until w) {
                val p = pixels[y * w + x]
                val l = (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10 + (random.nextGaussian() * 12).toInt()
                light[y * stride + x] = l.coerceIn(0, 255).toByte()
            }
            reader.read(light, stride, w, h)
        }
    }

    @Test
    fun askedByTheServerWhetherItIsStillThereThePhoneAnswers() {
        Screens.prepare()
        val session = FakeSession.of("Sara", "Omar")
        Screens.settle(1_500)
        val before = session.said.size
        session.tells("""{"t":"ping"}""")
        assertEquals("one answer, between its own readings of the clock", before + 1, session.said.size)
    }

    @Test
    fun theCameraReadsTheCodeTheOtherPhoneShows() {
        Screens.prepare()
        val code = SessionCodePreference.qrOf(Screens.app(), invite.link!!)!!
        // 0.55: the largest that fits the picture whichever way it is turned.
        for (part in listOf(0.35f, 0.45f, 0.55f)) for (degrees in listOf(0f, 4f, 12f, 25f, 45f, 90f, 200f)) {
            assertEquals("turned $degrees, $part of the picture", invite.link, scanned(code, degrees, part))
        }
        assertEquals("as large as it goes", invite, PartyInvite.read(scanned(code, 0f, 0.8f)!!))
        assertNull(scanned(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888), 0f, 0.5f))
    }

    @Test
    fun theScannerClosesWithAnInvitationAndLooksOnAfterAnythingElse() {
        Screens.prepare()
        val a = Robolectric.buildActivity(ScanInviteActivity::class.java).setup().get()
        Screens.settle(300)
        a.found("https://example.com/menu")
        assertFalse(a.isFinishing)
        assertEquals(a.getString(R.string.listen_together_scan_other), a.findViewById<TextView>(R.id.scan_guide).text.toString())
        a.found(invite.link!!)
        assertTrue(a.isFinishing)
        assertEquals(invite, ScanInviteActivity.Contract.parseResult(shadowOf(a).resultCode, shadowOf(a).resultIntent))
        assertNull(ScanInviteActivity.Contract.parseResult(android.app.Activity.RESULT_CANCELED, null))
    }

    @Test
    fun aLinkFromTheServersPageOpensListenTogether() {
        Screens.prepare()
        val app = Screens.app()
        // The page's button, and the link itself, which Android gives to the app that its server names.
        val own = PartyInvite("K7M2QX", app.graph.ownPartyServer).link!!
        for (link in listOf("onemusic://music.example.com/join/K7M2QX", own)) {
            val asked = Intent(Intent.ACTION_VIEW, Uri.parse(link))
            val takes = app.packageManager.queryIntentActivities(Intent(asked).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName), 0)
            assertEquals(listOf(OpenMusicActivity::class.java.name), takes.map { it.activityInfo.name })
            val a = Robolectric.buildActivity(OpenMusicActivity::class.java, asked).create().get()
            val opened = shadowOf(a).nextStartedActivity
            assertEquals(SettingsActivity::class.java.name, opened.component?.className)
            assertEquals(SettingsActivity.Page.LISTEN_TOGETHER.name, opened.getStringExtra(SettingsActivity.EXTRA_PAGE))
            assertEquals(link, opened.getStringExtra(ListenTogetherFragment.EXTRA_INVITE))
            assertTrue(a.isFinishing)
        }
    }

    /** Opens the page with [link], with [session] as whatever server it names. */
    private fun invited(link: String, session: () -> FakeSession, test: (SettingsActivity, FakeSession, AlertDialog?) -> Unit) {
        Screens.prepare()
        ShadowDialog.reset()
        val fake = session()
        settings[Keys.PARTY_SERVER] = "mine.example.com"
        val intent = SettingsActivity.intent(Screens.app(), SettingsActivity.Page.LISTEN_TOGETHER).putExtra(ListenTogetherFragment.EXTRA_INVITE, link)
        ActivityScenario.launch<SettingsActivity>(intent).use { sc ->
            sc.onActivity { a ->
                Screens.settle(600)
                test(a, fake, ShadowDialog.getLatestDialog()?.takeIf { it.isShowing } as AlertDialog?)
            }
        }
    }

    private fun waitFor(what: String, met: () -> Boolean) {
        repeat(40) { if (!met()) Screens.settle(100) }
        assertTrue(what, met())
    }

    private fun AlertDialog.tap(button: Int) {
        getButton(button).performClick()
        Screens.settle(300)
    }

    private val welcome = """{"t":"welcome","v":1,"code":"K7M2QX","you":"m1","token":"t","members":[{"id":"m0","name":"Omar","host":true,
        "connected":true,"away":false},{"id":"m1","name":"Sara","host":false,"connected":true,"away":false}],"locked":false,"now":1,
        "playback":{"seq":0,"track":null,"playing":false,"starting":false,"pos":0,"at":0},"queue":{"seq":0,"items":[]}}"""

    @Test
    fun aLinkIsJoinedOnItsOwnServerOnceTheListenerSaysSo() = invited(invite.link!!, { FakeSession(welcome) }) { a, session, dialog ->
        val party = a.graph.party
        assertFalse("nothing before the answer", party.state.value.inParty || session.said.isNotEmpty())
        assertEquals("mine.example.com", settings[Keys.PARTY_SERVER])
        assertTrue(dialog!!.findViewById<TextView>(android.R.id.message)!!.text.contains(invite.server))
        dialog.tap(DialogInterface.BUTTON_POSITIVE)
        waitFor("in the session") { party.state.value.inParty }
        assertTrue(session.said.first(), session.said.first().contains("\"join\"") && session.said.first().contains("K7M2QX"))
        assertEquals(invite.server, settings[Keys.PARTY_SERVER])
        assertNull("answered for good", a.intent.getStringExtra(ListenTogetherFragment.EXTRA_INVITE))
    }

    @Test
    fun anInvitationThatHasEndedLeavesTheServerAsItWas() =
        invited(invite.link!!, { FakeSession("""{"t":"error","error":"no_session","last":true}""") }) { a, session, dialog ->
            dialog!!.tap(DialogInterface.BUTTON_POSITIVE)
            waitFor("asked") { session.said.isNotEmpty() }
            waitFor("as before") { settings[Keys.PARTY_SERVER] == "mine.example.com" }
            assertFalse(a.graph.party.state.value.inParty)
        }

    @Test
    fun declinedOrNoInvitationNothingHappens() {
        invited(invite.link!!, { FakeSession(welcome) }) { a, session, dialog ->
            dialog!!.tap(DialogInterface.BUTTON_NEGATIVE)
            Screens.settle(300)
            assertTrue(session.said.isEmpty())
            assertEquals("mine.example.com", settings[Keys.PARTY_SERVER])
            assertNull(a.intent.getStringExtra(ListenTogetherFragment.EXTRA_INVITE))
        }
        invited("onemusic://music.example.com/join/", { FakeSession(welcome) }) { _, session, dialog ->
            assertNull(dialog)
            assertTrue(session.said.isEmpty())
        }
    }

    @Test
    fun theInvitationToTheSessionThisPhoneIsInAsksNothing() =
        invited(invite.link!!, { FakeSession.of("Sara", "Omar") }) { a, _, dialog ->
            assertNull(dialog)
            assertTrue(a.graph.party.state.value.inParty)
        }

    /** [then] with [server] as the app's own. */
    private fun ownServer(server: String, then: () -> Unit) {
        val graph = Screens.app().graph
        val before = graph.ownPartyServer
        graph.ownPartyServer = server
        try { then() } finally { graph.ownPartyServer = before }
    }

    /** Someone invited by a friend has no server of their own: scanning works, and so does the link in place of the code. */
    @Test
    fun withoutAServerTheLinkDoesWhatACodeAloneCannot() {
        Screens.prepare()
        ShadowDialog.reset()
        val session = FakeSession(welcome)
        settings[Keys.PARTY_SERVER] = ""
        ownServer("") {
            ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.LISTEN_TOGETHER)).use { sc ->
                sc.onActivity { a ->
                    Screens.settle(500)
                    val page = a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat
                    fun row(key: String) = page.findPreference<Preference>(key)!!
                    assertTrue(row("scan").isEnabled)
                    row("join").performClick()
                    Screens.settle(400)
                    val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                    val field = dialog.findViewById<EditText>(R.id.name_field)!!
                    field.setText(invite.link)
                    dialog.tap(DialogInterface.BUTTON_POSITIVE)
                    waitFor("in the session") { a.graph.party.state.value.inParty }
                    assertTrue(session.said.first().contains("K7M2QX"))
                    assertEquals(invite.server, settings[Keys.PARTY_SERVER])
                }
            }
        }
    }

    /** With a server of the app's own nothing has to be set, and an invitation to that one leaves nothing set. */
    @Test
    fun theAppsOwnServerIsUsedWhereNoneIsSet() {
        Screens.prepare()
        ShadowDialog.reset()
        val graph = Screens.app().graph
        val session = FakeSession(welcome)
        settings[Keys.PARTY_SERVER] = ""
        ownServer(invite.server) {
            assertEquals(invite.server, graph.partyServer)
            ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.LISTEN_TOGETHER)).use { sc ->
                sc.onActivity { a ->
                    Screens.settle(500)
                    val page = a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat
                    fun row(key: String) = page.findPreference<Preference>(key)!!
                    assertEquals(a.getString(R.string.listen_together_server_own), row("server").summary)
                    row("join").performClick()
                    Screens.settle(400)
                    val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                    dialog.findViewById<EditText>(R.id.name_field)!!.setText(invite.link)
                    dialog.tap(DialogInterface.BUTTON_POSITIVE)
                    waitFor("in the session") { a.graph.party.state.value.inParty }
                    assertTrue(session.said.first().contains("K7M2QX"))
                    assertEquals("", settings[Keys.PARTY_SERVER])
                    assertEquals(invite.link, PartyInvite("K7M2QX", graph.partyServer).link)
                }
            }
        }
    }
}
