package com.fahadali.onemusic.brief

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LocaleSpan
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.bundleOf
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.cardArtworkAt
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.engine.soundtrack.Soundtrack
import com.fahadali.onemusic.engine.stats.Heard
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.engine.stats.ListeningSummary
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.lyrics.LiveLyricsNotification
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.listening.BriefHour
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.listening.ListeningText
import com.fahadali.onemusic.ui.listening.SoundtrackCard
import com.fahadali.onemusic.widget.ListeningWidgets
import com.fahadali.onemusic.widget.WidgetArt
import dev.oneuiproject.oneui.R as OneUiR
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The daily brief ([Keys.DAILY_BRIEF], off until the listener wants it): music for the day in the morning, and how long they listened in the
 * evening, on a card that is under way ("promoted"), which Android 16 and later show on the lock screen and in the status bar, One UI in its
 * Now Bar. It goes when it is tapped or its part of the day is over, and comes back only with the next one.
 */
object DailyBrief {
    /** When it comes, and until when that is not too late: the phone may have been asleep. */
    internal enum class Part(val from: LocalTime, val until: LocalTime) {
        MORNING(LocalTime.of(7, 0), LocalTime.of(12, 0)),
        EVENING(LocalTime.of(21, 0), LocalTime.MAX),
    }

    const val CHANNEL = "daily_brief"
    const val ID = 4_718

    /** The next look, and the one after it: a job that plans itself anew would stop itself. */
    private val JOBS = listOf(0x0D18, 0x0D19)
    private const val AGAIN_MINUTES = 30L
    private const val ART_PX = 256
    private const val ACCOUNT_WAIT_MS = 10_000L
    private const val SHOWN_BY_DAY_MS = 4L * 60 * 60 * 1000

    /** Less than this is no day's music to speak of. */
    private const val ENOUGH_MS = 5 * 60_000L
    internal const val TAG = "OM/Brief"

    internal fun partAt(now: LocalTime): Part? = Part.entries.firstOrNull { now >= it.from && now < it.until }

    /** When the next part of a day begins. */
    internal fun nextAfter(now: ZonedDateTime): ZonedDateTime =
        listOf(0L, 1L).flatMap { day -> Part.entries.map { now.toLocalDate().plusDays(day).atTime(it.from).atZone(now.zone) } }.first { it > now }

    /** The looks go with the setting, which may have come from a newer Android with a backup; planning them again while one waits changes nothing. */
    fun follow(context: Context, on: Boolean) {
        val wanted = on && LiveLyricsNotification.possible()
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching {
            if (!wanted) {
                JOBS.forEach(scheduler::cancel)
                NotificationManagerCompat.from(context).cancel(ID)
            } else if (JOBS.none { scheduler.getPendingJob(it) != null }) {
                plan(context, nextAfter(ZonedDateTime.now()), JOBS.first())
            }
        }.onFailure { Log.w(TAG, "could not plan the brief: ${it.message}") }
    }

    private fun plan(context: Context, at: ZonedDateTime, id: Int) {
        val wait = Duration.between(ZonedDateTime.now(), at).toMillis().coerceAtLeast(0L)
        context.getSystemService(JobScheduler::class.java)?.schedule(
            JobInfo.Builder(id, ComponentName(context, DailyBriefJob::class.java)).setPersisted(true).setMinimumLatency(wait)
                // Well before the morning is over, whatever the phone thinks of it.
                .setOverrideDeadline(wait + Duration.ofMinutes(AGAIN_MINUTES).toMillis()).build(),
        )
    }

    /** One look ([job]): the card of this part of the day, and the next look planned. */
    internal suspend fun run(context: Context, job: Int) {
        if (!wanted(context)) return
        val now = ZonedDateTime.now()
        var next = nextAfter(now)
        try {
            val part = partAt(now.toLocalTime())
            if (part != null && !show(context, part, now.toLocalDateTime())) {
                // No network yet: again while the morning lasts.
                val again = now.plusMinutes(AGAIN_MINUTES)
                if (part == Part.MORNING && partAt(again.toLocalTime()) == part) next = again
            }
        } finally {
            plan(context, next, JOBS.first { it != job })
        }
    }

    /** The card as the switch goes on, whatever the time: it is what the listener will get. */
    suspend fun showFirst(context: Context) {
        val now = LocalDateTime.now()
        show(context, partAt(now.toLocalTime())?.takeIf { it == Part.MORNING }, now)
    }

    private fun wanted(context: Context) = LiveLyricsNotification.possible() && context.graph.settings[Keys.DAILY_BRIEF]

