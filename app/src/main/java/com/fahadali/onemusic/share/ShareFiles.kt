package com.fahadali.onemusic.share

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * The files a share hands to other apps, and the handing: cacheDir/share holds only the newest card ([PICTURE]) and video ([VIDEO])
 * (each share writes over the last), offered through the app's FileProvider (`<applicationId>.share`, nothing outside that folder),
 * with ACTION_SEND through the system's chooser. Pictures can also be saved to Pictures/OneMusic through the media store.
 *
 * File work is the caller's to run on an IO thread.
 */
object ShareFiles {
    const val DIRECTORY = "share"
    const val PICTURE = "lyrics.png"
    const val VIDEO = "lyrics.mp4"
    const val AUDIO = "audio.bin"

    /** A problem report's details ([com.fahadali.onemusic.report.ProblemReport]). */
    const val REPORT = "OneMusic report.txt"
    const val PICTURE_MIME = "image/png"
    const val VIDEO_MIME = "video/mp4"

    fun dir(context: Context): File = File(context.cacheDir, DIRECTORY)

    fun authority(context: Context): String = context.packageName + ".share"

    /** Writes [bitmap] as the card (over the last one). IO thread. */
    fun writePicture(context: Context, bitmap: Bitmap): File {
        val dir = dir(context).apply { mkdirs() }
        val file = File(dir, PICTURE)
        val temp = File(dir, "$PICTURE.part")
        temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
        return file
    }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** The chooser for sending [file] ([mime]) to another app, read access granted for its address only. */
    fun chooser(context: Context, file: File, mime: String, title: CharSequence): Intent {
        val uri = uriFor(context, file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        return Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Saves [bitmap] into Pictures/OneMusic as [name].png; false if it could not. IO thread. */
    fun saveToPictures(context: Context, bitmap: Bitmap, name: String): Boolean = runCatching {
        val resolver = context.contentResolver
        val display = "$name.png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Pending while written: a gallery never lists a half-written picture.
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, display)
                put(MediaStore.Images.Media.MIME_TYPE, PICTURE_MIME)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/OneMusic")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("no row")
            try {
                resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: error("no stream")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "OneMusic").apply { mkdirs() }
            File(dir, display).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        true
    }.getOrDefault(false)

    /** A file name from the song's title: "onemusic-lyrics-paper-boats". */
    fun nameFor(title: String): String {
        val slug = title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').take(40)
        return if (slug.isEmpty()) "onemusic-lyrics" else "onemusic-lyrics-$slug"
    }
}
