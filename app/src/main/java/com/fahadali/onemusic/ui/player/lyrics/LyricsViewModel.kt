package com.fahadali.onemusic.ui.player.lyrics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsChoices
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsResult
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.ProviderState
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters
import com.fahadali.onemusic.engine.lyrics.translate.LyricsTranslation
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.youtube.LocaleTags
import com.fahadali.onemusic.ui.spotify.PlayerSources
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.share.LyricsPicker
import com.fahadali.onemusic.share.LyricsShareRequest
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The settings that change which lyrics a song gets: the sources turned on and their order. Emits once at first and again only when
 * they change, so a write to any other setting (the blur, the timing) never looks the lyrics up again.
 */
fun lyricsSourceChanges(settings: SettingsStore): Flow<List<String>> = settings.flow(Keys.LYRICS_SOURCES) // A StateFlow: equal values are never emitted twice.

/** What the lyrics show for the current song, with what the timing and source sheets need. */
data class LyricsUi(
    /** The song looked up (null: nothing playing yet, or lyrics not asked for). */
    val track: LyricsTrack? = null,
    val content: LyricsContent = LyricsContent.Loading,
    /** Where the lyrics shown came from. */
    val source: LyricsSource? = null,
    /** How each source asked fared (the source sheet's rows). */
    val states: Map<LyricsSource, ProviderState> = emptyMap(),
    /** The source picked for this song in the source sheet; null: automatic. */
    val chosen: LyricsSource? = null,
    /** This song's own timing (ms), or null when it has none. */
    val songOffsetMs: Int? = null,
    /** Every song's timing (ms; Settings > Lyrics > Default timing). */
    val globalOffsetMs: Int = 0,
    /** How the translation (or pronunciation) under the lines is doing. */
    val subs: SubState = SubState.OFF,
) {
    /** The timing the lyrics are drawn with: every song's, plus this song's own. */
    val offsetMs: Int get() = (globalOffsetMs + (songOffsetMs ?: 0)).coerceIn(-LyricsChoices.MAX_OFFSET_MS, LyricsChoices.MAX_OFFSET_MS)
}

/** The lines under the lyrics: none asked, being fetched, shown, or nothing to show (the song is already in that language, or offline). */
enum class SubState { OFF, LOADING, TRANSLATED, ROMANIZED, SAME_LANGUAGE, UNAVAILABLE }

/** Something to tell the reader once. */
sealed interface LyricsNotice {
    /** The translation was asked for, and the song is already in [languageCode]. */
    data class SameLanguage(val languageCode: String) : LyricsNotice
}

