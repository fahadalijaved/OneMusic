package com.fahadali.onemusic.engine.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import com.fahadali.onemusic.engine.model.Song

/**
 * [LocalLibrary]'s songs from the phone's MediaStore ([LocalTracks]). Change notifications arrive on a background thread of their
 * own, never on the main thread.
 */
class MediaStoreReader(context: Context) : LocalLibrary.Reader {

    private val app = context.applicationContext

    override fun hasAccess(): Boolean {
        val permission =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        return app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    /** MediaStore's version (it changes when its database is rebuilt) and every external volume's generation. */
    override fun generation(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val volumes = MediaStore.getExternalVolumeNames(app).sorted()
            MediaStore.getVersion(app) + volumes.joinToString("") { ";$it=" + MediaStore.getGeneration(app, it) }
        }.getOrNull()
    }

    override suspend fun read(options: LocalTracks.Options): List<Song> = LocalTracks.load(app, options)

    override suspend fun present(ids: Collection<Long>): Set<Long> = LocalTracks.present(app, ids, hasAccess())

    override fun observe(onChange: () -> Unit): AutoCloseable {
        val notify = onChange
        val thread = HandlerThread("OneMusicLibraryWatch").apply { start() }
        val observer = object : ContentObserver(Handler(thread.looper)) {
            override fun onChange(selfChange: Boolean) = notify()
        }
        app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        return AutoCloseable {
            app.contentResolver.unregisterContentObserver(observer)
            thread.quitSafely()
        }
    }
}
