package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.contextEntryKey
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Waits between tries of a page that did not come: one dropped request no longer ends a long playlist's fill-in. */
val FILL_IN_RETRIES_MS = longArrayOf(2_000L, 5_000L, 15_000L)

/** How long the first page stays on screen alone before the fill-in spends the connection on the second. */
const val FILL_IN_START_DELAY_MS = 150L

/** [attempt], then again after each of [waitsMs] while it answers null; null if it never answers. */
suspend fun <T : Any> retryingOrNull(waitsMs: LongArray, attempt: suspend () -> T?): T? {
    attempt()?.let { return it }
    for (wait in waitsMs) {
        delay(wait)
        attempt()?.let { return it }
    }
    return null
}

/** An online page's track list as the fill-in has it so far. [continuation] is null once the list has nothing more. */
data class FilledPage(
    val songs: List<Song>,
    val suggested: List<Song> = emptyList(),
    val continuation: String? = null,
)

/**
 * The rest of a page's tracks after its first response, one emission per page that adds something.
 *
 * Waits [FILL_IN_START_DELAY_MS] first, so the first page is drawn before the second is asked for. Each page is fetched through
 * [more] with [retryingOrNull] over [retries]; one that never comes ends the walk with what is there. Rows are merged by
 * [contextEntryKey] (a playlist may hold a song twice, as two entries), suggestions by video id and apart from the songs. A page
 * of known rows alone ends the walk too: the feed has looped back rather than run dry with a token still attached. One without any
 * row does not (a hundred songs in a row may be gone from YouTube), until [EMPTY_PAGES] of them come together. Rows with no art take
 * [artworkFallback].
 */
fun fillIn(
    first: FilledPage,
    artworkFallback: String?,
    more: suspend (String) -> OnlineMusic.SongPage?,
    retries: LongArray = FILL_IN_RETRIES_MS,
): Flow<FilledPage> = flow {
    var page = first
    var next = first.continuation ?: return@flow
    var empty = 0
    delay(FILL_IN_START_DELAY_MS)
    while (true) {
        val token = next
        val fetched = retryingOrNull(retries) { more(token) } ?: return@flow
        val known = page.songs.mapTo(HashSet()) { it.contextEntryKey() }
        val added = fetched.songs.filter { known.add(it.contextEntryKey()) }.withArtwork(artworkFallback)
        val knownVideoIds = (page.songs + added).mapTo(HashSet()) { it.videoId }
        val knownSuggested = page.suggested.mapTo(HashSet()) { it.videoId }
        val addedSuggested = fetched.suggested
            .filter { it.videoId !in knownVideoIds && knownSuggested.add(it.videoId) }
            .withArtwork(artworkFallback)
        if (added.isEmpty() && addedSuggested.isEmpty()) {
            if (!fetched.isEmpty || ++empty == EMPTY_PAGES) return@flow
            next = fetched.continuation ?: return@flow
            continue
        }
        empty = 0
        page = FilledPage(page.songs + added, page.suggested + addedSuggested, fetched.continuation)
        emit(page)
        next = fetched.continuation ?: return@flow
    }
}

/** So many pages without a row, one after the other, are the end of a list. */
internal const val EMPTY_PAGES = 5

/** Nothing on it can be shown: its songs are gone from YouTube. */
internal val OnlineMusic.SongPage.isEmpty: Boolean get() = songs.isEmpty() && suggested.isEmpty()