/**
 * The lyrics of the song playing, for Now Playing's lyrics view and its sheets.
 *
 * Lyrics are looked up only while asked for ([setActive]: lyrics mode is on): a new song, a change to the sources or their order
 * (Settings > Lyrics > Sources; an unrelated settings write asks nothing) looks again. A song from YouTube
 * Music is looked up at once (its video id is enough); a song on the phone waits for its length (the cache keeps it by length, and
 * LRCLIB matches by it). Each lookup carries a generation: an answer for a song no longer playing is dropped.
 *
 * Translation (Settings > Lyrics > Translation, or More > Translate lyrics; off by default): once the lyrics show, their translation
 * (or, with Show pronunciation, the lines in Latin letters) is fetched on [io] and handed to the view as sub lines; it never delays the
 * lyrics, and offline or refused it is silently left off.
 *
 * Every repository and translation call runs on [io]; nothing here touches the disk or the network on the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsViewModel(
    private val repository: () -> LyricsRepository,
    private val choices: LyricsChoices,
    private val settings: SettingsStore,
    /** The song playing and its length (0 while unknown). */
    current: Flow<Pair<Song?, Long>>,
    /** Offline mode is on (the offline state then offers to turn it off). */
    private val offlineMode: () -> Boolean,
    /** A song's downloaded file, when it has one (read on [io]). */
    private val downloadedUri: (String) -> String? = { null },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Translates lines (made on first use). */
    private val translation: () -> LyricsTranslation? = { null },
    /** The language the reader reads (the app's, else the phone's), for "translate into the app's language". */
    private val readerLanguage: () -> String = { Locale.getDefault().toLanguageTag() },
) : ViewModel() {

    private val mutable = MutableStateFlow(LyricsUi())
    val ui: StateFlow<LyricsUi> = mutable.asStateFlow()

    private val active = MutableStateFlow(false)

    /** Asked again ("Search again", a source picked): the count goes up, and whether the cache is skipped. */
    private val again = MutableStateFlow(Again(0, force = false))

    private data class Again(val count: Int, val force: Boolean)

    /** The lookup under way's generation; an answer from an older one is dropped. */
    private var generation = 0L

    /** Lookups run (tests). */
    var lookups = 0
        private set

    private val noticeFlow = MutableSharedFlow<LyricsNotice>(extraBufferCapacity = 4)

    /** Things to say once (a toast). */
    val notices: SharedFlow<LyricsNotice> = noticeFlow.asSharedFlow()

    /** The translation was just turned on here: a song already in that language is then said to be. */
    private var announceSameLanguage = false

    /** Picking lines to share, and the lines its picks index into (kept here so a fold or a rotation keeps them). */
    val picker = LyricsPicker()
    var pickedLines: List<LyricLine>? = null

    /** The lines picked to share, waiting for the share sheet (kept here so a rotation keeps them). */
    var shareRequest: LyricsShareRequest? = null

    init {
        val wanted = current
            .map { (song, duration) -> song?.let { Wanted(it, duration) } }
            .distinctUntilChanged { a, b -> a?.song?.videoId == b?.song?.videoId && a?.ready == b?.ready }
        val sources = lyricsSourceChanges(settings)
        viewModelScope.launch {
            combine(wanted, sources, active, again) { w, s, on, a -> Request(w, s, on, a) }
                .distinctUntilChanged()
                .collectLatest { load(it) }
        }
        viewModelScope.launch {
            combine(settings.flow(Keys.LYRICS_OFFSET_MS), choices.songs) { global, songs -> global to songs }.collect { (global, songs) ->
                mutable.update { it.copy(globalOffsetMs = global, songOffsetMs = it.track?.let { t -> songs[t.key]?.offsetMs }) }
            }
        }
        viewModelScope.launch {
            val shown = mutable
                .map { (it.content as? LyricsContent.Lines)?.let { c -> Shown(c.key, c.original) } }
                .distinctUntilChanged { a, b -> a?.key == b?.key && a?.lines === b?.lines }
            launch { combine(shown, settings.flow(Keys.LYRICS_HINDI), ::Pair).collectLatest { (s, word) -> if (s != null) loadLetters(s, HindiLetters.Letters.of(word)) } }
            combine(
                shown,
                settings.flow(Keys.LYRICS_TRANSLATE),
                settings.flow(Keys.LYRICS_ROMANIZE),
                settings.flow(Keys.LYRICS_TRANSLATION_LANGUAGE),
                settings.flow(Keys.LYRICS_HINDI),
            ) { s, translate, romanize, language, letters -> SubRequest(s, translate, romanize, language, latin = letters == HindiLetters.Letters.ROMAN.word) }
                .distinctUntilChanged()
                .collectLatest { loadSubs(it) }
        }
    }

    /** [lines] are as their source has them, whatever letters they are shown in. */
    private class Shown(val key: String, val lines: List<LyricLine>)

    /** Hindi and Punjabi lyrics in the letters the listener chose; Urdu's own spelling follows once a translation into Urdu has it. */
    private suspend fun loadLetters(shown: Shown, letters: HindiLetters.Letters) {
        setLines(shown, withContext(io) { HindiLetters.write(shown.lines, letters) })
        if (letters != HindiLetters.Letters.URDU || !HindiLetters.isIn(shown.lines)) return
        val service = translation() ?: return
        val answer = withContext(io) { runCatching { service.translate(shown.key, shown.lines, URDU, offlineMode()) }.getOrNull() }
        if (answer !is LyricsTranslation.Result.Translated) return
        setLines(shown, withContext(io) { HindiLetters.write(shown.lines, letters, HindiLetters.spelling(shown.lines.map { it.text }, answer.lines.map { it.text })) })
    }

    private fun setLines(shown: Shown, written: List<LyricLine>) = mutable.update { ui ->
        val lines = ui.content as? LyricsContent.Lines
        // Another song by now, or nothing new: the page keeps the list it has.
        if (lines == null || lines.key != shown.key || lines.original !== shown.lines || lines.lines == written) ui else ui.copy(content = lines.copy(lines = written))
    }

    /** [latin]: Hindi lyrics are shown in Latin letters. */
    private data class SubRequest(val shown: Shown?, val translate: Boolean, val romanize: Boolean, val language: String, val latin: Boolean)

    /** The language lyrics are translated into, as the endpoint wants it: the one chosen, else the reader's. */
    fun targetLanguage(): String {
        val chosen = settings[Keys.LYRICS_TRANSLATION_LANGUAGE]
        if (chosen.isNotBlank()) return chosen
        val reader = readerLanguage()
        return if (LocaleTags.isChineseTag(reader)) LocaleTags.translationWireTarget(reader)
        else Locale.forLanguageTag(reader).language.ifBlank { "en" }
    }

    private suspend fun loadSubs(request: SubRequest) {
        val shown = request.shown
        val service = translation()
        if (shown == null || service == null || (!request.translate && !request.romanize) || shown.lines.all { it.isGap }) {
            setSubs(shown?.key, null, SubState.OFF)
            return
        }
        setSubs(shown.key, null, SubState.LOADING)
        val target = targetLanguage()
        // Offline mode: what is already on the phone, nothing asked for.
        val cachedOnly = offlineMode()
        var sameLanguage = false
        if (request.translate) {
            when (val result = withContext(io) { runCatching { service.translate(shown.key, shown.lines, target, cachedOnly) }.getOrNull() }) {
                is LyricsTranslation.Result.Translated -> return setSubs(shown.key, result.lines, SubState.TRANSLATED)
                is LyricsTranslation.Result.SameLanguage -> {
                    sameLanguage = true
                    if (announceSameLanguage) noticeFlow.tryEmit(LyricsNotice.SameLanguage(target))
                }
                else -> if (!request.romanize) return setSubs(shown.key, null, SubState.UNAVAILABLE)
            }
            announceSameLanguage = false
        }
        // Lines that are in Latin letters already need no second one that says the same.
        val latin = request.latin && HindiLetters.isIn(shown.lines)
        if (request.romanize && !latin) {
            val result = withContext(io) { runCatching { service.romanize(shown.key, shown.lines, target, cachedOnly) }.getOrNull() }
            if (result is LyricsTranslation.RomanizationResult.Romanized) return setSubs(shown.key, result.lines, SubState.ROMANIZED)
        }
        setSubs(shown.key, null, if (sameLanguage) SubState.SAME_LANGUAGE else if (latin) SubState.OFF else SubState.UNAVAILABLE)
    }

    /** Hands [subs] to the lines of the song with [key] (an answer for another song is dropped). */
    private fun setSubs(key: String?, subs: List<LyricLine>?, state: SubState) {
        mutable.update { ui ->
            val lines = ui.content as? LyricsContent.Lines
            if (lines == null || lines.key != key) return@update ui.copy(subs = if (key == null) SubState.OFF else ui.subs)
            ui.copy(content = if (lines.subs === subs) lines else lines.copy(subs = subs), subs = state)
        }
    }

    /** More > Translate lyrics: the translation on or off (the setting; on, a song already in that language says so). */
    fun toggleTranslation() {
        val on = !settings[Keys.LYRICS_TRANSLATE]
        announceSameLanguage = on
        settings[Keys.LYRICS_TRANSLATE] = on
        if (on && mutable.value.subs == SubState.SAME_LANGUAGE) noticeFlow.tryEmit(LyricsNotice.SameLanguage(targetLanguage()))
    }

    private class Wanted(val song: Song, val durationMs: Long) {
        /** Whether it can be looked up now: a YouTube Music song at once, a song on the phone once its length is known. */
        val ready: Boolean get() = durationMs > 0 || LyricsTrack.of(song).videoId != null

        override fun equals(other: Any?) = other is Wanted && other.song.videoId == song.videoId && other.ready == ready

        override fun hashCode() = song.videoId.hashCode() * 31 + ready.hashCode()
    }

    private data class Request(val wanted: Wanted?, val sources: List<String>, val active: Boolean, val again: Again)

    /** Lyrics mode is on ([on]) or off: lookups run only while on. */
    fun setActive(on: Boolean) {
        active.value = on
    }

    /** Whether the lyrics of [song] itself are there to show (not the last song's, nor a notice that there are none). */
    fun has(song: Song?): Boolean {
        val shown = mutable.value
        return song != null && shown.content is LyricsContent.Lines && shown.track?.mediaId == song.videoId
    }

    private suspend fun load(request: Request) {
        val wanted = request.wanted
        val gen = ++generation
        if (wanted == null || !request.active) return
        if (!wanted.ready) {
            mutable.update { it.copy(track = null, content = LyricsContent.Loading, source = null, states = emptyMap()) }
            return
        }
        val track = withContext(io) {
            LyricsTrack.of(wanted.song, wanted.durationMs, runCatching { downloadedUri(wanted.song.videoId) }.getOrNull())
        }
        val sameSong = mutable.value.track?.key == track.key
        mutable.update {
            it.copy(
                track = track,
                content = if (sameSong && it.content is LyricsContent.Lines) it.content else LyricsContent.Loading,
                states = if (sameSong) it.states else emptyMap(),
                source = if (sameSong) it.source else null,
            )
        }
        lookups++
        val result = withContext(io) {
            choices.load()
            repository().forTrack(track, force = request.again.force)
        }
        // In the listener's letters from the first moment on.
        val written = (result as? LyricsResult.Found)?.let { withContext(io) { HindiLetters.write(it.lines, HindiLetters.Letters.of(settings[Keys.LYRICS_HINDI])) } }
        if (gen != generation) return
        val chosen = choices.sourceOf(track.key)
        mutable.update {
            it.copy(
                track = track,
                content = contentOf(track, result, written),
                source = (result as? LyricsResult.Found)?.source,
                states = statesOf(result),
                chosen = chosen,
                songOffsetMs = choices.offsetOf(track.key),
            )
        }
    }

    private fun contentOf(track: LyricsTrack, result: LyricsResult, written: List<LyricLine>?): LyricsContent = when (result) {
        is LyricsResult.Found -> LyricsContent.Lines(track.key, written ?: result.lines, result.sync, original = result.lines)
        is LyricsResult.NotFound, LyricsResult.Error -> LyricsContent.NotFound
        LyricsResult.Offline -> LyricsContent.Offline(offlineMode())
    }

    private fun statesOf(result: LyricsResult): Map<LyricsSource, ProviderState> = when (result) {
        is LyricsResult.Found -> result.others + (result.source to ProviderState.FOUND)
        is LyricsResult.NotFound -> result.tried.associateWith { ProviderState.NOT_FOUND }
        else -> emptyMap()
    }

    // ---------------------------------------------------------------- the source sheet

    /** The sources turned on, in their order (the source sheet's rows); the song's own file first when it has one. */
    fun sourcesShown(): List<LyricsSource> {
        val enabled = LyricsSource.enabled(settings[Keys.LYRICS_SOURCES])
        val file = mutable.value.track?.localUri != null
        return if (file) listOf(LyricsSource.EMBEDDED) + enabled else enabled
    }

    /** Asks [source] alone for the song (a row the race did not reach). */
    fun fetchOne(source: LyricsSource) {
        val track = mutable.value.track ?: return
        if (mutable.value.states[source] == ProviderState.FETCHING) return
        mutable.update { it.copy(states = it.states + (source to ProviderState.FETCHING)) }
        viewModelScope.launch {
            val state = withContext(io) { repository().fetchOne(track, source) }
            mutable.update { if (it.track?.key == track.key) it.copy(states = it.states + (source to state)) else it }
        }
    }

    /** Picks [source] for this song (null: automatic), and shows its lyrics. */
    fun choose(source: LyricsSource?) {
        val track = mutable.value.track ?: return
        mutable.update { it.copy(chosen = source) }
        viewModelScope.launch {
            withContext(io) { repository().choose(track, source) }
            again.update { Again(it.count + 1, force = false) }
        }
    }

    /** "Search again": forgets this song's lyrics and its picked source, and looks again from the sources. */
    fun searchAgain() {
        val track = mutable.value.track ?: return
        mutable.update { it.copy(content = LyricsContent.Loading, states = emptyMap(), chosen = null) }
        viewModelScope.launch {
            withContext(io) { repository().forget(track) }
            again.update { Again(it.count + 1, force = true) }
        }
    }

    // ---------------------------------------------------------------- timing

    /** Sets this song's own timing ([ms]; null: none, every song's applies). Seen at once; written to disk a second later. */
    fun setSongOffset(ms: Int?) {
        val track = mutable.value.track ?: return
        mutable.update { it.copy(songOffsetMs = ms) }
        viewModelScope.launch { choices.setOffset(track.key, ms) }
    }

    /** Sets every song's timing ([ms]). */
    fun setGlobalOffset(ms: Int) {
        settings[Keys.LYRICS_OFFSET_MS] = ms
    }

    companion object {
        /** Urdu, as the translation is asked for it. */
        private const val URDU = "ur"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val graph = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!.graph
                LyricsViewModel(
                    repository = { graph.lyricsRepository },
                    choices = graph.lyricsChoices,
                    settings = graph.settings,
                    current = combine(graph.playbackClient.snapshot, PlayerSources.spotify) { local, track ->
                        if (track != null) track.lyricsSong() to track.position.durationMs
                        else local.current to local.durationMs
                    },
                    offlineMode = { graph.device[DeviceKeys.OFFLINE_MODE] },
                    downloadedUri = { id -> graph.downloads.fileFor(id)?.uri },
                    translation = { graph.lyricsTranslation },
                )
            }
        }
    }
}
