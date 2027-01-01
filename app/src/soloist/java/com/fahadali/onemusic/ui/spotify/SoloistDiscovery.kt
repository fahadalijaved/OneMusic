package com.fahadali.onemusic.ui.spotify

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log

/**
 * Announce Soloist's actual pairing endpoint via Android, as Square does in ZeroConf.kt.
 * The Linux runtime may not see the phone's Wi-Fi address. The loopback control port
 * must never be advertised as the pairing endpoint.
 */
internal class SoloistDiscovery(
    private val manager: NsdManager?,
    private val report: (State) -> Unit,
) : AutoCloseable {
    data class State(val name: String? = null, val failed: Boolean = false)
    data class Endpoint(val port: Int, val path: String)

    private var registration: NsdManager.RegistrationListener? = null
    private var endpoint: Endpoint? = null
    private var closed = false

    @Synchronized
    fun advertise(target: Endpoint) {
        if (closed || endpoint == target) return
        withdraw()
        report(State())
        val nsd = manager ?: return report(State(failed = true))
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                synchronized(this@SoloistDiscovery) {
                    if (registration === this) {
                        Log.i(TAG, "Android registered the pairing service")
                        report(State(name = info.serviceName))
                    }
                }
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = failed(this, "Android registration error $code")
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }
        registration = listener
        endpoint = target
        try {
            nsd.registerService(service(target), NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (error: RuntimeException) {
            failed(listener, error.javaClass.simpleName)
        }
    }

    @Synchronized
    private fun failed(listener: NsdManager.RegistrationListener, reason: String) {
        if (registration !== listener) return
        Log.w(TAG, "Registration failed ($reason)")
        registration = null
        endpoint = null
        report(State(failed = true))
    }

    private fun withdraw() {
        val listener = registration ?: return
        registration = null
        endpoint = null
        runCatching { manager?.unregisterService(listener) }
    }

    @Synchronized
    override fun close() {
        closed = true
        withdraw()
    }

    companion object {
        const val NAME = "OneMusic"
        private const val TAG = "OneMusicConnect"
        private val colour = Regex("""\x1B\[[0-9;]*m""")
        private val line = Regex("""ZeroConf service on port (\d{1,5}) path (\S+)""")

        fun parse(message: String): Endpoint? {
            if ("ZeroConf" !in message) return null
            // Soloist uses terminal colour codes even when its output goes to a pipe.
            // A trailing reset belongs to the log, never to the DNS-SD CPath.
            val match = line.find(message.replace(colour, "")) ?: return null
            val port = match.groupValues[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val path = match.groupValues[2]
            // Leave space for the CPath= prefix in a single 255-byte DNS-SD TXT entry.
            if (path.length > 249 || path.any { it !in '!'..'~' } ||
                path.startsWith("//") || ':' in path || '\\' in path) return null
            return Endpoint(port, path)
        }

        fun service(endpoint: Endpoint) = NsdServiceInfo().apply {
            serviceName = NAME
            serviceType = "_spotify-connect._tcp"
            port = endpoint.port
            setAttribute("CPath", endpoint.path)
            setAttribute("VERSION", "1.0")
            setAttribute("Stack", "SP")
        }
    }
}
