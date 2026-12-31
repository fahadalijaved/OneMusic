package com.fahadali.onemusic.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadBatch
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import java.util.Locale
import dev.oneuiproject.oneui.R as OneUiR

/**
 * The downloads' notifications, on their own low-importance channel ([CHANNEL_ID]: no sound, no badge):
 *  - while downloads run ([PROGRESS_ID], the foreground service's own): "Downloading 3 of 12" and "45% · 18.2 of 40.5 MB", with
 *    Pause all and Cancel;
 *  - when a batch ends ([SUMMARY_ID]): "12 songs downloaded", or how many failed.
 *
 * [progress] is throttled to one notification a second ([MIN_INTERVAL_MS], on [clock]) and posted with only-alert-once, so a
 * transfer never makes the shade redraw more than that. Built off the main thread; posting is the caller's.
 */
class DownloadNotifications(private val context: Context, private val clock: () -> Long) {

    private var lastBuiltAt = Long.MIN_VALUE
    private var lastKey: String? = null

    /** Creates the channel (once; Android keeps it). */
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.download_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = context.getString(R.string.download_channel_description)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    /** The notification the service starts in the foreground with, before it knows anything. */
    fun preparing(): Notification = base()
        .setContentTitle(context.getString(R.string.download_preparing))
        .setProgress(0, 0, true)
        .build()

    /**
     * The progress notification for [state], or null when one was built less than [MIN_INTERVAL_MS] ago and nothing but the bytes
     * changed (the count changing always shows at once).
     */
    fun progress(state: DownloadBatch.State, force: Boolean = false): Notification? {
        val now = clock()
        val key = "${state.items.size}/${state.settled}/${state.failed}"
        if (!force && key == lastKey && now - lastBuiltAt < MIN_INTERVAL_MS && now >= lastBuiltAt) return null
        lastBuiltAt = now
        lastKey = key
        val total = state.items.size
        val current = (state.settled + 1).coerceAtMost(total).coerceAtLeast(if (total > 0) 1 else 0)
        val percent = (state.fraction * 100).toInt().coerceIn(0, 100)
        return base()
            .setContentTitle(titleFor(current, total))
            .setContentText(textFor(percent, state.bytesDone, state.bytesTotal))
            .setProgress(100, percent, total == 0)
            .addAction(0, context.getString(R.string.download_action_pause_all), serviceIntent(DownloadService.ACTION_PAUSE_ALL))
            .addAction(0, context.getString(R.string.download_action_cancel), serviceIntent(DownloadService.ACTION_CANCEL_ALL))
            .build()
    }

    /** The line at the end of a batch, or null when nothing in it finished or failed. */
    fun summary(state: DownloadBatch.State): Notification? {
        val done = state.finished
        val failed = state.failed
        if (done == 0 && failed == 0) return null
        val title = if (failed > 0) {
            context.resources.getQuantityString(R.plurals.download_failed_title, failed, failed)
        } else {
            context.resources.getQuantityString(R.plurals.download_done_title, done, done)
        }
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(OneUiR.drawable.ic_oui_download)
            .setContentTitle(title)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
    }

    fun titleFor(current: Int, total: Int): String = context.getString(R.string.download_progress_title, current, total)

    /** "45% · 18.2 of 40.5 MB"; the percentage alone while the sizes are not known. */
    fun textFor(percent: Int, bytes: Long, total: Long): String =
        if (total <= 0) context.getString(R.string.download_progress_percent, percent)
        else context.getString(R.string.download_progress_text, percent, megabytes(bytes), megabytes(total))

    private fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f", bytes / (1024.0 * 1024.0))

    private fun base(): NotificationCompat.Builder = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(OneUiR.drawable.ic_oui_download)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setShowWhen(false)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(openApp())

    private fun serviceIntent(action: String): PendingIntent = PendingIntent.getService(
        context,
        action.hashCode(),
        Intent(context, DownloadService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Smart downloads found [count] new songs in the downloaded playlist [title] (more than it fetches without asking): a quiet
     * notification with Download, which runs Smart downloads again with that playlist allowed ([SmartDownloadsReceiver]).
     */
    fun followAsk(collectionId: String, title: String, count: Int): Notification {
        val approve = PendingIntent.getBroadcast(
            context,
            askId(collectionId),
            Intent(context, SmartDownloadsReceiver::class.java).putExtra(SmartDownloadsReceiver.EXTRA_COLLECTION, collectionId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(OneUiR.drawable.ic_oui_download)
            .setContentTitle(context.resources.getQuantityString(R.plurals.smart_follow_ask_title, count, count, title))
            .setContentText(context.getString(R.string.smart_follow_ask_text))
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .addAction(0, context.getString(R.string.download), approve)
            .build()
    }

    /** The Downloads page, over the main screen (Back from it goes there). */
    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        DownloadsPageFragment.page().intent(context, alone = true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL_ID = "onemusic_downloads"
        const val PROGRESS_ID = 0x0D10
        const val SUMMARY_ID = 0x0D11

        /** The progress notification changes at most this often. */
        const val MIN_INTERVAL_MS = 1_000L

        private const val REQUEST_OPEN = 0x0D10

        /** The ask about a followed playlist's big batch: one notification per playlist. */
        fun askId(collectionId: String): Int = ASK_BASE + (collectionId.hashCode() and 0xFF)

        private const val ASK_BASE = 0x0D20
    }
}
