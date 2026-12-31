package com.fahadali.onemusic.tags

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import org.robolectric.shadows.ShadowContentResolver

/** The phone's media store in a test: every song in it is the file [song] gives, opened in the [mode] asked for or another. */
class SongFiles(private val song: () -> File, private val mode: (String) -> String) : ContentProvider() {

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(song(), ParcelFileDescriptor.parseMode(mode(mode)))

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        fun install(mode: (String) -> String = { it }, song: () -> File) {
            val provider = SongFiles(song, mode)
            provider.attachInfo(ApplicationProvider.getApplicationContext(), ProviderInfo().apply { authority = "media" })
            ShadowContentResolver.registerProviderInternal("media", provider)
        }

        /** Files opened by [descriptor]: held on to, since whoever was given the descriptor closes it. */
        private val given = mutableListOf<RandomAccessFile>()

        /** What `dup().detachFd()` gives on a phone, which the test runtime leaves out. */
        fun descriptor(file: ParcelFileDescriptor): Int {
            val number = FileDescriptor::class.java.getDeclaredField("fd").apply { isAccessible = true }
            // Read and write, as a copy of the app's own always can be.
            val own = RandomAccessFile("/proc/self/fd/${number.getInt(file.fileDescriptor)}", "rw")
            given += own
            return number.getInt(own.fd)
        }
    }
}
