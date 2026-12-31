package com.fahadali.onemusic.releases

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fahadali.onemusic.AppGraph
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.model.cardArtworkAt
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.browseTypeOf
import com.fahadali.onemusic.engine.youtube.releases.Release
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.library.list.PulledLibrary
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import com.fahadali.onemusic.widget.WidgetArt
import dev.oneuiproject.oneui.R as OneUiR
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * New release alerts ([Keys.RELEASE_ALERTS], off until the listener wants them): twice a day the pages of the followed artists are looked
 * at ([com.fahadali.onemusic.engine.youtube.releases.NewReleases]) and what is new is said in a notification that opens it.
 *
 * Followed: the artists subscribed to on YouTube Music, the pinned ones, and those of [HEARTS] favourite songs or more.
 */
object ReleaseAlerts {
    const val JOB = 0x0D17
    const val CHANNEL_ID = "new_releases"
    private const val GROUP = "new_releases"
    private const val SUMMARY_ID = 0x0D17
    private const val PERIOD_MS = 12L * 60 * 60 * 1000
    private const val FLEX_MS = 4L * 60 * 60 * 1000
    private const val ACCOUNT_WAIT_MS = 30_000L
    private const val HEARTS = 3
    private const val ART_PX = 256

    /** This many with a line of their own; the rest are counted. */
    internal const val MAX_SHOWN = 6

    /** The job goes with the setting. Scheduling it again while it waits changes nothing. */
    fun follow(context: Context, on: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching {
            if (!on) scheduler.cancel(JOB)
            else if (scheduler.getPendingJob(JOB) == null) scheduler.schedule(job(context))
        }.onFailure { Log.w(TAG, "could not schedule the look for new releases: ${it.message}") }
    }

    internal fun job(context: Context): JobInfo = JobInfo.Builder(JOB, ComponentName(context, ReleaseJobService::class.java))
        .setPersisted(true)
        .setPeriodic(PERIOD_MS, FLEX_MS)
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NOT_ROAMING)
        .setRequiresBatteryNotLow(true)
        .build()

    /** The followed artists, the ids of their pages and their names; [whole]: none is missing because the account's library did not come. */
    internal class Followed(val artists: Map<String, String>, val whole: Boolean)

    internal suspend fun followed(graph: AppGraph): Followed {
        // The app may only just have started for this: the account and its library come first, which otherwise a screen asks for.
        graph.onlineLibrary.follow()
        val whole = withTimeoutOrNull(ACCOUNT_WAIT_MS) {
            when (graph.accountManager.state.first { it !is AccountState.Restoring }) {
                is AccountState.SignedIn -> graph.onlineLibrary.state.first { it.shelves.isNotEmpty() && !it.loading }.let { true }
                AccountState.SignedOut -> true
                else -> false
            }
        } ?: false
        val all = LinkedHashMap<String, String>()
        for (artist in PulledLibrary.artistsOf(graph.onlineLibrary.state.value.shelves)) artist.online?.let { all.putIfAbsent(it, artist.title) }
        for (pin in graph.pins.all.first()) if (pin.online && browseTypeOf(pin.key) == BrowseType.ARTIST) all.putIfAbsent(pin.key, pin.title)
        graph.userLists.load()
        graph.userLists.favourites.value.orEmpty().map { it.song }.filter { it.artistId?.let(::browseTypeOf) == BrowseType.ARTIST }
            .groupBy { it.artistId!! }.filterValues { it.size >= HEARTS }.forEach { (id, songs) -> all.putIfAbsent(id, songs.first().artist.orEmpty()) }
        return Followed(all, whole)
    }

    /** One look at the followed artists, and what it found said; what was found before a stop is said as well. */
    internal suspend fun run(context: Context) {
        val graph = context.graph
        if (!graph.settings[Keys.RELEASE_ALERTS]) return
        val found = ArrayList<Release>()
        try {
            val followed = followed(graph)
            graph.newReleases.check(followed.artists, followed.whole) { found += it }
        } finally {
            withContext(NonCancellable) { show(context, found) }
        }
    }

    internal suspend fun show(context: Context, releases: List<Release>) {
        if (releases.isEmpty() || !mayNotify(context)) return
        val manager = NotificationManagerCompat.from(context)
        ensureChannel(context)
        // Found at night they wait in the shade without a sound.
        val quiet = Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 22 || it < 8 }
        for (release in releases.take(MAX_SHOWN)) {
            val art = WidgetArt.load(context, release.art.cardArtworkAt(ART_PX), ART_PX, ART_PX, keepColour = false)?.bitmap
            post(manager, release.id, SUMMARY_ID, notification(context, release, art, quiet))
        }
        if (releases.size > 1) post(manager, null, SUMMARY_ID, summary(context, releases, quiet))
    }

    internal fun notification(context: Context, release: Release, art: Bitmap?, quiet: Boolean): Notification = base(context, quiet)
        .setContentTitle(release.title)
        .setContentText(context.getString(R.string.releases_new_from, release.artist))
        .setLargeIcon(art)
        .setContentIntent(open(context, release))
        .setWhen(release.found)
        .setShowWhen(true)
        .build()

    internal fun summary(context: Context, releases: List<Release>, quiet: Boolean): Notification {
        val title = context.resources.getQuantityString(R.plurals.releases_found, releases.size, releases.size)
        return base(context, quiet)
            .setContentTitle(title)
            .setContentText(releases.map { it.artist }.distinct().joinToString(", "))
            .setStyle(NotificationCompat.InboxStyle().setBigContentTitle(title).also { style -> releases.forEach { style.addLine("${it.artist} · ${it.title}") } })
            .setGroupSummary(true)
            .setContentIntent(PendingIntent.getActivity(context, SUMMARY_ID, main(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
    }

    private fun base(context: Context, quiet: Boolean) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(OneUiR.drawable.ic_oui_audio_filled)
        .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        .setGroup(GROUP)
        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        .setOnlyAlertOnce(true)
        .setSilent(quiet)
        .setAutoCancel(true)

    /** Its page on the main screen: Back from it stays in the app. */
    private fun open(context: Context, release: Release): PendingIntent = PendingIntent.getActivity(
        context, release.id.hashCode(),
        OnlineDetailFragment.page(OnlineTarget.of(release.id, release.title, release.art)).intent(context, alone = true).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun main(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.releases_title), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.releases_summary)
            },
        )
    }

    private fun mayNotify(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    // Asked before ([mayNotify]); taken back meanwhile, it is caught.
    @SuppressLint("MissingPermission")
    private fun post(manager: NotificationManagerCompat, tag: String?, id: Int, notification: Notification) {
        runCatching { manager.notify(tag, id, notification) }.onFailure { Log.w(TAG, "could not say a new release: ${it::class.simpleName}") }
    }

    internal const val TAG = "OM/Releases"
}

/** The look for new releases, twice a day ([ReleaseAlerts.JOB]). A stopped one goes on with the artists it did not reach the next time. */
class ReleaseJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var run: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        run = scope.launch {
            try {
                ReleaseAlerts.run(applicationContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(ReleaseAlerts.TAG, "the look for new releases failed: ${e::class.simpleName}")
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
