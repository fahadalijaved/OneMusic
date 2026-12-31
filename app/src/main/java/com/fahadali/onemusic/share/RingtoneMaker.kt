package com.fahadali.onemusic.share

import android.content.ContentValues
import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.fahadali.onemusic.engine.model.Song
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Makes a part of a song on the phone the phone's ringtone, notification sound or alarm: the part is written out as a sound file of
 * its own (the song is left as it is), put with the phone's other sounds, and set.
 *
 * Android 8 and 9 have no place an app may add sounds to without more permissions: there the whole song is set.
 */
@OptIn(UnstableApi::class)
class RingtoneMaker(private val context: Context) {

    /** [lengthMs]: how much of the song is taken. */
    enum class Use(val type: Int, val lengthMs: Long) {
        CALLS(RingtoneManager.TYPE_RINGTONE, 40_000),
        NOTIFICATIONS(RingtoneManager.TYPE_NOTIFICATION, 8_000),
        ALARMS(RingtoneManager.TYPE_ALARM, 40_000),
    }

    /** Sets [song] from [startMs] on for [use]. False when it couldn't be made or set. Needs "Change system settings". */
    suspend fun set(song: Song, startMs: Long, use: Use): Boolean {
        val source = song.localUri?.let(Uri::parse) ?: return false
        return try {
            val sound = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) clip(source, song, startMs, use) else source
            if (sound == null) return false
            withContext(Dispatchers.IO) { RingtoneManager.setActualDefaultRingtoneUri(context, use.type, sound) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "couldn't set the sound", e)
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun clip(source: Uri, song: Song, startMs: Long, use: Use): Uri? {
        val file = File(context.cacheDir, "ringtone.m4a")
        try {
            if (!export(source, startMs, startMs + use.lengthMs, file)) return null
            return withContext(Dispatchers.IO) { store(file, song, use) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }

    /** The part from [startMs] to [endMs] (the song's end if that comes first), as AAC. Transformer runs on the main thread's looper. */
    private suspend fun export(source: Uri, startMs: Long, endMs: Long, out: File): Boolean = withContext(Dispatchers.Main) {
        val item = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build(),
            )
            .build()
        suspendCancellableCoroutine { cont ->
            val transformer = Transformer.Builder(context)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        Log.w(TAG, "couldn't cut the sound", exportException)
                        if (cont.isActive) cont.resume(false)
                    }
                })
                .build()
            // The cover inside the file is a picture track to Transformer: only the sound is wanted.
            transformer.start(EditedMediaItem.Builder(item).setRemoveVideo(true).build(), out.path)
            cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { transformer.cancel() } }
        }
    }

    /** Puts [file] with the phone's sounds, replacing the one made from the same song for the same use. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun store(file: File, song: Song, use: Use): Uri? {
        val resolver = context.contentResolver
        val sounds = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val folder = folderOf(use) + "/"
        val name = fileName(song.title)
        resolver.delete(
            sounds,
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?",
            arrayOf(folder, name, context.packageName),
        )
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.TITLE, song.title)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.Audio.AudioColumns.IS_RINGTONE, if (use == Use.CALLS) 1 else 0)
            put(MediaStore.Audio.AudioColumns.IS_NOTIFICATION, if (use == Use.NOTIFICATIONS) 1 else 0)
            put(MediaStore.Audio.AudioColumns.IS_ALARM, if (use == Use.ALARMS) 1 else 0)
            put(MediaStore.Audio.AudioColumns.IS_MUSIC, 0)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(sounds, values) ?: return null
        val written = runCatching {
            checkNotNull(resolver.openOutputStream(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }.isSuccess
        if (written) return uri
        resolver.delete(uri, null, null)
        return null
    }

    companion object {
        private const val TAG = "Ringtone"

        internal fun folderOf(use: Use): String = when (use) {
            Use.CALLS -> Environment.DIRECTORY_RINGTONES
            Use.NOTIFICATIONS -> Environment.DIRECTORY_NOTIFICATIONS
            Use.ALARMS -> Environment.DIRECTORY_ALARMS
        }

        internal fun fileName(title: String): String =
            title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifEmpty { "sound" }.take(80) + ".m4a"

        /** The latest place a part can start: a part has at least a second of song. */
        fun lastStart(durationMs: Long): Long = (durationMs - 1_000).coerceAtLeast(0)
    }
}
