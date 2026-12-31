package com.fahadali.onemusic.runtime

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkMonitor
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.RuntimeState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A process started with no network at all is offline from the start: Android sends the network callback nothing in that case. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NetworkMonitorTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun startingWithNoNetworkIsOffline() {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(false)
        val runtime = RuntimeState()
        NetworkMonitor.start(context, runtime)
        assertEquals(NetworkState.OFFLINE, runtime[NETWORK_STATE])
    }

    @Test
    fun startingWithANetworkWaitsForItsReport() {
        val runtime = RuntimeState()
        NetworkMonitor.start(context, runtime)
        assertEquals("until the callback says otherwise", NetworkState.UNMETERED, runtime[NETWORK_STATE])
    }
}
