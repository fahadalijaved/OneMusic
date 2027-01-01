package com.fahadali.onemusic.lyrics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Paint
import android.os.Build
import android.util.Log
import android.util.TypedValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.player.now.ArtworkTint
import com.fahadali.onemusic.widget.WidgetArt
import dev.oneuiproject.oneui.R as OneUiR

/**
 * The live lyrics as a notification that is under way ("promoted"): Android 16 and later show it as a chip in the status bar, One UI in
 * its Now Bar too. The chip has the few words being sung, all that fits there; the row on the lock screen the line, and under it the next;
 * opened, it always has two rows under the line, so that the card keeps its size and only the words move up. No cover: the song's own
 * controls are right beside it with theirs, and One UI's round row cuts into it.
 */
class LiveLyricsNotification(private val context: Context, private val open: () -> PendingIntent) : LiveLyrics.Sink {

    private val manager = NotificationManagerCompat.from(context)
    private var posted: String? = null
    private var colour: Pair<String, Int?>? = null

    init {
        // Left there by a process that was ended.
        manager.cancel(ID)
    }

    override fun ready(): Boolean = allowed(context)

    override suspend fun show(song: Song, step: LiveLyricsSteps.Step): Boolean {
        // Swiped away since the last words: it stays away for this song.
        if (posted == song.videoId && !isThere()) return false
        val colour = colour(song)
        channel()
        return try {
            manager.notify(ID, build(context, song, step, colour, open()))
            posted = song.videoId
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "not allowed: ${e::class.simpleName}")
            false
        }
    }

    override fun clear() {
        if (posted == null) return
        posted = null
        manager.cancel(ID)
    }

    private fun isThere(): Boolean = runCatching { manager.activeNotifications.any { it.id == ID } }.getOrDefault(true)

    /** The cover's colour, for the chip. */
    private suspend fun colour(song: Song): Int? {
        colour?.takeIf { it.first == song.videoId }?.let { return it.second }
        val side = context.resources.getDimensionPixelSize(R.dimen.live_lyrics_cover)
        val found = WidgetArt.load(context, song.thumbnailUrl, side, side, corner = 0f, timeoutMs = COVER_WAIT_MS, keepColour = false)?.colour
        colour = song.videoId to found
        return found
    }

    /**
     * Of ordinary importance but without a sound: One UI leaves quieter ones out of the lock screen for people who hide those there.
     */
    private fun channel() {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        if (system.getNotificationChannel(CHANNEL) != null) return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.lyrics_live_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.lyrics_live_channel_about)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    companion object {
        private const val TAG = "LiveLyrics"
        const val CHANNEL = "live_lyrics"
        const val ID = 4_716
        private const val COVER_WAIT_MS = 1_500L
        private const val LEFT_MS = 300_000L
        private const val ROW_TEXT_SP = 16f

        /** What One UI has beside a row on the card: the icon, the margins. */
        private const val BESIDE_ROW_DP = 142
        private const val NARROW_DP = 320
        private const val PHONE_DP = 384

        /** A mark without a width: Android takes blank rows away at the end of a text, and the card would shrink with the last lines. */
        private const val EMPTY_ROW = "\u200E"

        /** One UI's own bold letters as large as the card's, against the room they have on its narrow screen, or on a phone's. */
        internal fun ruler(context: Context): LiveLyricsSteps.Ruler {
            val metrics = context.resources.displayMetrics
            val paint = Paint().apply {
                typeface = OneUiFont.of(OneUiFont.BOLD)
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, ROW_TEXT_SP, metrics)
            }
            val width = context.resources.configuration.smallestScreenWidthDp.coerceIn(NARROW_DP, PHONE_DP) - BESIDE_ROW_DP
            val room = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, width.toFloat(), metrics)
            return LiveLyricsSteps.Ruler { paint.measureText(it) / room }
        }

        /** Whether this Android can show a notification as something under way. */
        fun possible(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

        /** Whether it can and may. */
        fun allowed(context: Context): Boolean =
            possible() && NotificationManagerCompat.from(context).run { areNotificationsEnabled() && canPostPromotedNotifications() }

        internal fun build(context: Context, song: Song, step: LiveLyricsSteps.Step, colour: Int?, open: PendingIntent): Notification {
            val sung = step.piece != null
            // The note: nobody sings.
            val title = if (sung) step.row else "${LiveLyricsSteps.REST} ${song.title}"
            val under = step.after.ifEmpty { listOfNotNull(song.artist.takeUnless { sung }) }
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(OneUiR.drawable.ic_oui_audio_filled)
                .setContentTitle(title)
                .setContentText(if (sung) step.after.firstOrNull() else song.artist)
                .setShortCriticalText(step.piece)
                .setStyle(
                    NotificationCompat.BigTextStyle().setBigContentTitle(title)
                        .bigText((under + List(LiveLyricsSteps.UNDER) { EMPTY_ROW }).take(LiveLyricsSteps.UNDER).joinToString("\n")),
                )
                // One UI lights the card with it too, from the icon on.
                .setColor(colour?.let(::chip) ?: context.getColor(R.color.live_lyrics_chip))
                .setContentIntent(open)
                .setOngoing(true)
                .setRequestPromotedOngoing(true)
                .setOnlyAlertOnce(true)
                // Nobody takes it away once the app has been ended; a line never stands this long.
                .setTimeoutAfter(LEFT_MS)
                .setShowWhen(false)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        }

        /** The cover's [colour], deep enough for the chip's white words. */
        private fun chip(colour: Int): Int = ArtworkTint.tone(colour, CHIP_LIGHTNESS)

        private const val CHIP_LIGHTNESS = 0.36f
    }
}
