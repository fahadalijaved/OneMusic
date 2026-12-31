package com.fahadali.onemusic.report

import android.content.Context
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.engine.net.TrackLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps what the app stopped with, for a problem report ([ProblemReport]): the newest crash only, in the app's own storage. It is never
 * sent anywhere; the listener sees it on the report's page and sends it, or not.
 */
object CrashKeeper {
    private const val FILE = "last_crash.txt"
    private const val LOG_CHARS = 12_000
    private const val TRACE_CHARS = 20_000

    fun install(context: Context) {
        val app = context.applicationContext
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Nothing here may stand in the way of Android's own handling.
            runCatching { file(app).writeText(textOf(thread.name, error)) }
            before?.uncaughtException(thread, error)
        }
    }

    internal fun textOf(thread: String, error: Throwable): String = buildString {
        appendLine("${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}, OneMusic ${BuildConfig.VERSION_NAME}, thread $thread")
        appendLine(error.stackTraceToString().take(TRACE_CHARS))
        val log = TrackLog.recent(LOG_CHARS)
        if (log.isNotEmpty()) {
            appendLine("Before it:")
            appendLine(log)
        }
    }

    /** The newest crash, or null. Reads a file. */
    fun last(context: Context): String? = file(context).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }?.trim()?.ifEmpty { null }

    private fun file(context: Context) = File(context.noBackupFilesDir, FILE)
}
