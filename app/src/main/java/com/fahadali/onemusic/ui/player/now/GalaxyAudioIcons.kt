package com.fahadali.onemusic.ui.player.now

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.os.Build
import com.fahadali.onemusic.R
import java.util.UUID

/** Resolve Samsung's model ID first, then fall back to a recognisable name. */
internal object GalaxyAudioIcons {
    private val prefix = Regex("""(?:\bgalaxy|^\s*(?:samsung)?|['’]s\s+)\s*buds[\s_-]*""", RegexOption.IGNORE_CASE)
    private val model = Regex("""(4|3|2|pro|core|fe|live|on|plus|\+|1)(?:[\s_-]*(pro|fe))?(?![a-z0-9])""")
    private val iconX = Regex("""\bgear[\s_-]*icon[\s_-]*x\b""", RegexOption.IGNORE_CASE)

    // Samsung's model/colour service UUID ends with a 16-bit device ID, in display order.
    // References: GalaxyBudsClient/Model/{Specifications/DeviceSpecHelper,Constants}.cs
    private const val MODEL_PREFIX = "d908aab5-7a90-4cbe-8641-86a553db"

    internal fun forService(uuid: UUID): Int? {
        val value = uuid.toString()
        if (!value.startsWith(MODEL_PREFIX)) return null
        return when (value.takeLast(4).toInt(16)) {
            in 257..266, 14336 -> R.drawable.ic_output_buds // Buds and Buds+
            in 278..284 -> R.drawable.ic_output_buds_live
            in 298..301 -> R.drawable.ic_output_buds_pro
            in 313..321, 14337 -> R.drawable.ic_output_buds2
            322, 323, 330, 331 -> R.drawable.ic_output_buds // Core and FE
            in 325..328 -> R.drawable.ic_output_buds2_pro
            333, 334, 340, 341, 347, 348 -> R.drawable.ic_output_buds3 // 3, 3 Pro and 3 FE
            355, 356, in 359..361 -> R.drawable.ic_output_buds4 // 4 and 4 Pro
            in 363..365 -> R.drawable.ic_output_buds_on
            else -> null
        }
    }

    /** Read only the selected audio port's cached services. Never probe other paired devices or start discovery. */
    fun forDevice(context: Context, port: AudioDeviceInfo): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return null
        val address = port.address.orEmpty().uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(address) || address == "02:00:00:00:00:00" || address == "00:00:00:00:00:00") return null
        return try {
            val device = context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address) ?: return null
            device.uuids?.firstNotNullOfOrNull { forService(it.uuid) } ?: device.name?.let(::forName)
        } catch (_: SecurityException) {
            null // Permission was revoked while reading the route.
        }
    }

    fun forName(name: String): Int? {
        if (iconX.containsMatchIn(name)) return R.drawable.ic_output_gear_iconx
        val start = prefix.find(name) ?: return null
        val suffix = name.substring(start.range.last + 1).lowercase()
        if (suffix.isEmpty() || suffix.startsWith('(')) return R.drawable.ic_output_buds
        val match = model.matchAt(suffix, 0) ?: return null
        return when (match.groupValues[1]) {
            "4" -> R.drawable.ic_output_buds4
            "3" -> R.drawable.ic_output_buds3
            "2" -> if (match.groupValues[2] == "pro") R.drawable.ic_output_buds2_pro else R.drawable.ic_output_buds2
            "pro" -> R.drawable.ic_output_buds_pro
            "live" -> R.drawable.ic_output_buds_live
            "on" -> R.drawable.ic_output_buds_on
            "1", "plus", "+", "core", "fe" -> R.drawable.ic_output_buds
            else -> null
        }
    }
}
