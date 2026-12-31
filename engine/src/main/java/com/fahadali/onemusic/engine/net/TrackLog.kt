package com.fahadali.onemusic.engine.net

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * The app's own record of how each track came to be playing, as text you can
 * paste somewhere.
 *
 * Diagnosing why a track played from the wrong source, at the wrong bitrate,
 * or not at all has meant plugging the phone in and reading `adb logcat` — and
 * the answer is usually in a stretch lasting a few seconds that has already
 * scrolled past by the time anyone notices something sounded wrong. This keeps
 * that stretch.
 *
 * ### Why not read logcat
 *
 * The obvious implementation shells out to `logcat`, and it works. But from
 * Android 13 an app that does so trips a system consent dialog — *"Allow
 * OneMusic to access all device logs?"* — which appears whenever the process
 * happens to spawn, asks for far more than this needs, and puts every other
 * app's output within reach of a paste made from a music player. None of that
 * is a reasonable price for a debug button.
 *
 * So the lines are kept here on the way past instead. Nothing is read back
 * from the system, no permission is involved, no dialog can appear, and what
 * ends up on the clipboard is only ever what this app itself wrote.
 *
 * ### What gets kept
 *
 * Only the paths that decide how a track plays: the resolver, the cache and
 * the player. Deliberately not the
 * feeds, the artwork, the lyrics or the library — a paste that includes
 * everything is one nobody reads to the end of, and none of it has ever been
 * the answer to "why did this song sound wrong".
 *
 * ### Which lines are whose
 *
 * Every line is filed against the track it is about, and reading the log back
 * is a question about a track rather than about a stretch of time — see
 * [about] and [forTrack]. This app does most of a track's work nowhere near
 * the moment that track is playing: it is resolved while the one before it
 * plays, and the first seconds of every track are spent resolving the *next*
 * one. So "the last thirty seconds of log" is never the same thing as "this
 * song's story", and asking for one by way of the other pastes the wrong
 * song's log almost every time.
 *
 * Call [d], [w] and [e] exactly where `Log.d`/`w`/`e` would go; debug builds
 * echo them to logcat as well, under their `OM/<Area>` tags.
 */
/**
 * Copy Log is shared, pasted into issue reports and sent to maintainers.
 * Signed media URLs and auth headers must not travel with it.
 */
internal fun redactSensitive(message: String): String {
    var out = message
    for (pattern in REDACTIONS) out = pattern.replace(out, "$1<redacted>")
    return out
}

/**
 * Compiled once: every TrackLog line runs through these, playback included.
 * `lsig` is googlevideo's second signature, `pot` a PoToken; header values run
 * to end of line. The account's cookie, its SAPISID hashes and its visitor data
 * never reach a line whole, in a URL, a header or a JSON body.
 */
private val REDACTIONS = listOf(
    Regex(
        """(?i)([?&](?:access_token|token|sig|lsig|signature|api_?key|key|auth|proof|cookie|pot|session|secret|code|password|visitor_?data)=)[^&\s]+""",
    ),
    Regex("""(?i)(authorization:\s*(?:bearer|token|basic|sapisidhash|sapisid1phash|sapisid3phash)\s+)[^\s,]+"""),
    Regex("""(?i)(x-goog-visitor-id:\s*)[^\s,]+"""),
    Regex("""(?i)((?:set-)?cookie:\s*)[^\r\n]+"""),
    Regex("""(?i)("(?:visitorData|poToken|cookie)"\s*:\s*")[^"]*"""),
)

object TrackLog {
    /**
     * Where each line is echoed as it is logged — logcat on the phone's debug
     * builds. The held lines are recorded regardless.
     */
    @Volatile
    var echo: ((level: Char, tag: String, message: String, error: Throwable?) -> Unit)? = null

    /** The platform's own closing lines for an exported log's header — the build, the device. */
    @Volatile
    var headerLines: () -> List<String> = { emptyList() }


    // ── Writing ─────────────────────────────────────────────────────────────

    // logcat is only worth writing to in a debug build — nothing in prod ever
    // reads it (see the class doc), so a release build skips straight to
    // record(), which is what Copy Log actually depends on.

    fun d(tag: String, message: String, about: String? = working.get()) {
        val safe = redactSensitive(message)
        echo?.invoke('D', tag, safe, null)
        record('D', safe, about)
    }