    /** False: there was nothing to put on it for want of the music. [part] null: by day, as an example. */
    internal suspend fun show(context: Context, part: Part?, now: LocalDateTime): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return true
        val graph = context.graph
        // The app may only just have started for this: a mix is made as the listener, not as anybody.
        withTimeoutOrNull(ACCOUNT_WAIT_MS) { graph.accountManager.state.first { it !is AccountState.Restoring } }
        val months = graph.listening.exportAll()
        val words = ListeningText(context.resources)
        val card = if (part == Part.EVENING) {
            val day = today(months, now.toLocalDate()) ?: return true
            graph.soundtracks.of(Soundtrack.MOOD, Mood.RELAX)
            evening(context, words, day)
        } else {
            val (kind, songs) = graph.soundtracks.ofTheDay(Mood.at(now.hour)) ?: return false
            morning(context, words, kind, Mood.at(now.hour), songs.first().thumbnailUrl, lastWeek(months, now.toLocalDate()), greet = part == Part.MORNING)
        }
        val art = WidgetArt.load(context, card.art.cardArtworkAt(ART_PX), ART_PX, ART_PX, keepColour = false)?.bitmap
        val left = part?.let { Duration.between(now.toLocalTime(), it.until).toMillis() } ?: SHOWN_BY_DAY_MS
        // Making it took a while: the listener may have turned it off meanwhile.
        if (!wanted(context)) return true
        channel(context)
        try {
            manager.notify(ID, notification(context, card, art, left, BriefHour.of(now)))
        } catch (e: SecurityException) {
            Log.w(TAG, "not allowed: ${e::class.simpleName}")
        }
        return true
    }

    /** What is on the card. [line] is under the [title] while it is small, [more] when it is opened. */
    internal class Card(val title: String, val line: String, val more: String, val button: String, val plays: Soundtrack, val mood: Mood, val art: String?, val opens: Bundle)

    internal fun morning(context: Context, words: ListeningText, kind: Soundtrack, mood: Mood, art: String?, lastWeek: ListeningSummary?, greet: Boolean): Card {
        val what = context.getString(
            when (kind) {
                Soundtrack.NEW_TO_YOU -> R.string.brief_day_new_to_you
                Soundtrack.LONG_MIX -> R.string.brief_day_long_mix
                Soundtrack.YOUR_ARTISTS -> R.string.brief_day_your_artists
                Soundtrack.MOOD -> R.string.brief_day_mood
            },
        )
        val week = lastWeek?.let { summary ->
            listOfNotNull(context.getString(R.string.brief_last_week, words.length(summary.totalMs)), summary.songs.firstOrNull()?.let(words::topSongShort)).joinToString(" ")
        }
        val today = context.getString(R.string.soundtrack_title)
        return Card(
            title = if (greet) context.getString(R.string.brief_morning) else today,
            line = if (greet) today else context.getString(SoundtrackCard.nameOf(kind, mood)),
            more = listOfNotNull(what, week).joinToString("\n"),
            button = context.getString(R.string.brief_play), plays = kind, mood = mood, art = art,
            opens = bundleOf(ListeningFragment.KEY_MUSIC_FIRST to true),
        )
    }

    internal fun evening(context: Context, words: ListeningText, day: ListenedToday): Card {
        val said = day.top?.let(words::topSongShort) ?: context.getString(R.string.brief_evening_line)
        return Card(
            title = context.getString(R.string.brief_evening, words.length(day.ms)),
            line = said, more = said,
            button = context.getString(R.string.brief_play_relax), plays = Soundtrack.MOOD, mood = Mood.RELAX, art = day.top?.art,
            // Today is the last of the week's bars there.
            opens = bundleOf(ListeningFragment.KEY_PERIOD to ListeningPeriod.WEEK.name),
        )
    }

    internal class ListenedToday(val ms: Long, val top: Heard?)

    /** Today's music; null: next to none. */
    internal fun today(months: List<StoredBucket>, day: LocalDate): ListenedToday? {
        // A week that begins today has only today in it.
        val summary = ListeningSummary.of(months, ListeningPeriod.WEEK, day, firstDay = day.dayOfWeek)
        return if (summary.totalMs < ENOUGH_MS) null else ListenedToday(summary.totalMs, summary.songs.firstOrNull())
    }

    /** The week that ended yesterday; null on other days than a week's first, and for a week without music. */
    internal fun lastWeek(months: List<StoredBucket>, day: LocalDate, first: DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek): ListeningSummary? {
        if (day.dayOfWeek != first) return null
        return ListeningSummary.of(months, ListeningPeriod.WEEK, day.minusDays(1), first).takeIf { it.totalMs >= ENOUGH_MS }
    }

    /**
     * [words] with none of them divided at a line's end: the system hyphenates a card's text by its language, and words without one have
     * no rules for it. Chinese, Japanese and Korean keep theirs: nothing is hyphenated there, and it chooses the right characters.
     */
    internal fun whole(words: String, locale: Locale = Locale.getDefault()): CharSequence =
        if (locale.language in setOf("zh", "ja", "ko")) words else SpannableString(words).apply { setSpan(LocaleSpan(Locale.ROOT), 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE) }

    internal fun notification(context: Context, card: Card, art: Bitmap?, leftMs: Long, hour: BriefHour): Notification = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(OneUiR.drawable.ic_oui_audio_filled)
        .setContentTitle(card.title)
        .setContentText(card.line)
        .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(card.title).bigText(whole(card.more)))
        .setLargeIcon(art)
        // One UI lights the card with it, from the icon on: in the colour of the time of day, as Your listening is.
        .setColor(hour.lead)
        .setContentIntent(open(context, card))
        .addAction(NotificationCompat.Action.Builder(0, card.button, play(context, card)).build())
        // Under way is what gets a card onto the lock screen; a tap ends it all the same, and so does the end of its time.
        .setOngoing(true)
        .setRequestPromotedOngoing(true)
        .setAutoCancel(true)
        .setTimeoutAfter(leftMs)
        .setShowWhen(false)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        .build()

    /** Your listening: in the morning with the music for today first, in the evening with the week. */
    private fun open(context: Context, card: Card): PendingIntent = PendingIntent.getActivity(
        context, ID,
        PageAddress(PageAddress.Kind.LISTENING, card.opens).intent(context, alone = true)
            .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun play(context: Context, card: Card): PendingIntent = PendingIntent.getBroadcast(
        context, ID,
        Intent(context, DailyBriefReceiver::class.java).setAction(DailyBriefReceiver.PLAY)
            .putExtra(DailyBriefReceiver.KIND, card.plays.name).putExtra(DailyBriefReceiver.MOOD, card.mood.name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Of ordinary importance but without a sound: One UI leaves quieter ones out of the lock screen for people who hide those there. */
    private fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.brief_title), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.brief_summary)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    /** Plays [kind]; what was made for the card is kept, so this needs no network. What to say if it does not play, or null. */
    internal suspend fun play(context: Context, kind: Soundtrack, mood: Mood): Int? {
        val graph = context.graph
        // Made to its end even if the caller can't wait for it: the next tap then has it.
        val mix = graph.appScope.async { graph.soundtracks.of(kind, mood) }.await()
        if (mix.songs.isEmpty()) return SoundtrackCard.sorry(kind, mix)
        val source = QueueSource(context.getString(SoundtrackCard.nameOf(kind, mood)), PlaybackSourceType.EXPLORE)
        return if (graph.playbackActions.playContext(mix.songs, 0, source, shuffle = false)) null else R.string.play_failed
    }
}

