package com.fahadali.onemusic.ui.spotify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.nsd.NsdManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.system.Os
import android.util.Log
import androidx.core.content.ContextCompat
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.spotify.SpotifyAutoImport
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.spotify.PlayerSources.Command
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** One manually started receiver. Nothing is started at boot or when opening Spotify settings. */
class SoloistService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player = MutableStateFlow<ConnectPlayer?>(null)
    private var job: Job? = null
    @Volatile private var socket: WebSocket? = null
    private lateinit var audio: SoloistAudio
    private lateinit var session: MediaSession
    private val announcement = MutableStateFlow(SoloistDiscovery.State())
    private lateinit var discovery: SoloistDiscovery
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (player.value?.active == true) audio.interrupt()
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.soloist_title), NotificationManager.IMPORTANCE_LOW)
        )
        session = MediaSession(this, CHANNEL).apply {
            setSessionActivity(openPage())
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = command(PLAY)
                override fun onPause() = command(PAUSE)
                override fun onSkipToNext() = command(NEXT)
                override fun onSkipToPrevious() = command(PREVIOUS)
                override fun onSeekTo(pos: Long) = control(Command.SEEK, pos)
                override fun onStop() = stopSelf()
                override fun onCustomAction(action: String, extras: Bundle?) {
                    if (action == STOP) stopSelf()
                }
            })
        }
        discovery = SoloistDiscovery(getSystemService(NsdManager::class.java)) { state ->
            announcement.value = state
        }
        audio = SoloistAudio(this) { command(PAUSE) }
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action != START) {
            if (action == STOP || job == null) stopSelf() else command(action)
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        startForeground(ID, notification(getString(R.string.soloist_starting)))
        scope.launch {
            combine(player.filterNotNull(), announcement) { current, state -> current to state }.collect { (current, state) ->
                // Position syncs drive the player, but must not rebuild the settings page.
                val summary = ConnectPlayer(current.paired, current.active, current.playing, current.title)
                SoloistSetup.state.update { it.copy(player = summary, discovery = state) }
                show(current, state)
            }
        }
        scope.launch {
            graph.playbackClient.snapshot.map { it.playWhenReady }.distinctUntilChanged().collect { playing ->
                if (playing) PlayerSources.youtube()
            }
        }
        scope.launch {
            // A skip cancels the previous search. Never pair a late match with the new song.
            player.map { it?.matchKey() }.distinctUntilChanged().collectLatest { key ->
                if (key == null || Http.offlineMode()) return@collectLatest
                delay(350)
                val song = try {
                    graph.youtube.start()
                    SpotifyAutoImport.match(key.second) { query ->
                        graph.onlineSongSearch.songs(query).getOrThrow()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (song != null) player.update { if (it?.matchKey() == key) it.copy(match = song) else it }
            }
        }
        job = scope.launch {
            var error = 0
            try {
                withContext(Dispatchers.IO) { receive() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: SetupError) {
                error = failure.messageId
            } catch (_: Exception) {
                error = R.string.soloist_start_error
            } finally {
                SoloistSetup.state.value = SoloistSetup.State(message = error)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun ConnectPlayer.matchKey(): Pair<String, TrackMatcher.Target>? {
        if (!active || title.isBlank() || artist.isBlank() || !uri.startsWith("spotify:track:")) return null
        return uri to TrackMatcher.Target(title, artist, (position.durationMs / 1000).toInt().takeIf { it > 0 })
    }

    private suspend fun receive(): Unit = coroutineScope {
        val dir = SoloistRuntime.install(this@SoloistService)
        val data = File(dir, "data")
        val portFile = File(data, "ws.port")
        check(!portFile.exists() || portFile.delete())
        val fifo = File(dir, "pcm")
        fifo.delete()
        Os.mkfifo(fifo.path, 384) // 0600
        val multicast = applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock(CHANNEL)
        try {
            multicast?.acquire()
            launch { audio.listen(fifo) }
            val process = SoloistSetup.process(this@SoloistService, dir, listOf(
                "-v", "-n", SoloistDiscovery.NAME, "-D", data.path, "-C", File(dir, "cache").path, "-z", "256",
                "-w", "127.0.0.1:0",
            ), fifo)
            try {
                process.outputStream.close()
                // Drain diagnostics for the lifetime of the process. Only the local pairing
                // endpoint leaves this reader. Never record or forward the diagnostic stream.
                launch(Dispatchers.IO) {
                    process.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            if ("ZeroConf" !in line) continue
                            val target = SoloistDiscovery.parse(line)
                            if (target != null) {
                                Log.i("OneMusicConnect", "Received the pairing endpoint")
                                discovery.advertise(target)
                            } else if ("service on port" in line) {
                                Log.w("OneMusicConnect", "Unrecognised pairing endpoint format")
                            } else if ("Unable to initialize ZeroConf" in line) {
                                announcement.value = SoloistDiscovery.State(failed = true)
                            }
                        }
                    }
                }
                // A running process alone does not mean other clients can find us.
                launch {
                    delay(20_000)
                    announcement.update { if (it.name == null) it.copy(failed = true) else it }
                }
                val failed = CompletableDeferred<Unit>()
                var ticks = 0
                while (process.isAlive && !failed.isCompleted) {
                    if (socket == null && portFile.isFile) {
                        val port = portFile.readText().trim().toIntOrNull()
                        if (port != null && port in 1..65535) socket = connect(port, failed)
                    }
                    if (player.value == null && ++ticks > 150) throw SetupError(R.string.soloist_timeout)
                    delay(if (player.value == null) 200 else 750)
                }
                if (!process.isAlive && process.exitValue() == 10) throw SetupError(R.string.soloist_update_required)
                throw SetupError(R.string.soloist_start_error)
            } finally {
                discovery.close()
                socket?.cancel()
                socket = null
                process.destroy()
                if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        } finally {
            if (multicast?.isHeld == true) multicast.release()
            fifo.delete()
        }
    }

    private fun connect(port: Int, failed: CompletableDeferred<Unit>): WebSocket {
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).build()
        val request = Request.Builder().url("ws://127.0.0.1:$port").build()
        return client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (player.value == null && event.optString("type") !in setOf("auth_state", "playback_state", "state", "get_state")) return
                player.update { (it ?: ConnectPlayer()).event(event) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { failed.complete(Unit) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { failed.complete(Unit) }
        })
    }

    private fun command(action: String?) {
        if (action !in listOf(PLAY, PAUSE, NEXT, PREVIOUS) || player.value?.active != true) return
        socket?.send(JSONObject().put("type", "command").put("command", action).toString())
    }

    private fun control(action: Command, position: Long) {
        when (action) {
            Command.PLAY -> command(PLAY)
            Command.PAUSE -> command(PAUSE)
            Command.NEXT -> command(NEXT)
            Command.PREVIOUS -> command(PREVIOUS)
            Command.SHUFFLE, Command.REPEAT -> player.value?.takeIf { it.active }?.modeCommands(action)?.forEach {
                socket?.send(it.toString())
            }
            Command.SEEK -> if (player.value?.active == true) {
                socket?.send(JSONObject().put("type", "command").put("command", "seek")
                    .put("position_ms", position.coerceAtLeast(0)).toString())
            }
        }
    }

    private fun show(current: ConnectPlayer, state: SoloistDiscovery.State) {
        val text = when {
            !current.active && state.failed -> getString(R.string.soloist_discovery_failed)
            !current.active && state.name != null -> getString(R.string.soloist_select, state.name)
            !current.active -> getString(R.string.soloist_discovering)
            current.title.isBlank() -> getString(R.string.soloist_connected)
            else -> current.title
        }
        if (current.active && PlayerSources.spotify.value == null && current.playing && current.upcoming.isEmpty() &&
            (current.title.isNotBlank() || current.uri.isNotBlank())) {
            socket?.send(JSONObject().put("type", "command").put("command", "get_queue").put("limit", 10).toString())
        }
        PlayerSources.reportReceiver(when {
            current.active && current.title.isNotBlank() -> getString(
                if (current.playing) R.string.spotify_connect_playing else R.string.spotify_connect_paused, current.title)
            !current.active && !state.failed && state.name != null -> getString(R.string.soloist_available, state.name)
            else -> text
        })
        val wasPlaying = PlayerSources.spotify.value?.playing == true
        PlayerSources.receive(current, ::control)
        if (!wasPlaying && PlayerSources.spotify.value?.playing == true && graph.playbackClient.snapshot.value.playWhenReady) {
            scope.launch { graph.playbackActions.pause() }
        }
        session.isActive = current.active
        session.setSessionActivity(openPage())
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, text)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, current.artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, current.position.durationMs)
            .putString(MediaMetadata.METADATA_KEY_ART_URI, current.cover).build())
        val status = if (current.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SEEK_TO)
            .setState(status, current.position.positionMs, if (current.position.playing) current.position.speed else 0f,
                current.position.elapsedRealtimeMs)
            .addCustomAction(STOP, getString(R.string.soloist_stop), android.R.drawable.ic_menu_close_clear_cancel)
            .build())
        getSystemService(NotificationManager::class.java)!!.notify(ID, notification(text))
    }

    private fun openPage(): PendingIntent {
        val page = if (PlayerSources.spotify.value != null) Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        else Intent(this, SoloistActivity::class.java)
        return PendingIntent.getActivity(this, ID, page, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(this, ID, Intent(this, SoloistService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_music_import).setContentTitle(getString(R.string.soloist_title))
            .setContentText(text).setContentIntent(openPage()).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.soloist_stop), stop).build())
            .apply { if (session.isActive) setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)) }
            .build()
    }

    override fun onDestroy() {
        unregisterReceiver(noisy)
        discovery.close()
        scope.cancel()
        PlayerSources.disconnect()
        session.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "soloist_connect"
        private const val ID = 8035
        const val START = "start"
        const val STOP = "stop"
        const val NEXT = "skip_next"
        const val PREVIOUS = "skip_prev"
        const val PLAY = "play"
        const val PAUSE = "pause"
    }
}