    fun i(tag: String, message: String, about: String? = working.get()) {
        val safe = redactSensitive(message)
        echo?.invoke('I', tag, safe, null)
        record('I', safe, about)
    }

    fun w(tag: String, message: String, about: String? = working.get()) {
        val safe = redactSensitive(message)
        echo?.invoke('W', tag, safe, null)
        record('W', safe, about)
    }

    fun w(tag: String, message: String, error: Throwable, about: String? = working.get()) {
        val safe = redactSensitive(message)
        echo?.invoke('W', tag, safe, error)
        record('W', withTrace(message, error), about)
    }

    fun e(tag: String, message: String, about: String? = working.get()) {
        val safe = redactSensitive(message)
        echo?.invoke('E', tag, safe, null)
        record('E', safe, about)
    }

    fun e(tag: String, message: String, error: Throwable, about: String? = working.get()) {
        val safe = redactSensitive(message)
        echo?.invoke('E', tag, safe, error)
        record('E', withTrace(message, error), about)
    }

    /**
     * The line recorded for a message with an error: redacted as a whole,
     * trace included — exception messages are where full signed URLs land
     * (a data source's HTTP error carries the request URL).
     */
    internal fun withTrace(message: String, error: Throwable): String =
        redactSensitive("$message\n${error.stackTraceToString()}")

    // ── Whose line is it ────────────────────────────────────────────────────

    /** The track whose work this thread is doing, if it is doing any. */
    private val working = ThreadLocal<String?>()

    /**
     * A coroutine context that files everything logged inside it against [id].
     *
     *     scope.async(Dispatchers.IO + TrackLog.about(videoId)) { … }
     *
     * The alternative is passing an id down to every call that logs, and the
     * lines worth having are exactly the ones furthest from anyone who knows
     * which track they are for: a fetch inside a player-script run inside a
     * stream extraction inside a resolve. None of those layers has any other use for
     * a track id, and threading one through all of them to serve a debug button
     * would be a worse trade than the button is worth.
     *
     * Carried as a [kotlinx.coroutines.ThreadContextElement] rather than a bare
     * thread local because that work hops threads constantly —
     * `withContext(IO)` for a fetch, `Dispatchers.Default` for the JS engine —
     * and this follows it, including into every child coroutine.
     */
    fun about(id: String?): CoroutineContext = working.asContextElement(id)

    private class Line(val at: Long, val level: Char, val text: String, val track: String?)

    private val lines = ArrayDeque<Line>()

    /** Total characters held, so the buffer is bounded by size rather than by count. */
    private var held = 0

    /**
     * Bounded by bytes rather than by line count: one `callExport result` line
     * carrying a search response is worth several hundred ordinary lines, and a
     * limit that counts them the same either wastes memory or throws away the
     * history that matters.
     */
    private fun record(level: Char, message: String, about: String?) {
        val text = if (message.length > MAX_LINE_CHARS) {
            message.take(MAX_LINE_CHARS) + "…(${message.length - MAX_LINE_CHARS} more)"
        } else {
            message
        }
        synchronized(lines) {
            lines.addLast(Line(System.currentTimeMillis(), level, text, about))
            held += text.length
            while (held > MAX_HELD_CHARS && lines.isNotEmpty()) {
                held -= lines.removeFirst().text.length
            }
        }
    }

    // ── Reading ─────────────────────────────────────────────────────────────

    /**
     * Wall-clock times at which each track became the current one.
     *
     * Only a floor for tracks with no lines of their own, now that lines say
     * which track they are about: a track served whole from the disk cache is
     * resolved by nobody and would otherwise have no start at all.
     */
    private val startedAt = ConcurrentHashMap<String, Long>()

    fun onTrackStarted(videoId: String) {
        if (startedAt.size >= MAX_REMEMBERED) startedAt.clear()
        startedAt[videoId] = System.currentTimeMillis()
    }