/** The looks at what to put on the card ([DailyBrief]). */
class DailyBriefJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var run: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        run = scope.launch {
            try {
                DailyBrief.run(applicationContext, params.jobId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(DailyBrief.TAG, "no brief this time: ${e::class.simpleName}")
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        run?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** The card's button, and the mixes on the listening widget (the app's own alone). */
class DailyBriefReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PLAY) return
        val kind = Soundtrack.entries.firstOrNull { it.name == intent.getStringExtra(KIND) } ?: return
        val mood = Mood.entries.firstOrNull { it.name == intent.getStringExtra(MOOD) } ?: return
        val app = context.applicationContext
        // Tapped again while it is made: it comes. Another one in between: that one is meant.
        work?.takeIf { it.second.isActive }?.let { (made, job) -> if (made == kind) return else job.cancel() }
        val pending = goAsync()
        work = kind to app.graph.appScope.launch(Dispatchers.Main) {
            try {
                // Well inside a broadcast's time.
                var wrong: Int? = R.string.soundtrack_failed
                ListeningWidgets.whileMaking(app, kind) { withTimeoutOrNull(GIVE_UP_MS) { wrong = DailyBrief.play(app, kind, mood) } }
                // Without the music the card stays, to be tried again.
                wrong?.let { return@launch Toast.makeText(app, it, Toast.LENGTH_SHORT).show() }
                if (!intent.getBooleanExtra(FROM_WIDGET, false)) NotificationManagerCompat.from(app).cancel(DailyBrief.ID)
                // The service is still finding the stream before it keeps itself up.
                delay(SETTLE_MS)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** What was tapped last, and its making. Broadcasts come on the main thread, one at a time. */
        private var work: Pair<Soundtrack, Job>? = null

        const val PLAY = "com.fahadali.onemusic.brief.PLAY"
        const val KIND = "kind"
        const val MOOD = "mood"

        /** The brief's card then stays: it was not what was tapped. */
        const val FROM_WIDGET = "from_widget"
        private const val GIVE_UP_MS = 7_000L
        private const val SETTLE_MS = 2_000L
    }
}
