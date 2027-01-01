package com.fahadali.onemusic.ui.spotify

import android.content.Intent
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.SettingsActivity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SoloistTest {
    @Test fun settingsAndPairing() {
        Screens.prepare()
        val app = Screens.app()
        val settings = SettingsActivity.intent(app, SettingsActivity.Page.SPOTIFY)
        ActivityScenario.launch<SettingsActivity>(settings).use { scenario ->
            scenario.onActivity { a ->
                val list = a.findViewById<RecyclerView>(androidx.preference.R.id.recycler_view)
                assertTrue(Screens.settleUntil { a.getString(R.string.soloist_title) in Screens.texts(list) })
            }
        }
        ActivityScenario.launch<SoloistActivity>(Intent(app, SoloistActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                val list = a.findViewById<RecyclerView>(androidx.preference.R.id.recycler_view)
                fun shows(id: Int) = assertTrue(Screens.settleUntil { a.getString(id) in Screens.texts(list) })
                shows(R.string.soloist_download)
                if (System.getProperty("screens.out") != null) Screens.shot(a, "soloist")
                SoloistSetup.state.value = SoloistSetup.State(running = true, player = ConnectPlayer())
                shows(R.string.soloist_discovering)
                assertFalse(a.getString(R.string.soloist_open) in Screens.texts(list))
                SoloistSetup.state.value = SoloistSetup.state.value.copy(discovery = SoloistDiscovery.State(failed = true))
                shows(R.string.soloist_discovery_failed)
                SoloistSetup.state.value = SoloistSetup.state.value.copy(discovery = SoloistDiscovery.State(name = "OneMusic (2)"))
                assertTrue(Screens.settleUntil {
                    a.getString(R.string.soloist_available, "OneMusic (2)") in Screens.texts(list)
                })
                shows(R.string.soloist_open)
                assertFalse(a.getString(R.string.soloist_play) in Screens.texts(list))
                SoloistSetup.state.value = SoloistSetup.State(running = true, player = ConnectPlayer(true, true, true, "Test"))
                shows(R.string.soloist_pause)
                shows(R.string.soloist_stop)
                SoloistSetup.state.value = SoloistSetup.State()
            }
        }
    }

    @Test fun receiverHandoff() {
        val waiting = ConnectPlayer().event(JSONObject("""{"type":"auth_state","logged_in":true,"is_active":false}"""))
        assertTrue(waiting.paired)
        assertFalse(waiting.active)
        val active = waiting.event(JSONObject("""{"type":"playback_state","is_active":true,"status":"playing",
            "item":{"decorations":{"identity":{"name":"Track"}}}}"""))
        assertTrue(active.paired && active.active && active.playing)
        assertEquals("Track", active.title)
        assertFalse(active.event(JSONObject("""{"type":"device_changed","is_active":false}""")).active)
        assertEquals(ConnectPlayer(), active.event(JSONObject("""{"type":"auth_state","logged_in":false}""")))
    }

    @Test fun parseColouredPairingAnnouncements() {
        val reset = "\u001b[0m"
        val line = "\u001b[1;32mStarted ZeroConf service on port 16234 path "
        assertEquals(SoloistDiscovery.Endpoint(16234, "/zc"), SoloistDiscovery.parse("${line}/zc$reset"))
        assertEquals(SoloistDiscovery.Endpoint(16234, "zc"), SoloistDiscovery.parse("${line}zc$reset"))
        assertNull(SoloistDiscovery.parse("${line}//other-host"))
        assertNull(SoloistDiscovery.parse("${line}/zc\u0001"))
        assertNull(SoloistDiscovery.parse(line + "/".repeat(250)))
    }

    @Test fun onlyAdvertiseThePairingPortAndPath() {
        assertNull(SoloistDiscovery.parse("websocket server listening on 127.0.0.1:12345"))
        assertNull(SoloistDiscovery.parse("ZeroConf service on port 70000 path /bad"))
        assertNull(SoloistDiscovery.parse("ZeroConf service on port 1045 path http://example.com"))
        val endpoint = requireNotNull(SoloistDiscovery.parse("INFO Started ZeroConf service on port 18421 path /zc"))
        val info = SoloistDiscovery.service(endpoint)
        assertEquals("OneMusic", info.serviceName)
        assertEquals("_spotify-connect._tcp", info.serviceType)
        assertEquals(18421, info.port)
        assertEquals("/zc", String(info.attributes.getValue("CPath")))
        assertEquals("1.0", String(info.attributes.getValue("VERSION")))
        assertEquals("SP", String(info.attributes.getValue("Stack")))
        var reported: SoloistDiscovery.State? = null
        val discovery = SoloistDiscovery(null) { reported = it }
        discovery.advertise(endpoint)
        assertTrue(reported?.failed == true)
        discovery.close()
        reported = null
        discovery.advertise(endpoint)
        assertNull(reported)
    }

    @Test fun boundedPackets() {
        val packet = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put("SQPCA".toByteArray()).putInt(8, 8192).array()
        assertEquals(8192, SoloistAudio.packetLength(packet))
        packet[11] = 1
        assertThrows(IllegalArgumentException::class.java) { SoloistAudio.packetLength(packet) }
        packet[11] = 0
        packet[0] = 0
        assertThrows(IllegalArgumentException::class.java) { SoloistAudio.packetLength(packet) }
    }

    @Test fun noConcurrentSetups() {
        SoloistSetup.state.value = SoloistSetup.State()
        assertTrue(SoloistSetup.reserve(SoloistSetup.State(busy = true)))
        assertFalse(SoloistSetup.reserve(SoloistSetup.State(running = true)))
        SoloistSetup.state.value = SoloistSetup.State()
    }

    @Test fun extractOnlyTheExpectedFile() {
        val header = ByteArray(512)
        "soloist".toByteArray().copyInto(header)
        "00000000003".toByteArray().copyInto(header, 124)
        val out = File(Screens.app().cacheDir, "probe")
        SoloistSetup.extract((header + "abc".toByteArray()).inputStream(), out)
        assertTrue(SoloistSetup.matches(out, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
        assertThrows(java.io.EOFException::class.java) { SoloistSetup.extract(header.inputStream(), out) }
        val archive = File("build/soloist-audit/official.tar.gz")
        if (archive.exists()) {
            GZIPInputStream(archive.inputStream()).use { SoloistSetup.extract(it, out) }
            assertTrue(SoloistSetup.matches(out, "c362ab5a18412ec92fd1aa17cfb749f5676951709ac26ed2174c2fa5987af1db"))
        }
    }
}
