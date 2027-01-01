package com.fahadali.onemusic.ui.spotify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.spotify.SpotifyAutoImport
import com.fahadali.onemusic.engine.spotify.SpotifyPlaylist
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.settings.SettingsActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A user-started scan has exactly one owner. Never replay a sign-in or restart a scan after process death. */
class SpotifyScanService : Service() {
    private val scope = MainScope()
    private var running: SpotifyScan? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java)!! }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            cancelScan()
            if (running == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        val scan = active
        if (scan == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (running != null) return START_NOT_STICKY
        running = scan
        try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.spotify_sync_channel),
                NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, ID, notification(getString(R.string.spotify_reading, scan.count.value)), type)
        } catch (_: RuntimeException) {
            finishScan(Status.Failed)
            return START_NOT_STICKY
        }
        worker = scope.launch {
            val reading = launch { scan.count.collect { current.value = Status.Reading(it) } }
            val progress = launch {
                var last = SystemClock.elapsedRealtime()
                current.collect { state ->
                    val label = (state as? Status.Running)?.label(this@SpotifyScanService) ?: return@collect
                    val now = SystemClock.elapsedRealtime()
                    if (now - last >= 1000 && manager.areNotificationsEnabled()) {
                        runCatching { manager.notify(ID, notification(label)) }
                        last = now
                    }
                }
            }
            val status = try {
                val result = scan.result.await()
                reading.cancel()
                when {
                    result == null -> Status.Failed
                    result.id == SpotifyBrowserActivity.LIBRARY -> importLibrary(scan, result)
                    else -> Status.Ready(result)
                }
            } catch (_: CancellationException) {
                Status.Idle
            } catch (_: Exception) {
                Status.Failed
            } finally {
                reading.cancel()
                progress.cancel()
            }
            finishScan(status)
        }.also { job ->
            // A cancel action can arrive before the main dispatcher has entered the worker.
            job.invokeOnCompletion { if (running === scan) finishScan(Status.Idle) }
        }
        return START_NOT_STICKY
    }

    private suspend fun importLibrary(scan: SpotifyScan, library: SpotifyScan.Result): Status {
        val history = SpotifyHistory(graph.device)
        history.checked(true)
        val id = Regex("[a-zA-Z0-9]{22}")
        val lists = library.rows.filter { it.first.matches(id) }.distinctBy { it.first }
        val catalogue = graph.spotifyLibrary
        if (lists.isNotEmpty()) catalogue.replace(if (library.partial) lists + catalogue.playlists.value else lists)
        graph.youtube.start()
        val search = SpotifySearch { query ->
            check(!Http.offlineMode())
            val first = graph.onlineSongSearch.songs(query)
            if (first.isSuccess) first.getOrThrow() else {
                // Retry once before stopping a library-wide search on a persistent network failure.
                delay(1500)
                check(!Http.offlineMode())
                graph.onlineSongSearch.songs(query).getOrThrow()
            }
        }
        val importer = SpotifyAutoImport(graph.playlists, search::songs)
        val sources = listOf(SpotifyBrowserActivity.LIKED to getString(R.string.spotify_liked)) + lists
        var incomplete = 0
        for ((index, source) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            check(!Http.offlineMode())
            val (key, name) = source
            fun report(song: Int, total: Int = 0) {
                current.value = Status.Importing(index + 1, sources.size, song, total)
            }
            report(0)
            val page = scan.playlist(key) { report(it) }
            if (scan.signedOut) return Status.Failed
            if (page == null) {
                incomplete++
                continue
            }
            val complete = withContext(Dispatchers.Default) {
                val tracks = page.rows.map { (title, artist) -> TrackMatcher.Target(title, artist) }
                importer.import(SpotifyPlaylist(key, name, tracks, page.partial, 0)) { index, size ->
                    ensureActive()
                    report(index, size)
                }
            }
            if (!complete) incomplete++
        }
        return Status.Imported(importer.added, importer.unmatched, incomplete, library.partial, importer.review).also(history::record)
    }

    private fun notification(label: String): Notification {
        val open = PendingIntent.getActivity(this, ID, SettingsActivity.intent(this, SettingsActivity.Page.SPOTIFY),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancel = PendingIntent.getService(this, ID, Intent(this, SpotifyScanService::class.java).setAction(CANCEL),
            PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_playlist_filled)
            .setContentTitle(getString(R.string.spotify_sync_channel))
            .setContentText(label)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(0, 0, true)
            .addAction(0, getString(android.R.string.cancel), cancel)
            .build()
    }

    private fun finishScan(status: Status) {
        val session = running ?: return
        running = null
        worker?.cancel()
        worker = null
        active = null
        current.value = status
        session.result.cancel()
        session.window?.close()
        session.window = null
        session.browser.destroy()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) = finishScan(Status.Failed)

    override fun onDestroy() {
        finishScan(Status.Failed)
        scope.cancel()
        super.onDestroy()
    }

    internal sealed interface Status {
        data object Idle : Status
        sealed interface Running : Status {
            fun label(context: Context): String
        }
        data class Reading(val count: Int) : Running {
            override fun label(context: Context) = context.getString(R.string.spotify_reading, count)
        }
        data class Importing(val list: Int, val lists: Int, val song: Int, val songs: Int) : Running {
            override fun label(context: Context) = if (songs == 0)
                context.getString(R.string.spotify_list_reading, list, lists, song)
            else context.getString(R.string.spotify_list_matching, list, lists, song, songs)
        }
        data class Imported(
            val added: Int,
            val unmatched: Int,
            val incomplete: Int,
            val partial: Boolean,
            val review: List<SpotifyPlaylist> = emptyList(),
        ) : Status {
            fun summary(context: Context) = context.getString(R.string.spotify_import_summary, added, unmatched) +
                (if (incomplete > 0) context.getString(R.string.spotify_incomplete, incomplete) else "") +
                (if (partial) context.getString(R.string.spotify_library_partial) else "")
        }
        data class Ready(val result: SpotifyScan.Result) : Status
        data object Failed : Status
    }

    internal companion object {
        private const val ID = 0x53504f
        private const val CHANNEL = "spotify_sync"
        private const val CANCEL = "com.fahadali.onemusic.spotify.CANCEL"
        private var active: SpotifyScan? = null
        private var worker: Job? = null
        private val current = MutableStateFlow<Status>(Status.Idle)
        val status = current.asStateFlow()

        fun start(context: Context, scan: SpotifyScan): Boolean {
            if (active != null || scan.result.isCancelled || (!scan.result.isActive && !scan.importAll)) return false
            try {
                context.startForegroundService(Intent(context, SpotifyScanService::class.java)) ?: return false
            } catch (_: RuntimeException) {
                return false
            }
            active = scan
            current.value = Status.Reading(scan.count.value)
            return true
        }

        fun cancelScan() {
            active?.result?.cancel()
            worker?.cancel()
        }
        fun reviewed(source: SpotifyPlaylist) {
            val report = current.value as? Status.Imported ?: return
            if (source !in report.review) return
            val remaining = report.review - source
            current.value = if (remaining.isEmpty()) Status.Idle else report.copy(review = remaining)
        }

        fun clear() { if (active == null) current.value = Status.Idle }
    }
}