    /**
     * The log for [song]: the lines about that track, plus the ones about
     * nothing in particular, from where its own story starts.
     *
     * Both halves of that are the fix for the same bug, and a plain time window
     * gets both of them wrong:
     *
     *  - **Where it starts.** A track is resolved while the track *before* it
     *    is still playing — that is what read-ahead is — so the resolve that
     *    decides its source, its bitrate and whether it plays at all sits
     *    minutes earlier than the moment the queue reached it. No window
     *    measured back from the selection reaches that.
     *  - **What is in it.** The first seconds of every track are spent
     *    resolving the next one, so a window running from the selection to now
     *    is largely the *following* song's story: its ladder, its client walk,
     *    its read-ahead. That is what a paste taken a few seconds into a track
     *    was almost entirely made of.
     *
     * Falling back to everything held is still the right way to be wrong for a
     * track nothing was ever filed against — one served whole from the disk
     * cache, or the track a cold start resumes on.
     */
    suspend fun forTrack(song: Song): String = withContext(Dispatchers.Default) {
        val held = synchronized(lines) { lines.toList() }
        val from = listOfNotNull(
            held.firstOrNull { it.track == song.videoId }?.at,
            startedAt[song.videoId]?.minus(LEAD_IN_MS),
        ).minOrNull()
        val since = held.filter { from == null || it.at >= from }
        val window = since.filter { it.track == null || it.track == song.videoId }
        header(song, from, window.size, since.size - window.size) + "\n" +
            window.joinToString("\n") { "${CLOCK.format(Date(it.at))} ${it.level} ${it.text}" } +
            "\n"
    }

    /** The last lines held, whatever they are about: at most [chars] of them, the newest at the end. */
    fun recent(chars: Int): String {
        val held = synchronized(lines) { lines.toList() }
        var room = chars
        val kept = held.asReversed().takeWhile { line ->
            room -= line.text.length + CLOCK_CHARS
            room >= 0
        }
        val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return kept.asReversed().joinToString("\n") { "${clock.format(Date(it.at))} ${it.level} ${it.text}" }
    }

    // ── The part that isn't the log ─────────────────────────────────────────

    /**
     * What the lines alone can't say: which build produced them, and on what.
     *
     * @param elsewhere how many lines in the same stretch belonged to another
     *   track and were left out. Stated rather than silently dropped: it is the
     *   difference between "nothing happened" and "nothing happened *to this
     *   track*", and the two send a reader looking in opposite places.
     */
    private fun header(
        song: Song,
        from: Long?,
        count: Int,
        elsewhere: Int,
    ) = buildString {
        appendLine("OneMusic log — ${song.title} — ${song.artist}")
        appendLine("id=${song.videoId} duration=${song.durationText ?: "?"} album=${song.albumName ?: "?"}")
        appendLine(
            "window: ${from?.let { CLOCK.format(Date(it)) } ?: "everything held"} → " +
                "${CLOCK.format(Date())} ($count lines" +
                (if (elsewhere > 0) ", $elsewhere for other tracks left out)" else ")"),
        )
        headerLines().forEach(::appendLine)
    }


    private val CLOCK = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /**
     * How far back of a track's selection to reach when nothing was ever filed
     * against it — see [startedAt].
     *
     * Only a fallback now. It used to be the whole of the window, on the
     * reasoning that the resolve runs a moment before the player reports the
     * item as current; what it actually reaches back into is the *previous*
     * track's playback, and what the track being asked about spent it doing is
     * usually nothing.
     */
    private const val LEAD_IN_MS = 20_000L

    /** Roughly the last few tracks' worth, and small enough to hold without thinking about it. */
    private const val MAX_HELD_CHARS = 512_000

    /** Enough for a stack trace or a search response's opening; not a whole catalogue page. */
    private const val MAX_LINE_CHARS = 2_000

    private const val MAX_REMEMBERED = 32

    /** What the time and the level add to a line. */
    private const val CLOCK_CHARS = 16
}

/**
 * Debug logging that is not about any one track: forwarded to [TrackLog.echo] (logcat in debug builds) and never held for an
 * exported log. Silent until an echo is installed.
 */
object DebugLog {
    fun d(tag: String, message: String) = echo('D', tag, message, null)

    fun i(tag: String, message: String) = echo('I', tag, message, null)

    fun w(tag: String, message: String) = echo('W', tag, message, null)

    fun w(tag: String, message: String, error: Throwable) = echo('W', tag, message, error)

    fun e(tag: String, message: String) = echo('E', tag, message, null)

    fun e(tag: String, message: String, error: Throwable) = echo('E', tag, message, error)

    private fun echo(level: Char, tag: String, message: String, error: Throwable?) {
        TrackLog.echo?.invoke(level, tag, redactSensitive(message), error)
    }
}
