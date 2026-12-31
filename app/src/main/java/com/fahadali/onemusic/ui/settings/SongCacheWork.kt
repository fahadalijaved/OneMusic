package com.fahadali.onemusic.ui.settings

import com.fahadali.onemusic.engine.lyrics.LyricsCache
import com.fahadali.onemusic.engine.lyrics.translate.LyricsTranslation
import com.fahadali.onemusic.engine.playback.cache.AudioCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Storage and data asks of the song cache. Both calls touch the disk and do it off the main thread themselves. */
interface SongCache {
    /** What the cache holds on disk, in bytes. */
    suspend fun sizeBytes(): Long

    /** Empties it. Read-ahead stops first, so nothing playback waits on is held while the files go. */
    suspend fun clear()

    companion object {
        /**
         * The songs' cache, and with it the lyrics fetched for them ([lyrics]: cacheDir/lyrics) and their translations ([translations]:
         * cacheDir/lyrics/translations), read and cleared on IO.
         */
        fun of(
            cache: () -> AudioCache,
            lyrics: (() -> LyricsCache)? = null,
            translations: (() -> LyricsTranslation)? = null,
        ): SongCache = object : SongCache {
            override suspend fun sizeBytes(): Long =
                cache().sizeBytes() + withContext(Dispatchers.IO) { (lyrics?.invoke()?.sizeBytes() ?: 0L) + (translations?.invoke()?.sizeBytes() ?: 0L) }

            override suspend fun clear() {
                cache().clear()
                withContext(Dispatchers.IO) {
                    lyrics?.invoke()?.clear()
                    translations?.invoke()?.clear()
                }
            }
        }
    }
}

/**
 * Storage and data's song cache rows: how much the cache holds ([state]), worked out again on [refresh] (the page coming back) and
 * after a [clear]. One clear at a time; a size asked for while one runs waits for it. The jobs run in [scope] (the app's), so
 * leaving the page never stops a clear half-way; [cache] is first touched there, never on the main thread.
 */
class SongCacheWork(private val scope: CoroutineScope, private val cache: () -> SongCache) {

    sealed interface State {
        /** Being worked out for the first time. */
        data object Measuring : State

        /** [bytes] on disk. */
        data class Used(val bytes: Long) : State

        /** A clear is under way. */
        data object Clearing : State

        /** The cache could not be read; the page shows no size. */
        data object Unknown : State
    }

    /** How a clear ended, for the page to say. */
    enum class Outcome { CLEARED, FAILED }

    private val current = MutableStateFlow<State>(State.Measuring)
    val state: StateFlow<State> = current.asStateFlow()

    private val outcomeChannel = Channel<Outcome>(Channel.BUFFERED)

    /** Clears not yet reported; read by one page at a time. */
    val outcomes: Flow<Outcome> = outcomeChannel.receiveAsFlow()

    @Volatile
    private var measuring: Job? = null

    /** Works the size out again (unless a clear is running: it does so when it ends). */
    fun refresh() {
        if (current.value == State.Clearing) return
        measuring?.cancel()
        measuring = scope.launch {
            val bytes = measure()
            current.update { shown -> if (shown == State.Clearing) shown else bytes?.let(State::Used) ?: State.Unknown }
        }
    }

    /** Empties the cache, unless a clear is already running. The size is worked out again once it is done. */
    fun clear() {
        while (true) {
            val shown = current.value
            if (shown == State.Clearing) return
            if (current.compareAndSet(shown, State.Clearing)) break
        }
        measuring?.cancel()
        scope.launch {
            val cleared = try {
                cache().clear()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            current.value = measure()?.let(State::Used) ?: State.Unknown
            outcomeChannel.send(if (cleared) Outcome.CLEARED else Outcome.FAILED)
        }
    }

    /** The cache's size, or null when it cannot be read. */
    private suspend fun measure(): Long? = try {
        cache().sizeBytes()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
