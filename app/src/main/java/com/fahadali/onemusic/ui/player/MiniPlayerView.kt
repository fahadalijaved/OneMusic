package com.fahadali.onemusic.ui.player

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.animation.SeslRecoilAnimator
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil3.SingletonImageLoader
import coil3.asDrawable
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.target
import coil3.toBitmap
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.now.ArtworkTint
import com.fahadali.onemusic.ui.player.now.StatusLineView
import com.fahadali.onemusic.ui.player.now.StreamStatusText
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.RunningLight
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.motion.Ease
import com.fahadali.onemusic.ui.player.motion.PlayPauseDrawable
import kotlin.math.abs

/**
 * The mini player in the main screen's floating container, at One UI 9.5's sizes: cover, title and artist (long ones run by), previous,
 * play / pause, next and the queue, with the song's progress as a thin ring around the play button. It takes the width there is, and
 * from a large screen's width on always the same, centred ([widthIn]), so there it stays a pill over the page instead of a bar across
 * the window. Where the title would have no room left, buttons give way: previous first, then the queue, then next.
 *
 * [bind] shows a [MiniPlayerState]; [setPosition] moves the progress ring. Another song's words and cover fade in in place; play and
 * pause are swapped. While a song is slow to load a spinner turns over its cover and the stream status stands over the artist. A tap on
 * the bar opens the full player; a sideways swipe on it changes the song, an upward one pulls the full player ([gestures]). While the
 * full player is open or moving the bar lends it its row ([lent]).
 *
 * With a song's colour ([setSongTint], the palette of Now Playing's frost) the pill takes it ([BarTint], drawn by its background,
 * [tint]): deep in dark mode, pale in light mode, over the container's glass when the phone blurs ([glass]) and solid when it does
 * not. A new song's colour crossfades; idle, or without a colour, the pill is the container's neutral glass. The progress ring and
 * the play glyph take the palette's accent, the text and icons its readable colour.
 *
 * Idle (nothing queued) it shows "Not playing" with all its buttons, faded where they do nothing: only Play works, when the open tab
 * has songs to play ([setIdlePlayEnabled]).
 */
class MiniPlayerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    /** What the buttons do. */
    interface Listener {
        fun onPlayPause()
        fun onNext()
        fun onPrevious()

        /** Play while idle: the open tab's songs. */
        fun onPlayIdle()

        /** The bar itself was tapped (not one of its buttons): the full player. */
        fun onOpen()

        /** The queue button: the queue page. */
        fun onQueue()
    }

    var listener: Listener? = null

    private val row: View
    private val content: LinearLayout
    private val transport: LinearLayout
    private val wave: NowBarWave
    private val title: TextView
    private val subtitle: TextView
    private val art: ImageView
    private val artBefore: ImageView
    private val spotifyBadge: View
    private val artGlyph: View

    /** The cover's box (the full player's cover flies to and from it). */
    val cover: View

    /** The title and what is under it. */
    private val words: View
    private val previous: ImageButton
    private val play: ImageButton
    private val next: ImageButton
    private val queue: ImageButton
    private val spinner: View
    private val progress: ProgressRingView
    private val status: StatusLineView
    private val statusText = StreamStatusText(context)
    private val playGlyph = PlayPauseDrawable(context)

    private val standardTitleSize: Float

    /** The bar's drags (track swipe, pull into the full player). */
    val gestures = MiniPlayerGestures(
        this,
        onNext = { swiped { listener?.onNext() } },
        onPrevious = { swiped { listener?.onPrevious() } },
        onSwipe = ::onSwipe,
    )

    /** What is shown now. */
    var state = MiniPlayerState()
        private set
    private var bound = false
    private var idlePlayEnabled = false
    private var reading = PositionReading()

    /** The current song's stream status, followed while the bar is attached and its screen started. */
    private var stream = StreamStatus.NONE
    private var streamJob: Job? = null
    private var loadingSince = -1L
    private var statusShown = false
    private val statusDue = Runnable { updateStatusLine() }

    /** The song has been loading for a while: the spinner over its cover. */
    private val busyDue = Runnable { spinner.visibility = VISIBLE }
    private var busy = false

    /** Times the status line's wait (a handler, not the view's queue, which holds posts until the view is attached). */
    private val timer = Handler(Looper.getMainLooper())

    /** The cover's colour for the progress ring and the play glyph (the text colour without a cover). */
    private var accent = ThemeColors.textPrimary(context) or OPAQUE_COLOR
    private var tintRequest: Disposable? = null
    private var coverRequest: Disposable? = null
    private var coverFade: ValueAnimator? = null

    /** The song's colour on the pill (its background). */
    val tint = BarTintDrawable()
    private val edge = EdgeLight(context)

    /** The song's palette, as last given ([setSongTint]); shown while a song is loaded. */
    private var songTint: BarTint.Palette? = null

    /** The palette shown now (null: the neutral glass and the theme's colours). */
    var palette: BarTint.Palette? = null
        private set

    /** The container's pill is Samsung's glass (its blur is on): the song's colour is laid on it, not solid. */
    var glass: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            showTint(animate = false)
        }

    // The theme's own colours, for the neutral bar.
    private lateinit var themeWords: ColorStateList
    private var themeIcons: ColorStateList? = null

    init {
        minimumHeight = resources.getDimensionPixelSize(R.dimen.mini_player_height)
        LayoutInflater.from(context).inflate(R.layout.view_mini_player, this, true)
        row = findViewById(R.id.mini_row)
        content = findViewById(R.id.mini_content)
        transport = findViewById(R.id.mini_transport)
        wave = findViewById(R.id.mini_wave)
        title = findViewById(R.id.mini_title)
        subtitle = findViewById(R.id.mini_subtitle)
        art = findViewById(R.id.mini_art)
        artBefore = findViewById(R.id.mini_art_before)
        spotifyBadge = findViewById(R.id.mini_spotify_badge)
        artGlyph = findViewById(R.id.mini_cover_glyph)
        previous = findViewById(R.id.mini_previous)
        play = findViewById(R.id.mini_play)
        next = findViewById(R.id.mini_next)
        queue = findViewById(R.id.mini_queue)
        spinner = findViewById(R.id.mini_spinner)
        progress = findViewById(R.id.mini_progress)
        status = findViewById(R.id.mini_status)
        standardTitleSize = title.textSize
        themeWords = title.textColors
        status.color = themeWords.defaultColor
        themeIcons = queue.imageTintList
        background = tint
        cover = findViewById(R.id.mini_cover)
        words = findViewById(R.id.mini_words)
        Artwork.styleBox(findViewById(R.id.mini_art_frame), resources.getDimension(R.dimen.mini_player_cover_radius), outlinePx = 0)
        (spinner as? com.fahadali.onemusic.ui.common.BusySpinner)?.tint(ON_COVER)
        play.setImageDrawable(playGlyph)
        for (button in listOf(previous, play, next, queue)) recoil(button)
        play.setOnClickListener { if (state.idle) listener?.onPlayIdle() else listener?.onPlayPause() }
        next.setOnClickListener { listener?.onNext() }
        previous.setOnClickListener { listener?.onPrevious() }
        queue.setOnClickListener { if (!state.idle) listener?.onQueue() }
        setOnClickListener { if (!state.idle) listener?.onOpen() }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        render(state)
        sayWords()
        applyAccent()
    }

    /** Both layouts use the same buttons, cover, swipe gestures and transition into Now Playing. */
    var nowBar = false
        set(value) {
            if (field == value) return
            field = value
            val dp = resources.displayMetrics.density
            fun px(size: Int) = (size * dp + 0.5f).toInt()
            fun dimen(id: Int) = resources.getDimensionPixelSize(id)
            val full = LayoutParams.MATCH_PARENT
            val wrap = LayoutParams.WRAP_CONTENT
            content.orientation = if (value) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            // Use the search FAB's height. The controls take the space left below one line of text.
            content.layoutParams = LinearLayout.LayoutParams(0, if (value) dimen(R.dimen.mini_player_height) else wrap, 1f)
            if (value) content.setPaddingRelative(px(6), px(4), px(4), px(6)) else content.setPadding(0, 0, 0, 0)
            val artSize = if (value) px(34) else dimen(R.dimen.mini_player_cover)
            cover.layoutParams = LinearLayout.LayoutParams(artSize, artSize)
            row.setPaddingRelative(if (value) px(14) else dimen(R.dimen.mini_player_start), 0, dimen(R.dimen.mini_player_end), 0)
            words.layoutParams = if (value) LinearLayout.LayoutParams(full, wrap) else LinearLayout.LayoutParams(0, wrap, 1f).apply {
                marginStart = dimen(R.dimen.mini_player_words_start)
                marginEnd = dimen(R.dimen.mini_player_words_end)
            }
            title.textAlignment = if (value) TEXT_ALIGNMENT_CENTER else TEXT_ALIGNMENT_VIEW_START
            val compactSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13.5f, resources.displayMetrics)
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, if (value) minOf(compactSize, px(17).toFloat()) else standardTitleSize)
            transport.layoutParams = if (value) LinearLayout.LayoutParams(full, 0, 1f) else LinearLayout.LayoutParams(wrap, wrap)
            for (i in 0 until transport.childCount) {
                val child = transport.getChildAt(i)
                child.layoutParams = if (value) LinearLayout.LayoutParams(0, full, 1f) else {
                    LinearLayout.LayoutParams(dimen(R.dimen.mini_player_button), dimen(R.dimen.mini_player_height)).apply {
                        if (child == play.parent) {
                            marginStart = dimen(R.dimen.mini_player_button_gap)
                            marginEnd = marginStart
                        }
                    }
                }
            }
            for (button in listOf(previous, play, next)) {
                button.setBackgroundResource(if (value) R.drawable.now_bar_button else R.drawable.mini_player_button)
                val padding = when {
                    value -> px(4)
                    button == play -> dimen(R.dimen.mini_player_play_padding)
                    else -> dimen(R.dimen.mini_player_skip_padding)
                }
                button.setPadding(padding, padding, padding, padding)
            }
            applyAccent()
            render(state)
            sayWords()
            requestLayout()
        }

    /** Shows [state]. Another song's words and cover fade in when the bar is on screen and animations are on. */
    fun bind(state: MiniPlayerState) {
        val old = this.state
        this.state = state
        playGlyph.setPlaying(state.playing && !state.idle, animate = false)
        if (old.artUri != state.artUri || !bound) {
            loadCover(state.artUri)
            loadAccent(state.artUri)
        }
        spotifyBadge.visibility = if (state.spotify && !state.idle) VISIBLE else GONE
        val another = bound && !old.idle && !state.idle && (old.title != state.title || old.artist != state.artist)
        bound = true
        render(state)
        if (another) lightRound()
        if (another && moves()) changeWords()
        // Words on their way out are followed by what the song is then ([sayWords] reads the state).
        else if (!wordsWaiting) sayWords()
        if (old.idle != state.idle) applyPalette(animate = moves())
    }

    /**
     * The song's colours for the bar ([BarTint.of] on Now Playing's frost), or null for the neutral glass (no cover, or the bar is
     * set not to follow the song). A change crossfades when [animate] and the bar is on screen.
     */
    fun setSongTint(palette: BarTint.Palette?, animate: Boolean) {
        if (songTint == palette) return
        songTint = palette
        applyPalette(animate && moves())
    }

    private fun applyPalette(animate: Boolean) {
        val p = if (state.idle) null else songTint
        if (p != palette) {
            palette = p
            if (p == null) {
                title.setTextColor(themeWords)
                subtitle.setTextColor(themeWords)
                status.color = themeWords.defaultColor
                for (b in listOf(previous, next, queue)) b.imageTintList = themeIcons
            } else {
                title.setTextColor(p.text)
                subtitle.setTextColor(p.text)
                status.color = p.text
                val icons = ColorStateList(
                    arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                    intArrayOf(ColorUtils.setAlphaComponent(p.icon, DISABLED_ALPHA), p.icon),
                )
                for (b in listOf(previous, next, queue)) b.imageTintList = icons
            }
            applyAccent()
        }
        showTint(animate)
    }

    /** Hears the bar's colours: the layer over the glass (0: none), its icons' (null: the theme's), and whether it crossfades. */
    var onColours: ((layer: Int, icons: ColorStateList?, animate: Boolean) -> Unit)? = null
        set(value) {
            field = value
            showTint(animate = false)
        }

    /** The pill's colour for the palette now: on the glass, or solid without it; nothing for the neutral glass. */
    private fun showTint(animate: Boolean) {
        val p = palette
        val layer = if (p == null) 0 else BarTint.layer(p.fill, glass, night())
        tint.show(layer, animate)
        onColours?.invoke(layer, p?.let { ColorStateList.valueOf(it.icon) }, animate)
        // The colour lies over the glass and the light along its edge: the light goes over the colour too.
        foreground = if (p == null) null else edge
    }

    private fun night() =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** Whether Play does something while idle (the open tab has songs). */
    fun setIdlePlayEnabled(enabled: Boolean) {
        if (idlePlayEnabled == enabled) return
        idlePlayEnabled = enabled
        if (state.idle) render(state)
    }

    /** The playhead now; while it moves the line follows it on its own. */
    fun setPosition(reading: PositionReading) {
        this.reading = reading
        updateProgress()
    }

    private fun render(state: MiniPlayerState) {
        play.isEnabled = if (state.idle) idlePlayEnabled else true
        previous.isEnabled = !state.idle && state.canPrevious
        next.isEnabled = !state.idle && state.canNext
        queue.isEnabled = !state.idle

        val loading = state.buffering && !state.idle
        showBusy(loading)
        play.contentDescription =
            context.getString(if (state.playing && !state.idle) R.string.mini_player_pause else R.string.mini_player_play)
        ViewCompat.setStateDescription(play, if (loading) context.getString(R.string.mini_player_loading) else null)

        contentDescription =
            if (state.idle) context.getString(R.string.mini_player_idle)
            else context.getString(R.string.mini_player_now_playing, state.title, state.artist)
        if (state.spotify) contentDescription = context.getString(R.string.spotify_mini_source, contentDescription)
        wave.visibility = if (nowBar && !state.idle) VISIBLE else GONE
        wave.running = state.playing && !state.buffering && !state.error && !lent
        progress.visibility = if (nowBar || state.idle || state.durationMs <= 0) INVISIBLE else VISIBLE
        updateProgress()
        updateStatusLine()
    }

    /** Keep long metadata in a single marquee in Now bar mode. */
    private fun sayWords() {
        wordsWaiting = false
        if (state.idle) {
            say(title, context.getString(R.string.mini_player_idle))
            subtitle.visibility = GONE
            status.visibility = GONE
        } else {
            val second = if (state.error) context.getString(R.string.mini_player_error) else state.artist
            say(title, if (nowBar && second.isNotBlank()) context.getString(R.string.mini_player_song_artist, state.title, second) else state.title)
            say(subtitle, second)
            subtitle.visibility = if (nowBar) GONE else VISIBLE
            status.visibility = if (nowBar) GONE else VISIBLE
        }
        runWords()
    }

    /** Only what is new: the same words set again would start a long title's run from its beginning. */
    private fun say(line: TextView, words: String) {
        if (line.text.toString() != words) line.text = words
    }

    /** Lines too long for their place run by for as long as the bar shows them. */
    private fun runWords() {
        val run = !lent && !state.idle && ValueAnimator.areAnimatorsEnabled()
        title.isSelected = run
        subtitle.isSelected = run
    }

    /** The spinner over the cover, once a song has been loading for [SLOW_MS]: a quick start never shows it. */
    private fun showBusy(loading: Boolean) {
        if (busy == loading) return
        busy = loading
        lightLoading()
        timer.removeCallbacks(busyDue)
        if (loading) timer.postDelayed(busyDue, SLOW_MS) else spinner.visibility = GONE
    }

    private val tick = Runnable { updateProgress() }

    /** Sets the line from the reading, and while the song plays comes back when it next moves by about a pixel. */
    private fun updateProgress() {
        removeCallbacks(tick)
        val r = reading
        progress.progress = (r.fractionAt(SystemClock.elapsedRealtime()) * progress.max).toInt()
        progress.secondaryProgress = loadedFraction(r).times(progress.max).toInt()
        if (!r.playing || r.durationMs <= 0 || !isAttachedToWindow || progress.visibility != VISIBLE) return
        val perPixel = (r.durationMs / r.speed.coerceAtLeast(MIN_SPEED) / progress.lengthPx).toLong()
        postDelayed(tick, perPixel.coerceIn(MIN_TICK_MS, MAX_TICK_MS))
    }

    /** How much of the song is loaded, 0..1: the player's buffer, or the stream status's when it is newer, or all of it. */
    private fun loadedFraction(r: PositionReading): Float {
        val duration = r.durationMs.takeIf { it > 0 } ?: state.durationMs
        if (duration <= 0) return 0f
        val st = stream
        val loaded = when {
            st.phase == StreamPhase.SAVED || st.phase == StreamPhase.LOCAL || st.loadedToEnd -> duration
            st.phase != StreamPhase.NONE -> maxOf(r.bufferedMs, r.positionMs + st.aheadMs)
            else -> r.bufferedMs
        }
        return (loaded.toFloat() / duration).coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateProgress()
        showBusy(state.buffering && !state.idle)
        followStream()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        timer.removeCallbacks(statusDue)
        showBusy(false)
        streamJob?.cancel()
        streamJob = null
        tintRequest?.dispose()
        words.removeCallbacks(wordsHome)
        words.animate().cancel()
        if (wordsWaiting) sayWords()
        words.translationX = 0f
        words.alpha = 1f
        super.onDetachedFromWindow()
    }

    // The stream status: the buffer behind the progress ring, and the short status over the artist while a song is slow to load.

    private fun followStream() {
        val owner = findViewTreeLifecycleOwner() ?: return
        if (streamJob?.isActive == true) return
        val client = context.graph.playbackClient
        streamJob = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(client.streamStatus, client.snapshot) { st, snapshot ->
                    val current = snapshot.current
                    if (current != null && st.mediaId == current.videoId) st else StreamStatus.NONE
                }.distinctUntilChanged().collect(::setStream)
            }
        }
    }

    /** The current song's stream status (the bar follows it itself while attached; tests set it). */
    fun setStream(st: StreamStatus) {
        stream = st
        updateProgress()
        updateStatusLine()
    }

    /**
     * Over the artist, the short status shows once a song has been loading for [SLOW_MS], with the spinner over its cover, and
     * crossfades back to the artist when it plays.
     */
    private fun updateStatusLine() {
        timer.removeCallbacks(statusDue)
        val line = if (nowBar || state.idle || !state.playing || state.error) null else statusText.short(stream)
        val now = SystemClock.uptimeMillis()
        val show = when {
            line == null -> {
                loadingSince = -1
                false
            }
            loadingSince < 0 -> {
                loadingSince = now
                false
            }
            else -> now - loadingSince >= SLOW_MS
        }
        if (line != null && !show) timer.postDelayed(statusDue, SLOW_MS - (now - loadingSince).coerceAtLeast(0))
        if (show) status.setText(line, StreamStatusText.keyOf(stream), animate = statusShown)
        if (show == statusShown) return
        statusShown = show
        val animate = moves()
        val (subtitleAlpha, statusAlpha) = if (show) 0f to 1f else 1f to 0f
        if (animate) {
            // The one that goes, then the one that comes.
            subtitle.animate().alpha(subtitleAlpha).setStartDelay(if (show) 0 else STATUS_FADE_MS).setDuration(STATUS_FADE_MS).start()
            status.animate().alpha(statusAlpha).setStartDelay(if (show) STATUS_FADE_MS else 0).setDuration(STATUS_FADE_MS).start()
        } else {
            subtitle.alpha = subtitleAlpha
            status.alpha = statusAlpha
        }
    }

    /** The cover of [url]; the one on screen stays until it has loaded, and gives way to it in a crossfade. */
    private fun loadCover(url: String?) {
        coverRequest?.dispose()
        if (url.isNullOrBlank()) {
            showCover(null)
            return
        }
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(resources.getDimensionPixelSize(R.dimen.mini_player_cover))
            .target(
                onSuccess = { result -> if (url == state.artUri) showCover(result.asDrawable(resources)) },
                onError = { if (url == state.artUri) showCover(null) },
            )
            .build()
        coverRequest = SingletonImageLoader.get(context).enqueue(request)
    }

    private fun showCover(picture: Drawable?) {
        val before = art.drawable
        coverFade?.cancel()
        art.setImageDrawable(picture)
        artGlyph.visibility = if (picture == null) VISIBLE else INVISIBLE
        if (!moves() || (before == null && picture == null)) {
            artBefore.setImageDrawable(null)
            art.alpha = 1f
            return
        }
        artBefore.setImageDrawable(before)
        coverFade = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = COVER_FADE_MS
            interpolator = Ease.EVEN
            addUpdateListener {
                val t = it.animatedValue as Float
                art.alpha = t
                artBefore.alpha = 1f - t
                if (t >= 1f) artBefore.setImageDrawable(null)
            }
            start()
        }
    }

    /** The cover's colour, from a tiny software copy of it, for the progress ring and the play glyph. */
    private fun loadAccent(url: String?) {
        tintRequest?.dispose()
        if (url.isNullOrBlank()) {
            setAccent(null)
            return
        }
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(TINT_PX)
            .allowHardware(false)
            .target(
                onSuccess = { result ->
                    if (url != state.artUri) return@target
                    val bitmap = result.toBitmap(TINT_PX, TINT_PX, Bitmap.Config.ARGB_8888)
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    setAccent(ArtworkTint.vibrant(pixels) ?: ArtworkTint.seed(pixels))
                },
                onError = { if (url == state.artUri) setAccent(null) },
            )
            .build()
        tintRequest = SingletonImageLoader.get(context).enqueue(request)
    }

    private fun setAccent(seed: Int?) {
        val text = ThemeColors.textPrimary(context) or OPAQUE_COLOR
        accent = if (seed == null) text else {
            // Readable on the pill, which is the page colour under its blur.
            val surface = ThemeColors.attr(context, android.R.attr.colorBackground) or OPAQUE_COLOR
            val light = ArtworkTint.luminance(surface) > 0.5
            ArtworkTint.readable(ArtworkTint.tone(seed, if (light) ACCENT_ON_LIGHT else ACCENT_ON_DARK), surface, ArtworkTint.CONTROL_CONTRAST)
        }
        applyAccent()
    }

    private fun applyAccent() {
        wave.accent = palette?.accent
        val accent = if (nowBar) palette?.icon ?: themeWords.defaultColor else palette?.accent ?: accent
        progress.setColors(
            played = accent,
            loaded = ColorUtils.setAlphaComponent(accent, LOADED_ALPHA),
            track = ColorUtils.setAlphaComponent(accent, TRACK_ALPHA),
        )
        play.imageTintList = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(ColorUtils.setAlphaComponent(accent, DISABLED_ALPHA), accent),
        )
    }

    private fun onScreen() = isAttachedToWindow && isShown && windowVisibility == VISIBLE

    /** What changes moves: the bar is on screen and the phone's animations are on. */
    private fun moves() = onScreen() && ValueAnimator.areAnimatorsEnabled()

    /** The words went off after a swipe, and wait there for the next song's. */
    private var wordsGone = false

    /** The words on screen are the last song's, fading out before the new one's come. */
    private var wordsWaiting = false

    private fun swiped(action: () -> Unit) {
        if (state.idle) return
        Haptics.tick(this)
        val way = if (words.translationX < 0f) -1 else 1
        val can = if (way < 0) state.canNext else state.canPrevious
        if (can && ValueAnimator.areAnimatorsEnabled()) {
            wordsGone = true
            glide(way * words.width / 2f, 0f, WORDS_OUT_MS)
            // The song may stay after all (back restarts it): its words come home.
            words.postDelayed(wordsHome, WORDS_WAIT_MS)
        } else {
            onSwipe(0f, true)
        }
        action()
    }

    private val wordsHome = Runnable { if (wordsGone) wordsIn() }

    /** The words follow the finger, fading as they go; where there is no song they only give a little. */
    private fun onSwipe(dragged: Float, over: Boolean) {
        if (state.idle || words.width == 0) return
        words.animate().cancel()
        if (wordsWaiting) sayWords()
        if (over) {
            glide(0f, 1f, WORDS_BACK_MS)
            return
        }
        val can = if (dragged < 0f) state.canNext else state.canPrevious
        words.translationX = dragged * if (can) WORDS_WAY else WORDS_RESIST
        words.alpha = if (can) 1f - (abs(dragged) / words.width).coerceIn(0f, 1f) * WORDS_FADE else 1f
    }

    /** Another song: its words come where the last one's have faded out. */
    private fun changeWords() {
        wordsWaiting = true
        glide(words.translationX, 0f, WORDS_CHANGE_MS, then = ::wordsIn)
    }

    /** What the song's words are now fades in in their own place. */
    private fun wordsIn() {
        words.removeCallbacks(wordsHome)
        words.animate().cancel()
        wordsGone = false
        sayWords()
        words.translationX = 0f
        if (!moves()) {
            words.alpha = 1f
            return
        }
        words.alpha = 0f
        glide(0f, 1f, WORDS_CHANGE_MS)
    }

    private fun glide(toX: Float, alpha: Float, ms: Long, then: (() -> Unit)? = null) {
        words.animate().translationX(toX).alpha(alpha).setDuration(ms).setInterpolator(DecelerateInterpolator()).withEndAction(then).start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun recoil(button: View) {
        // The library's needs Android 10; before that the button has its ripple alone.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val animator = SeslRecoilAnimator(button, context)
        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (v.isEnabled) animator.setPress()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animator.setRelease()
            }
            false
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = gestures.intercept(event) || super.onInterceptTouchEvent(event)

    private var tapCancelled = false

    /**
     * The drags first; a touch that stays a tap goes on to the bar's own click (the full player). Once it turns into a drag the tap
     * is called off, so a swipe never also opens the player.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) tapCancelled = false
        val mine = gestures.touch(event)
        if (gestures.dragging || (mine && event.actionMasked == MotionEvent.ACTION_UP && tapCancelled)) {
            if (!tapCancelled) {
                tapCancelled = true
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                super.onTouchEvent(cancel)
                cancel.recycle()
            }
            return true
        }
        if (tapCancelled) return mine
        return super.onTouchEvent(event) || mine
    }

    /**
     * While the full player grows out of the bar or shrinks back into it, the bar's row is drawn by the player, riding its top edge
     * ([drawLent]); in place only the floating container's pill stays. The bar keeps its own visibility and alpha throughout, so the
     * container never animates its pill away.
     */
    var lent = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) lightSeen = SystemClock.uptimeMillis()
            wave.running = state.playing && !state.buffering && !state.error && !value
            runWords()
            invalidate()
        }

    override fun dispatchDraw(canvas: Canvas) {
        if (lent) return
        super.dispatchDraw(canvas)
        drawLight(canvas)
    }

    /** A fine light runs round the edge for a new song, and while one is loading (Settings > Player > Mini player). */
    var lightOn = false
        set(value) {
            field = value
            lightLoading()
        }
    private val light = RunningLight(resources.displayMetrics.density)
    private var lightFrom = 0L

    /** From when it comes up: as it begins, and as the bar is back from the sheet. */
    private var lightSeen = 0L

    /** It goes round once for a new song until the one, and while a song is loading until the other. */
    private var roundUntil = 0L
    private var loadingUntil = 0L

    /** When it has gone its way; in the past, or 0, while there is none. */
    val lightUntil: Long get() = maxOf(roundUntil, loadingUntil)

    private fun startLight(now: Long) {
        if (now >= lightUntil) {
            lightFrom = now
            lightSeen = now
        }
        invalidate()
    }

    private fun lightRound() {
        if (!lightOn) return
        val now = SystemClock.uptimeMillis()
        startLight(now)
        roundUntil = now + RunningLight.ROUND_MS + RunningLight.FADE_MS
    }

    private fun lightLoading() {
        val now = SystemClock.uptimeMillis()
        when {
            !lightOn -> {
                roundUntil = 0L
                loadingUntil = 0L
                invalidate()
            }
            busy -> {
                startLight(now)
                // A connection that hangs keeps its spinner, not the light.
                loadingUntil = now + LIGHT_LOADING_MS
            }
            else -> loadingUntil = minOf(loadingUntil, now + RunningLight.FADE_MS)
        }
    }

    private fun drawLight(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (now >= lightUntil || !moves()) return
        val strength = minOf(now - lightSeen, lightUntil - now, RunningLight.FADE_MS) / RunningLight.FADE_MS.toFloat()
        light.draw(canvas, (now - lightFrom) / 1000f, strength)
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        light.resize(w, h)
    }

    /** Draws the bar's content into [canvas] (in this view's coordinates) while it is [lent]. */
    fun drawLent(canvas: Canvas) = super.dispatchDraw(canvas)

    /** The queue button; not on the queue's own page. */
    var showsQueue = true
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val room = MeasureSpec.getSize(widthMeasureSpec)
        val width = if (nowBar) {
            minOf(room, resources.getDimensionPixelSize(R.dimen.now_bar_max_width))
        } else widthIn(room, resources)
        if (nowBar) {
            previous.visibility = VISIBLE
            next.visibility = VISIBLE
            queue.visibility = GONE
        } else giveWay(width)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    /** Leaves out what the title has no room beside, in a bar [width] wide. */
    private fun giveWay(width: Int) {
        val res = resources
        val button = res.getDimensionPixelSize(R.dimen.mini_player_button)
        val gap = res.getDimensionPixelSize(R.dimen.mini_player_button_gap)
        val around = row.paddingStart + row.paddingEnd + res.getDimensionPixelSize(R.dimen.mini_player_cover) +
            res.getDimensionPixelSize(R.dimen.mini_player_words_start) + res.getDimensionPixelSize(R.dimen.mini_player_words_end)
        var left = width - around - 3 * button - 2 * gap - (if (showsQueue) button + gap else 0)
        val least = res.getDimensionPixelSize(R.dimen.mini_player_words_min)
        fun fits(view: View, wanted: Boolean, frees: Int) {
            val stays = wanted && left >= least
            if (wanted && !stays) left += frees
            val now = if (stays) VISIBLE else GONE
            if (view.visibility != now) view.visibility = now
        }
        fits(previous, wanted = true, button)
        fits(queue, showsQueue, button + gap)
        fits(next, wanted = true, button)
    }

    companion object {
        /** How wide the bar is where there is [room] for it: all of it on a phone, always the same where there is more. */
        fun widthIn(room: Int, res: Resources): Int =
            if (room >= res.getDimensionPixelSize(R.dimen.mini_player_wide_from)) res.getDimensionPixelSize(R.dimen.mini_player_wide) else room

        /** A song loading for longer than this is slow: the spinner over its cover, the stream status over the artist. */
        /** The longest the light runs for one loading song. */
        private const val LIGHT_LOADING_MS = 12_000L

        internal const val SLOW_MS = 1_000L

        private const val WORDS_WAY = 0.7f
        private const val WORDS_RESIST = 0.12f
        private const val WORDS_FADE = 0.7f
        private const val WORDS_OUT_MS = 125L
        private const val WORDS_BACK_MS = 350L
        private const val WORDS_WAIT_MS = 500L

        /** Another song's words: the last ones out in this long, then theirs in. Its cover takes twice that. */
        private const val WORDS_CHANGE_MS = 125L
        private const val COVER_FADE_MS = 250L
        private const val MIN_SPEED = 0.25f
        private const val MIN_TICK_MS = 16L
        private const val MAX_TICK_MS = 1_000L
        private const val STATUS_FADE_MS = 125L
        private const val TINT_PX = 24
        private const val OPAQUE_COLOR = 0xFF000000.toInt()

        /** The spinner over a cover of any colour. */
        private const val ON_COVER = 0xFFFAFAFA.toInt()
        private const val ACCENT_ON_LIGHT = 0.4f
        private const val ACCENT_ON_DARK = 0.7f
        private const val LOADED_ALPHA = 0x59
        private const val TRACK_ALPHA = 0x26

        /** A button that does nothing now: 40 %. */
        private const val DISABLED_ALPHA = 0x66
    }
}
