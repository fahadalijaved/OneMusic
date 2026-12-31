package com.fahadali.onemusic.ui.player.lyrics

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The optional face stays on this device. Loading and validating a large variable font happens off the UI thread. */
internal object LyricsFont {
    private const val FILE_NAME = "one_ui_sans_flex.ttf"
    private const val MAX_BYTES = 32 * 1024 * 1024

    @Volatile private var cached: Typeface? = null

    /** Checking the summary in settings should not load the font into memory. */
    suspend fun available(context: Context): Boolean = cached != null || withContext(Dispatchers.IO) {
        File(context.noBackupFilesDir, FILE_NAME).isFile ||
            runCatching { context.assets.list("")?.contains(FILE_NAME) == true }.getOrDefault(false)
    }

    suspend fun load(context: Context): Typeface? = cached ?: withContext(Dispatchers.IO) {
        val local = File(context.noBackupFilesDir, FILE_NAME)
        val face = if (local.isFile) runCatching { Typeface.Builder(local).build() }.getOrNull() else null
        (face ?: runCatching { Typeface.Builder(context.assets, FILE_NAME).build() }.getOrNull())
            ?.also { cached = it }
    }

    suspend fun importFile(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val file = File.createTempFile("lyrics", ".ttf", context.noBackupFilesDir)
            try {
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_BYTES)
                            output.write(buffer, 0, n)
                        }
                    }
                }
                val face = requireNotNull(Typeface.Builder(file).build())
                check(file.renameTo(File(context.noBackupFilesDir, FILE_NAME)))
                cached = face
            } finally {
                file.delete()
            }
        }.isSuccess
    }
}
