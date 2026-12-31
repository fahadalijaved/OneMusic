package com.fahadali.onemusic.engine.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A TV or speaker on this network that songs can be sent to. [id] is its own, whatever it is called and wherever it is. */
data class CastDevice(val id: String, val name: String, val address: InetAddress, val port: Int, val tv: Boolean) {

    companion object {
        /** What it can do, as a number in its announcement; the first bit says that it has a picture. */
        private const val HAS_PICTURE = 1

        /** The device that announces itself with [about] at [address]. [service] is its name on the network, which nobody chose. */
        fun of(service: String, about: Map<String, String>, address: InetAddress, port: Int) = CastDevice(
            id = about["id"]?.ifBlank { null } ?: service,
            name = about["fn"]?.ifBlank { null } ?: about["md"]?.ifBlank { null } ?: service.substringBefore('-'),
            address = address,
            port = port,
            tv = about["ca"]?.toIntOrNull()?.let { it and HAS_PICTURE != 0 } ?: true,
        )
    }
}

/** The TVs and speakers there are, for as long as somebody looks. */
fun interface CastFinder {
    fun devices(): Flow<List<CastDevice>>
}

/** Asks the network who is there, the way TVs and speakers announce themselves on it. */
class NetworkCastFinder(private val context: Context) : CastFinder {

    override fun devices(): Flow<List<CastDevice>> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val found = sortedMapOf<String, CastDevice>()
        fun tell() {
            trySend(found.values.distinctBy(CastDevice::id).sortedBy { it.name.lowercase() })
        }
        tell()
        if (nsd == null) {
            awaitClose()
            return@callbackFlow
        }

        fun met(info: NsdServiceInfo) {
            val address = addressOf(info) ?: return
            val about = info.attributes.orEmpty().mapValues { (_, value) -> value?.let(::String).orEmpty() }
            found[info.serviceName] = CastDevice.of(info.serviceName, about, address, info.port)
            tell()
        }

        fun lost(name: String) {
            if (found.remove(name) != null) tell()
        }

        val ask = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) Followed(nsd, main, ::met, ::lost) else OneByOne(nsd, main, ::met)
        val looking = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                main.post { ask.meet(info) }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                main.post {
                    ask.forget(info.serviceName)
                    lost(info.serviceName)
                }
            }

            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        val started = runCatching { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, looking) }.isSuccess
        awaitClose {
            if (started) runCatching { nsd.stopServiceDiscovery(looking) }
            ask.stop()
        }
    }

    /** Finds out where somebody is who has said that they are there. */
    private interface Asking {
        fun meet(info: NsdServiceInfo)
        fun forget(name: String)
        fun stop()
    }

    /** Android 14 and later: everybody is followed at once, wherever they move. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private class Followed(private val nsd: NsdManager, main: Handler, private val met: (NsdServiceInfo) -> Unit, private val lost: (String) -> Unit) : Asking {
        private val onMain = Executor { main.post(it) }
        private val following = HashMap<String, NsdManager.ServiceInfoCallback>()

        override fun meet(info: NsdServiceInfo) {
            if (info.serviceName in following) return
            val follow = object : NsdManager.ServiceInfoCallback {
                override fun onServiceUpdated(info: NsdServiceInfo) = met(info)
                override fun onServiceLost() = lost(info.serviceName)
                override fun onServiceInfoCallbackRegistrationFailed(error: Int) {
                    following.remove(info.serviceName)
                }

                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            following[info.serviceName] = follow
            runCatching { nsd.registerServiceInfoCallback(info, onMain, follow) }.onFailure { following.remove(info.serviceName) }
        }

        override fun forget(name: String) {
            following.remove(name)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        }

        override fun stop() = following.keys.toList().forEach(::forget)
    }

    /** Before that Android asks for one at a time, and refuses a second question meanwhile. */
    @Suppress("DEPRECATION")
    private class OneByOne(private val nsd: NsdManager, private val main: Handler, private val met: (NsdServiceInfo) -> Unit) : Asking {
        private val waiting = ArrayDeque<NsdServiceInfo>()
        private var busy = false
        private var stopped = false

        override fun meet(info: NsdServiceInfo) {
            waiting += info
            next()
        }

        private fun next() {
            if (busy || stopped) return
            val info = waiting.removeFirstOrNull() ?: return
            busy = true
            val answer = object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) = done { met(info) }
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = done {}
            }
            runCatching { nsd.resolveService(info, answer) }.onFailure { busy = false }
        }

        private fun done(then: () -> Unit) {
            main.post {
                busy = false
                if (!stopped) then()
                next()
            }
        }

        override fun forget(name: String) {
            waiting.removeAll { it.serviceName == name }
        }

        override fun stop() {
            stopped = true
            waiting.clear()
        }
    }

    private companion object {
        const val SERVICE = "_googlecast._tcp."

        /** Where they are, by the older kind of address if there is one: every TV has it, and phones reach it without a word about which network. */
        fun addressOf(info: NsdServiceInfo): InetAddress? {
            @Suppress("DEPRECATION")
            val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) info.hostAddresses else listOfNotNull(info.host)
            return all.firstOrNull { it is java.net.Inet4Address } ?: all.firstOrNull()
        }
    }
}
