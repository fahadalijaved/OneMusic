package com.fahadali.onemusic.ui.player.now

import android.Manifest
import android.bluetooth.BluetoothManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.ParcelUuid
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.util.ReflectionHelpers

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class GalaxyAudioIconsTest {
    @Test
    fun galaxyBudsFamiliesUseTheMatchingShapeOnBothBluetoothRoutes() {
        val models = mapOf(
            "Sam's Buds4 Pro" to R.drawable.ic_output_buds4,
            "Sam’s Buds4 Pro" to R.drawable.ic_output_buds4,
            "Galaxy Buds4 Pro" to R.drawable.ic_output_buds4,
            "Galaxy Buds 4 Pro (A12B)" to R.drawable.ic_output_buds4,
            "Buds4" to R.drawable.ic_output_buds4,
            "Galaxy Buds3" to R.drawable.ic_output_buds3,
            "Sam’s Galaxy Buds 3 Pro" to R.drawable.ic_output_buds3,
            "Galaxy Buds3 FE" to R.drawable.ic_output_buds3,
            "Galaxy Buds2" to R.drawable.ic_output_buds2,
            "Galaxy Buds2Pro" to R.drawable.ic_output_buds2_pro,
            "BUDS 2 PRO" to R.drawable.ic_output_buds2_pro,
            "Galaxy Buds Core" to R.drawable.ic_output_buds,
            "Galaxy Buds FE" to R.drawable.ic_output_buds,
            "Galaxy Buds On" to R.drawable.ic_output_buds_on,
            "Galaxy Buds Pro" to R.drawable.ic_output_buds_pro,
            "Galaxy Buds Live" to R.drawable.ic_output_buds_live,
            "Galaxy Buds+" to R.drawable.ic_output_buds,
            "Galaxy Buds" to R.drawable.ic_output_buds,
            "Gear IconX (2018)" to R.drawable.ic_output_gear_iconx,
        )
        for ((name, expected) in models) {
            for (type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                val kind = OutputDevices.kindOf(type, name)
                assertEquals(name, Output.Kind.BUDS, kind)
                assertEquals(name, expected, kind?.iconFor(name))
            }
        }
    }

    private fun service(suffix: String) = UUID.fromString("d908aab5-7a90-4cbe-8641-86a553db$suffix")

    @Test
    fun matchesSamsungIdsOnlyInTheirOwnServiceNamespace() {
        val expected = mapOf(
            "0101" to R.drawable.ic_output_buds,
            "0116" to R.drawable.ic_output_buds_live,
            "012a" to R.drawable.ic_output_buds_pro,
            "0139" to R.drawable.ic_output_buds2,
            "0142" to R.drawable.ic_output_buds,
            "0146" to R.drawable.ic_output_buds2_pro,
            "014b" to R.drawable.ic_output_buds,
            "014d" to R.drawable.ic_output_buds3,
            "0154" to R.drawable.ic_output_buds3,
            "015b" to R.drawable.ic_output_buds3,
            "0163" to R.drawable.ic_output_buds4,
            "0167" to R.drawable.ic_output_buds4,
            "0168" to R.drawable.ic_output_buds4,
            "0169" to R.drawable.ic_output_buds4,
            "016b" to R.drawable.ic_output_buds_on,
        )
        for ((suffix, icon) in expected) assertEquals(suffix, icon, GalaxyAudioIcons.forService(service(suffix)))
        assertNull(GalaxyAudioIcons.forService(service("ffff")))
        assertNull(GalaxyAudioIcons.forService(UUID.fromString("0000110b-0000-1000-8000-00805f9b0167")))
    }

    @Test
    fun aRenamedRouteKeepsItsLabelAndUsesOnlyItsOwnDeviceMetadata() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val address = "12:34:56:78:90:AB"
        val device = shadowOf(adapter.getRemoteDevice(address))
        device.setName("Galaxy Buds2")
        val services = arrayOf(ParcelUuid(service("ffff")), ParcelUuid(service("0167")))
        val routes = OutputDevices(app, RuntimeState())
        for (type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET)) {
            val info = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
            val port = ReflectionHelpers.getField<Any>(info, "mPort")
            ReflectionHelpers.setField(port, "mName", "My music")
            ReflectionHelpers.setField(port, "mAddress", address)
            audio.setOutputDevices(listOf(info))
            device.setUuids(services)
            shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            assertEquals(Output.Kind.HEADPHONES.icon, routes.all().single().icon)
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            val route = routes.all().single()
            assertEquals("My music", route.name)
            assertEquals(Output.Kind.BUDS, route.kind)
            assertEquals(R.drawable.ic_output_buds4, route.icon)
            assertEquals(R.drawable.ic_output_buds4, routes.indicator(CastState.Phone).icon)
            ReflectionHelpers.setField(port, "mAddress", "12:34:56:78:90:CD")
            assertEquals(Output.Kind.HEADPHONES.icon, routes.all().single().icon)
            device.setUuids(emptyArray())
            ReflectionHelpers.setField(port, "mAddress", address)
            assertEquals(R.drawable.ic_output_buds2, routes.all().single().icon)
        }
        assertEquals(0, device.fetchUuidsWithSdpCount)
    }

    @Test
    fun unrelatedDevicesAndUnknownModelsKeepTheirGenericIcons() {
        for (name in listOf("AirPods Pro", "Redmi Buds 4 Pro", "Pixel Buds Pro", "Galaxy Buds 30", "Earbuds")) {
            assertNull(name, GalaxyAudioIcons.forName(name))
            assertEquals(name, Output.Kind.BUDS.icon, Output.Kind.BUDS.iconFor(name))
        }
        assertEquals(Output.Kind.TV.icon, Output.Kind.TV.iconFor("Galaxy Buds4 Pro"))
    }
}
