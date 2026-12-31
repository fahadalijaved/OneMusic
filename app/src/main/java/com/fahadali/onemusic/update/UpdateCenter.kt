package com.fahadali.onemusic.update

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.fahadali.onemusic.BuildConfig
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.update.AppUpdate
import com.fahadali.onemusic.engine.update.AppUpdates
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * New versions of the app, from GitHub ([AppUpdates]): looked for once a day while the setting is on ([lookIfDue]) and whenever the update
 * page asks ([look]). Its file is fetched by itself on Wi-Fi while that setting is on, or when the listener says so ([download]); it is
 * handed to Android's installer only on the listener's word ([install]). Android itself takes only a file signed with the same key as the
 * app that is there.
 */
class UpdateCenter(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val device: SettingsStore,
    private val updates: AppUpdates,
    private val network: () -> NetworkState,
    private val clock: () -> Long = System::currentTimeMillis,
    private val hand: (Context, File, AppUpdate) -> Unit = UpdateInstall::start,
    private val tellReady: (Context, AppUpdate) -> Unit = UpdateNotification::ready,
    private val installed: String = BuildConfig.VERSION_NAME,
) {
    sealed interface State {
        /** Not looked yet. */
        data object Idle : State
        data object Looking : State
        data object Newest : State

        /** GitHub could not be asked. */
        data object Unknown : State

        sealed interface Newer : State {
            val update: AppUpdate
        }

        data class Available(override val update: AppUpdate) : Newer
        data class Fetching(override val update: AppUpdate, val part: Float) : Newer

        /** Its file is there, whole: it waits for the listener's word. */
        data class Ready(override val update: AppUpdate) : Newer

        /** Android was handed the file. */
        data class Installing(override val update: AppUpdate) : Newer

        data class Failed(override val update: AppUpdate, val why: Why) : Newer
    }

    enum class Why { DOWNLOAD, INSTALL, OTHER_KEY }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The last thing begun; what comes after it waits for its end. */
    private var work: Job? = null

    private val folder get() = folder(context)

    private fun fileOf(update: AppUpdate) = File(folder, "OneMusic-${update.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")

    /** With the app opened: once a day, on any network, while the setting is on. */
    fun lookIfDue() {
        if (!settings[Keys.UPDATE_CHECK] || network() == NetworkState.OFFLINE) return
        val since = clock() - device[DeviceKeys.UPDATE_LOOKED]
        if (since in 0 until DAY_MS) return
        look()
    }

    fun look() {
        val before = _state.value
        if (work?.isActive == true || before is State.Installing) return
        _state.value = State.Looking
        work = scope.launch {
            when (val answer = updates.look()) {
                AppUpdates.Answer.Newest -> {
                    device[DeviceKeys.UPDATE_LOOKED] = clock()
                    withContext(Dispatchers.IO) { folder.deleteRecursively() }
                    _state.value = State.Newest
                }
                is AppUpdates.Answer.Newer -> {
                    device[DeviceKeys.UPDATE_LOOKED] = clock()
                    when {
                        isThere(answer.update) -> _state.value = State.Ready(answer.update)
                        settings[Keys.UPDATE_ON_WIFI] && network() == NetworkState.UNMETERED -> fetch(answer.update, byItself = true)
                        else -> _state.value = State.Available(answer.update)
                    }
                }
                // What was known stays known.
                AppUpdates.Answer.Unknown -> _state.value = before.takeIf { it is State.Newer } ?: State.Unknown
            }
        }
    }

    /** Fetches the newer version's file. */
    fun download() {
        val now = _state.value
        if (now !is State.Available && now !is State.Failed) return
        val update = (now as State.Newer).update
        begin { fetch(update) }
    }

    /** The listener does not want it now: what has come of it is dropped, and it can be fetched again. */
    fun cancel() {
        if (_state.value !is State.Fetching) return
        val running = work
        running?.cancel()
        begin { _state.update { if (it is State.Fetching) State.Available(it.update) else it } }
    }

    /** Has Android install the newer version, fetched first if its file is gone. */
    fun install() {
        val now = _state.value
        if (now !is State.Ready && now !is State.Failed) return
        val update = (now as State.Newer).update
        begin {
            if (!isThere(update)) fetch(update)
            if (!isThere(update)) return@begin
            _state.value = State.Installing(update)
            device[DeviceKeys.UPDATE_STARTED] = update.version
            withContext(Dispatchers.IO) {
                // The new version shows them once it is there, without asking for them again.
                keepNotes(update.version, update.notes)
                runCatching { hand(context, fileOf(update), update) }.onFailure {
                    Log.w(TAG, "the update could not be handed to Android: ${it::class.simpleName}")
                    fileOf(update).delete()
                    installEnded(Why.INSTALL)
                }
            }
        }
    }

    /** What became of it ([UpdateInstall]): the listener said no ([why] null: it can be tapped again), or Android did not take it. */
    fun installEnded(why: Why?) {
        device[DeviceKeys.UPDATE_STARTED] = ""
        _state.update { now -> if (now !is State.Newer) now else if (why == null) State.Ready(now.update) else State.Failed(now.update, why) }
    }

    /** What is new in the version that is installed: as it was kept when it was installed, else from its release; empty if it has none, null if GitHub could not be asked. */
    suspend fun installedNotes(): String? = withContext(Dispatchers.IO) {
        val kept = notesFile(installed)
        val known = runCatching { kept.readText().trim() }.getOrDefault("")
        if (known.isNotEmpty()) return@withContext known
        updates.notesOf(installed)?.also { if (it.isNotEmpty()) keepNotes(installed, it) }
    }

    /** Those of [version], and of the one that is installed until then. */
    private fun keepNotes(version: String, notes: String) {
        val mine = setOf(notesFile(version), notesFile(installed))
        runCatching {
            notesFolder(context).run { mkdirs(); listFiles()?.filter { it !in mine }?.forEach(File::delete) }
            notesFile(version).writeText(notes)
        }.onFailure { Log.w(TAG, "what is new could not be kept: ${it::class.simpleName}") }
    }

    private fun notesFile(version: String) = File(notesFolder(context), version.filter { it.isLetterOrDigit() || it == '.' || it == '-' } + ".md")

    /** [state] on the page, for its pictures. */
    @VisibleForTesting
    internal fun showForPicture(state: State) {
        _state.value = state
    }

    private fun begin(what: suspend () -> Unit) {
        val before = work
        work = scope.launch {
            before?.join()
            what()
        }
    }

    private suspend fun isThere(update: AppUpdate): Boolean = withContext(Dispatchers.IO) {
        fileOf(update).let { it.isFile && (update.size <= 0 || it.length() == update.size) }
    }

    /** [byItself]: nobody asked for it, so a failure is not said; it is offered instead. */
    private suspend fun fetch(update: AppUpdate, byItself: Boolean = false) {
        if (isThere(update)) {
            _state.value = State.Ready(update)
            return
        }
        _state.value = State.Fetching(update, 0f)
        withContext(Dispatchers.IO) {
            folder.deleteRecursively()
            folder.mkdirs()
        }
        val here = currentCoroutineContext()
        var shown = 0
        val whole = updates.fetch(update, fileOf(update)) { part ->
            // By whole percents: the page is not told more often than it can say.
            val percent = (part * 100).toInt()
            if (percent != shown && here.isActive) {
                shown = percent
                _state.value = State.Fetching(update, part)
            }
        }
        here.ensureActive()
        _state.value = when {
            whole -> State.Ready(update)
            byItself -> State.Available(update)
            else -> State.Failed(update, Why.DOWNLOAD)
        }
        if (whole) tellReady(context, update)
    }

    companion object {
        private const val TAG = "OM/Update"
        private const val DAY_MS = 24L * 60 * 60 * 1000

        /** Where the newer version's file waits. */
        fun folder(context: Context) = File(context.cacheDir, "update")

        /** Where it is kept what is new in a version. Not in a backup: it belongs to the app that is installed. */
        @VisibleForTesting
        internal fun notesFolder(context: Context) = File(context.noBackupFilesDir, "update-notes")
    }
}
