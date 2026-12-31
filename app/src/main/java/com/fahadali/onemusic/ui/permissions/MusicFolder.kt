package com.fahadali.onemusic.ui.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Writing into the phone's shared folders (Music, Pictures) on Android 8 and 9, which takes a permission; later versions let an app add
 * its own files without one. Android gives it without a prompt when the phone's music may already be read.
 */
object MusicFolder {
    private const val KEY = "onemusic.shared.folders"

    fun writable(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Runs [then] once it is known whether the folders can be written: at once, or after Android's answer (which may be no). */
    fun ask(activity: ComponentActivity, then: () -> Unit) {
        if (writable(activity)) return then()
        var launcher: ActivityResultLauncher<String>? = null
        launcher = activity.activityResultRegistry.register(KEY, ActivityResultContracts.RequestPermission()) {
            launcher?.unregister()
            then()
        }
        launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}
