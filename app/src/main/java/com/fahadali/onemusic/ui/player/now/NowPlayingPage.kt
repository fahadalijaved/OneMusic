package com.fahadali.onemusic.ui.player.now

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Outline
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.sound.SoundRuntime
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.library.AddToPlaylistActivity
import com.fahadali.onemusic.ui.library.SongPages
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.player.motion.HoldToWind
import com.fahadali.onemusic.ui.player.motion.PlayPauseDrawable
import com.fahadali.onemusic.ui.player.motion.RepeatGlyph
import com.fahadali.onemusic.ui.player.motion.ShuffleGlyph
import com.fahadali.onemusic.ui.player.now.video.NowPlayingVideo
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shell.openPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Now Playing's page: the cover, the song's title and artist, the small buttons, the seek bar and the big buttons, on a page tinted from
 * the cover. It lives in the main screen's window, inside [NowPlayingPanel], which grows it out of the mini player and folds it back;
 * where everything stands is worked out by [PlayerPageLayout]; this class only binds the page.
 *
 * A sideways swipe on the cover changes the song. While the song is paused the cover is much smaller and stands a little lower, and the
 * title comes along ([pauseTo]). On a large screen the queue stands open beside the player ([NowPlayingQueue]).
 *
 * The menu has the sleep timer ([SleepTimerSheet]) and play speed ([PlaySpeedSheet]). Playback lives in the service: folding,
 * unfolding or turning the phone only lays the page out again.
 *
 * The page's frost is worked out for every song, open or not: [onFrost] hands each one on (the mini player takes its colour from
 * it). Behind the page the frost lives ([setLiving], Settings > Moving background): the cover's colours drift slowly over it while
 * the page is fully up and on screen.
 */
class NowPlayingPage(
    private val activity: AppCompatActivity,
    /** The page's root (layout view_now_playing). */
    val root: PlayerGestureLayout,
    private val viewModel: NowPlayingViewModel,
    private val onClose: () -> Unit,
) {
    private val resources get() = activity.resources

    private val page: PlayerPageLayout = root.findViewById(R.id.np_column)

    /** The cover's box, and the frame around it that the panel moves while the cover flies. */
    val artBox: View = root.findViewById(R.id.np_art_box)
    val artArea: CoverArea = root.findViewById(R.id.np_art_area)
    private val bar: View = root.findViewById(R.id.np_bar)
    private val controls: PlacedLayout = root.findViewById(R.id.np_controls)

    /** What comes in late as the page opens: the bar and the controls (the song's words follow them, [placeWords]). */
    val fading: List<View> = listOf(bar, controls)

    /** How high the bar over the page is. */
    val barHeight: Int get() = bar.height

    private val art: ImageView = root.findViewById(R.id.np_art)
    private val artGlyph: ImageView = root.findViewById(R.id.np_art_glyph)
    private val info: SongInfoView = root.findViewById(R.id.np_info)
    private val options: View = root.findViewById(R.id.np_options)
    private val seek: WaveSeekBar = root.findViewById(R.id.np_seek)
    private val elapsed: TextView = root.findViewById(R.id.np_elapsed)
    private val fine = FineScrub()
    private val remaining: TextView = root.findViewById(R.id.np_remaining)

    /** What shows while the seek bar is held: the time over the finger, how to go slower, and nothing in their way. */
    private val held = SeekHold(root, seek, listOf(elapsed, remaining), options)
    private val shuffle: ImageButton = root.findViewById(R.id.np_shuffle)
    private val repeat: ImageButton = root.findViewById(R.id.np_repeat)
    private val previous: ImageButton = root.findViewById(R.id.np_previous)
    private val next: ImageButton = root.findViewById(R.id.np_next)
    private val play: View = root.findViewById(R.id.np_play)
    private val playDisc: View = root.findViewById(R.id.np_play_disc)
    private val playImage: ImageView = root.findViewById(R.id.np_play_glyph)
    private val playGlyph = PlayPauseDrawable(activity)
    private val shuffleGlyph = ShuffleGlyph(activity)
    private val repeatGlyph = RepeatGlyph(activity)
    private val spinner: View = root.findViewById(R.id.np_spinner)
    private val heart: PlayerButton = root.findViewById(R.id.np_favourite)
    private val hearts: RisingHeartsView = root.findViewById(R.id.np_hearts)
    private val add: ImageButton = root.findViewById(R.id.np_add)
    private val status: StatusLineView = root.findViewById(R.id.np_status)
    private val ring: LoadRingView = root.findViewById(R.id.np_load_ring)

    /** The volume bar on the media stream; left out (gone) on a phone held sideways. */
    private val volumeBar: VolumeBarView = root.findViewById(R.id.np_volume)
    private val volume: NowPlayingVolume? =
        if (resources.getBoolean(R.bool.now_playing_volume)) NowPlayingVolume(activity, volumeBar) else null

    private val settings = activity.graph.settings
    private var shown = false
    private var showFormat = settings[Keys.PLAYER_FORMAT]
    private var showStreaming = settings[Keys.PLAYER_STREAM]

    /** Whether the end of the bar shows the whole length or the time left. */
    private var wholeLength = settings[Keys.TIME_WHOLE_LENGTH]

    private val letGo = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (!focused) releasePresses() }

    private val outputs = OutputDevices(activity, activity.graph.runtime)
    private val outputButton: ImageButton = root.findViewById(R.id.np_output)
    private var favourite = false

    /** The heart was tapped here: what comes of it is shown with its motion. */
    private var heartTapped = false
    private val lyricsButton: ImageButton = root.findViewById(R.id.np_lyrics)
    private val partyButton: ImageButton = root.findViewById(R.id.np_party)
    private val barButtons: List<ImageButton> = listOf(root.findViewById(R.id.np_close), partyButton, root.findViewById(R.id.np_sound), root.findViewById(R.id.np_more))

    /** All that are pressed the full player's way. */
    private val shortcuts = PlayerAction.menuActions.map { root.findViewById<ImageButton>(it.id) }
    private val pageButtons: List<View> =
        shortcuts + listOf(root.findViewById(R.id.np_queue), lyricsButton, heart, outputButton, add, shuffle, previous, play, next, repeat)
    private val plainButtons: List<ImageButton> = barButtons + shortcuts + listOf(heart, lyricsButton, outputButton, add, root.findViewById(R.id.np_queue), shuffle, previous, next, repeat)

    private val artLoader: PlayerArtLoader

    var state = NowPlayingState()
        private set
    private var bound = false
    private var reading = PositionReading()
    private var lastShownSecond = -1L

    // Song / Video: the switch and the music video's picture live in their own class; the page only calls its hooks.
    private val songVideo by lazy {
        NowPlayingVideo(activity, root, artBox as ViewGroup, openness = { backdropAlpha / 255f }).also {
            it.onVideoShown = { showing ->
                videoShown = showing
                lyrics.onVideoShown(showing) // Lyrics
                queue.onVideoShown(showing)
                pauseTo(animate())
                fillTo(animate())
                updateAwake()
            }
            it.onVideoWaits = { late, told ->
                // A song that was playing goes on being one that plays, whatever its picture does to the player.
                songGoesOn = late && (songGoesOn || state.playing && !state.buffering && !stream.phase.loading)
                videoWaits = told
                renderStatus(animate = bound && animate())
                renderLoading(animate = bound && animate())
            }
        }
    }

    /** Over the lyrics in a column: the small cover's row, with the song's name. */
    private val head: View = root.findViewById(R.id.np_head)
    private val headTitle: TextView = root.findViewById(R.id.np_head_title)
    private val headArtist: TextView = root.findViewById(R.id.np_head_artist)

    private val ownRadius = resources.getDimension(R.dimen.now_playing_art_radius)
    private val headRadius = resources.getDimension(R.dimen.now_playing_head_radius)

    /** The cover's rounding as it is drawn where it rests, in its place, in the corner or on its way (the panel starts from it). */
    var restRadius = ownRadius
        private set

    /** The cover, and the one beside it in the queue, as a swipe, a pause and the lyrics move them. */
    private val covers: CoverSwipe = CoverSwipe(
        artArea, artBox, root.findViewById(R.id.np_art_side), root.findViewById(R.id.np_art_side_image), root.findViewById(R.id.np_art_side_glyph),
        onPlaced = ::onCoverPlaced,
    )

    /** The light a new song's cover comes in (Settings > Player > Light on song change). */
    private val songLight = SongLight(artArea, artBox as ViewGroup, art)

    private fun onCoverPlaced(scale: Float, cornered: Float) {
        // A full cover has neither corners nor an edge, and melts into the page; small beside the lyrics it is a cover like any other.
        val places = page.places
        val full = places?.full ?: 0f
        restRadius = PlayerSheetPose.lerp(ownRadius * (1f - full), headRadius, cornered)
        val line = (255 * (1f - full * (1f - cornered))).toInt()
        coverEdge.alpha = line
        besideEdge.alpha = line
        // Nor has one that isn't there a ground of its own: a song without a cover comes in as its note on the page alone.
        artBox.background?.alpha = line
        besideBox.background?.alpha = line
        if (places != null) artArea.melt(places.cover, places.melt, full * (1f - cornered))
        if (posedOpen && scale > 0f) shapeCover(restRadius, scale)
    }

    /** How open the page looks (1: at rest); the song's words fade with it, as the bar does. */
    private var pageOpen = 1f

    /** How much of the song's name a phone's queue has taken (0..1): in a column, where it lies over it. */
    private var titleTaken = 0f

    /** How far the page is on its way to how it is while the song is paused (0..1). */
    private val pausing = Fade { covers.paused = it; placeWords() }

    /** The paused cover and its title, or the playing one's; a music video keeps its size. */
    /** The full cover, for a song that has one and is not showing its video. */
    private val filling = Fade { page.fullShare = it }

    private fun fillTo(animate: Boolean) = filling.to(if (!videoShown && !state.artUri.isNullOrBlank()) 1f else 0f, if (animate) PAUSE_MS else 0L)

    private fun pauseTo(animate: Boolean) = pausing.to(if (state.playing || videoShown) 0f else 1f, if (animate) PAUSE_MS else 0L)

    /** The song's name: under the cover, or, with the lyrics up in a column, in the row beside the small one. */
    private fun placeWords() {
        val places = page.places ?: return
        val taken = covers.taken
        // In the wide layout only the lyrics need space for artwork above the title.
        val beside = places.headed == 0f && page.large && places.info.top < minOf(
            places.options.top, places.transport.top, places.seek.top, places.status.top, places.volume?.top ?: Float.MAX_VALUE,
        )
        val lift = if (beside) (places.info.top - places.bar.bottom) * 0.5f * (1f - taken) * (1f - places.full) else 0f
        info.translationY = (places.infoPaused.top - places.info.top) * pausing.value - lift
        // Sideways they stand higher than over the seek bar, and make way for the lyrics as those come.
        val rest = (places.optionsPaused.top - places.options.top) * pausing.value
        options.translationY = rest + (places.optionsLow - places.options.top - rest) * taken * places.headed
        info.alpha = (1f - PlayerSheetPose.smoothstep(0f, INFO_GONE, taken) * places.headed) * (1f - titleTaken * places.headed) * pageOpen
        info.visibility = if (info.alpha > 0f && settings[Keys.PLAYER_TITLE]) View.VISIBLE else View.INVISIBLE
        // The heart beside the title goes up to the small cover's row with the song's name.
        places.heart?.let {
            val up = info.translationY + (places.head.centerY - it.centerY - info.translationY) * taken * places.headed
            for (button in listOfNotNull(heart.takeIf { page.heartBeside }, add.takeIf { page.addBeside })) {
                button.translationY = up
                button.alpha = (1f - titleTaken * places.headed) * pageOpen
                button.visibility = if (button.alpha > 0f) View.VISIBLE else View.INVISIBLE
            }
            if (page.heartBeside) hearts.translationY = up
        }
        // The card player's status line is the cover's: it gives way to the lyrics and the queue.
        if (page.card) {
            status.alpha = (1f - titleTaken * places.headed) * (1f - taken) * pageOpen
            if (status.visibility != View.GONE) status.visibility = if (status.alpha > 0f) View.VISIBLE else View.INVISIBLE
        }
        head.alpha = PlayerSheetPose.smoothstep(HEAD_FROM, 1f, taken) * places.headed * pageOpen
        head.visibility = if (head.alpha > 0f) View.VISIBLE else View.INVISIBLE
        // A long name runs through once it is there.
        headTitle.isSelected = taken >= 1f
        // The name keeps beside the cover's edge as that draws in, never over the cover.
        val corner = places.corner ?: return
        val half = artBox.width * artBox.scaleX / 2f
        val middle = artBox.left + artBox.width / 2f + artBox.translationX
        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        head.translationX = if (rtl) minOf(0f, middle - half - corner.left) else maxOf(0f, middle + half - corner.right)
    }

    /** The page was laid out (or moves over for the queue). */
    private fun onPlaced(places: PlayerPlaces) {
        // Between the times it is level with them.
        status.lineHeight = if (places.statusAlone) 0 else elapsed.lineHeight
        artArea.veil(veil, places.bar.bottom + places.bar.height / 2f)
        covers.put(places)
        lyrics.onPlaced(places, page.queueShare) // Lyrics
        queue.onPlaced(places)
        placeWords()
    }

    /** The small cover (or the name beside it) was tapped: the big one again. */
    private fun showCover() {
        if (lyrics.on) lyrics.toggle()
    }

    // Lyrics: the lyrics view in the cover's place lives in its own class; the page only calls its hooks.
    val lyrics: NowPlayingLyrics = NowPlayingLyrics(
        activity, root,
        { taken, covered ->
            if (taken > 0f) songLight.leave()
            covers.take(taken, covered)
            placeWords()
        },
        controls, lyricsButton,
        seekTo = { viewModel.seekTo(it) },
        onLeaveVideo = ::leaveVideo,
        overQueue = { queue.on && !page.large },
    ).also {
        it.onChanged = {
            updateAwake()
            if (it.on) queue.giveWay(animate())
        }
    }

    private val queue: NowPlayingQueue = NowPlayingQueue(
        activity, root, page, root.findViewById(R.id.np_queue),
        onCover = { cover, title ->
            covers.hidden = cover
            titleTaken = title
            placeWords()
        },
        onOpen = { lyrics.on.also { lyrics.close() } },
        onLeaveVideo = ::leaveVideo,
    )

    /** The song goes on without its picture (the Song side of the switch): what is asked for takes the cover's place. */
    private fun leaveVideo() {
        activity.lifecycleScope.launch { activity.graph.playbackClient.setVideoMode(false) }
    }

    internal val menu = NowPlayingMenu(activity, viewModel, lyrics, queue, root)
    private var videoShown = false

    /** On Video, with no frame of it there for a moment already: the status line says so. */
    private var videoWaits = false

    /** The song played when its picture began to be waited for: the play button stays as it is meanwhile. */
    private var songGoesOn = false

    /** The status line is about the picture. A connection that is gone or being tried again is the better answer to why nothing comes. */
    private fun tellsVideo() = videoWaits && placeNote() == null && !state.error && stream.phase != StreamPhase.FAILED &&
        stream.phase != StreamPhase.WAITING_OFFLINE && stream.phase != StreamPhase.RETRYING

    /** The sheet rests fully open. */
    private var posedOpen = false

    /** The page's colours now. */
    var colors = PageColors.EMPTY
        private set

    /** Called when [colors] change (the panel follows them with the system bars' icons). */
    var onColors: ((PageColors) -> Unit)? = null

    private var colorAnimator: ValueAnimator? = null
    /** The song a finished swipe left, until the player says it has moved on: its cover is not to come back meanwhile. */
    private var leftByKey: String? = null
    private val stayedPut = Runnable {
        leftByKey = null
        artLoader.load(state.artUri)
    }

    /** The frosted cover behind the page, and the work that makes the next one. */
    private val frost = FrostDrawable()
    private var frostJob: Job? = null
    private var vibrant: Int? = null

    /** The page's backdrop (its frost and living blobs). */
    val backdrop: FrostDrawable get() = frost

    /** The frost shown now (a cover's, or the quiet one without a cover). */
    var frostShown: Frost.Result? = null
        private set

    /** Hears each new frost (the colours a new song's cover gives), and whether it crossfades in. */
    var onFrost: ((Frost.Result, Boolean) -> Unit)? = null

    /** The speed keeps its place in the line through the short rests between a song's parts. */
    private val steadySpeed = SteadySpeed()
    private val speedOver = Runnable { renderStatus(animate = false) }

    /** The current song's stream status, and its words. */
    private var stream = StreamStatus.NONE
    private val streamText = StreamStatusText(activity)
    private var spokenPhase: String? = null
    private var tapSays = 0
    private var spokenAt = 0L
    private val speakLater = Runnable { speakPhase(force = true) }

    private val thumb = GlassDrawables.dot(0, resources.getDimensionPixelSize(R.dimen.now_playing_thumb))

    /** The cover's corner radius in its box's own measure, and the line along its edge. */
    private var artRadius: Float = ownRadius
    private val coverEdge = CoverEdge(activity)
    private val besideEdge = CoverEdge(activity)
    private val besideBox: View = root.findViewById(R.id.np_art_side)

    /** The cover is drawn at [scale] now, with corners of [radius] pixels (the panel says so too, while the cover flies). */
    fun shapeCover(radius: Float, scale: Float) {
        val own = radius / scale.coerceAtLeast(LEAST_SCALE)
        coverEdge.shape(own, scale)
        besideEdge.shape(own, scale)
        if (artRadius == own) return
        artRadius = own
        artBox.invalidateOutline()
        besideBox.invalidateOutline()
    }

    /** The backdrop's opacity, 0..255 (the panel fades the page colour in as the sheet grows). */
    var backdropAlpha: Int = 255
        set(value) {
            if (field == value) return
            field = value
            frost.alpha = value
        }

    init {
        for ((box, edge) in listOf(artBox to coverEdge, besideBox to besideEdge)) {
            Artwork.styleBox(box, ownRadius, outlinePx = 0)
            box.foreground = edge
            box.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, artRadius)
            }
        }
        root.background = frost
        volumeBar.quietly = true
        page.applyControls(settings)
        page.onPlaced = ::onPlaced
        applyInsets()
        setupButtons()
        setupSeek()
        setupStatus()
        // Over the lyrics the controls are all there is: a touch between two buttons is not a line under them.
        controls.setOnTouchListener { _, _ -> lyrics.on && !lyrics.controlsHidden }
        head.setOnClickListener {
            Haptics.tick(it)
            showCover()
        }
        ViewCompat.replaceAccessibilityAction(head, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, activity.getString(R.string.now_playing_show_cover), null)
        CoverTaps(
            root.findViewById(R.id.np_art_slot), artBox,
            // Taken with no corner to go to, the cover is gone, and lies under what has its place.
            enabled = { settings[Keys.PLAYER_GESTURES] && posedOpen && !videoShown && covers.hidden == 0f && (covers.taken == 0f || covers.hasCorner) },
            jumps = { !lyrics.on && state.durationMs > 0 },
            tap = { if (lyrics.on) showCover() else lyrics.toggle() },
        ) { by ->
            viewModel.seekTo((reading.positionAt(SystemClock.elapsedRealtime()) + by).coerceIn(0L, state.durationMs))
        }
        val neutral = neutralFrost()
        frost.show(neutral, animate = false)
        frostShown = neutral
        colors = PageColors.frosted(neutral, null)
        applyColors(colors)
        artLoader = PlayerArtLoader(art) { pixels, size -> onCover(pixels, size) }
        artLoader.onChanged = { last, swiped ->
            if (settings[Keys.SONG_LIGHT] && posedOpen && !videoShown && covers.taken == 0f && covers.hidden == 0f && animate()) songLight.show(last, swiped)
            else songLight.end()
        }

        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect(::render) }
                launch {
                    viewModel.position.collect {
                        reading = it
                        updateSeek()
                        lyrics.setReading(it) // Lyrics
                    }
                }
                launch { viewModel.stream.collect(::renderStream) }
                launch { activity.graph.downloadsPort.snapshot.collect { menu.updateShortcuts(playing()) } }
                launch {
                    activity.graph.party.state.map { if (it.inParty) it.members.size else 0 }.distinctUntilChanged().collect {
                        renderParty(it)
                        menu.updateShortcuts(playing())
                    }
                }
                launch {
                    combine(viewModel.sleepTimer.deadline, viewModel.sleepTimer.tracksLeft, viewModel.sleepTimer.afterQueue) { at, _, _ -> at }.collectLatest { at ->
                        renderStatus(animate())
                        // The minutes left go down on the line as well.
                        while (at != null) {
                            delay(SLEEP_NOTE_MS)
                            renderStatus(animate = false)
                        }
                    }
                }
                launch { activity.graph.playbackClient.snapshot.map { it.current }.distinctUntilChanged().collect(::renderLinks) }
                // The Nearby devices prompt can return without an audio route change.
                launch {
                    activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        activity.graph.runtime.flow(SoundRuntime.OUTPUT).collect { showOutput() }
                    }
                }
                launch {
                    activity.graph.cast.state.collect {
                        menu.updateShortcuts(playing())
                        showOutput()
                        renderStatus(animate())
                    }
                }
                launch {
                    combine(Keys.playerOptions.map { settings.flow(it) } + settings.flow(Keys.PLAYER_ORDER) + settings.flow(Keys.PLAYER_SHORTCUTS)) { Unit }.collect {
                        page.applyControls(settings, colors.dark)
                        applyColors(colors)
                        menu.updateShortcuts(playing())
                        if (shown && page.withVolume) volume?.start() else volume?.stop()
                        frost.livingEnabled = settings[Keys.MOVING_BACKGROUND]
                        showFormat = settings[Keys.PLAYER_INFO] && settings[Keys.PLAYER_FORMAT]
                        showStreaming = settings[Keys.PLAYER_INFO] && settings[Keys.PLAYER_STREAM]
                        renderStatus(animate = false)
                    }
                }
                launch {
                    val graph = activity.graph
                    graph.userLists.load()
                    combine(graph.playbackClient.snapshot.map { it.current?.storeKey }.distinctUntilChanged(), graph.userLists.favouriteKeys) { key, keys ->
                        key != null && key in keys
                    }.distinctUntilChanged().collect(::renderHeart)
                }
            }
        }
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(page) { _, insets ->
            page.insets = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insets
        }
    }

    private fun setupButtons() {
        root.findViewById<View>(R.id.np_close).setOnClickListener { onClose() }
        root.findViewById<View>(R.id.np_sound).setOnClickListener { SettingsActivity.open(activity, SettingsActivity.Page.SOUND, SubPages.Place.END) }
        root.findViewById<View>(R.id.np_more).setOnClickListener(::openMenu)
        partyButton.setOnClickListener { SettingsActivity.open(activity, SettingsActivity.Page.LISTEN_TOGETHER, SubPages.Place.MIDDLE) }
        for (button in shortcuts) button.setOnClickListener { menu.pickShortcut(button.id, playing()) }
        outputButton.setOnClickListener { OutputSheet.show(activity) }
        heart.setOnClickListener { toggleFavourite() }
        add.setOnClickListener { playing()?.let { AddToPlaylistActivity.open(activity, listOf(it)) } }
        for (b in barButtons) b.background = ThemeColors.roundedRipple(activity, BUTTON_RADIUS_DP)
        Press.button(*barButtons.toTypedArray())
        // A press cut off from outside (a screenshot by palm, a dialog, another app) never leaves its button pressed.
        root.viewTreeObserver.addOnWindowFocusChangeListener(letGo)
        shuffle.setImageDrawable(shuffleGlyph)
        repeat.setImageDrawable(repeatGlyph)
        playImage.setImageDrawable(playGlyph)
        shuffle.setOnClickListener { viewModel.toggleShuffle() }
        repeat.setOnClickListener { viewModel.cycleRepeat() }
        next.setOnClickListener { viewModel.next() }
        previous.setOnClickListener { viewModel.previous() }
        HoldToWind(next) { step -> wind(step) }
        HoldToWind(previous) { step -> wind(-step) }
        play.setOnClickListener { viewModel.playPause() }
    }

    /** Next or previous held down: [by] further or back. Past its end the next song begins; at its start there is no further back. */
    private fun wind(by: Long): Boolean {
        val duration = state.durationMs
        if (duration <= 0) return false
        val to = reading.positionAt(SystemClock.elapsedRealtime()) + by
        if (to >= duration) {
            if (state.hasNext) viewModel.next()
            return state.hasNext
        }
        viewModel.seekTo(to.coerceAtLeast(0L))
        return to > 0
    }

    private fun releasePresses() {
        for (button in pageButtons + barButtons) button.isPressed = false
    }

    /** The output button wears what the music plays on: the phone, earbuds, a speaker, a TV. */
    private fun showOutput() {
        outputs.indicator(activity.graph.cast.state.value).show(outputButton)
    }

    /** Animations run: the page is on screen and the phone's animations are on. */
    private fun animate() = root.isAttachedToWindow && root.isShown && ValueAnimator.areAnimatorsEnabled()

    /**
     * The page is fully up and on screen ([on]), or not (moving, folded, the screen stopped): the backdrop's colours drift only while
     * it is.
     */
    fun setLiving(on: Boolean) = frost.setLiving(on)

    /** The page came on screen (the panel started to open): the seek bar catches up with the playhead. */
    fun onShown() {
        shown = true
        if (page.withVolume) volume?.start()
        outputs.watch(::showOutput)
        queue.onShown()
        lastShownSecond = -1
        updateSeek()
        songVideo.onShown() // Song / Video
        lyrics.onShown(true) // Lyrics
    }

    /**
     * The panel posed the page for a frame; [expanded]: the sheet rests fully open. Lyrics hand the controls back to the panel off it,
     * and start their crossfade once it has landed.
     */
    fun onPosed(expanded: Boolean) {
        val pageAlpha = bar.alpha
        pageOpen = if (expanded) 1f else pageAlpha
        placeWords()
        lyrics.onPosed(expanded, pageAlpha) // Lyrics
        queue.onPosed(expanded, pageAlpha)
        songVideo.onPosed() // Song / Video
        if (posedOpen == expanded) return
        posedOpen = expanded
        if (!expanded) songLight.leave()
        seek.running = reading.playing && expanded
        updateAwake()
    }

    /** The sheet folded into the mini player: lyrics mode ends (left open, they come back once it is open again). */
    fun onCollapsed() {
        lyrics.onCollapsed() // Lyrics
        queue.onCollapsed()
    }

    /** Whether a drag down that began at ([x], [y]) is the lyrics' to scroll, not the sheet's to close. */
    fun claimsDownDrag(x: Float, y: Float): Boolean = lyrics.claimsDownDrag(x, y) || queue.claimsDownDrag(x, y) // Lyrics

    // The seek bar: it follows the playhead pixel by pixel while the song plays and the page is on screen, the finger while it is
    // dragged, and after a drag it stays where it was let go until the player gets there (PlayerScrub).

    @android.annotation.SuppressLint("ClickableViewAccessibility") // The bar handles the touch itself.
    private fun setupSeek() {
        seek.max = SEEK_STEPS
        remaining.background = ThemeColors.roundedRipple(activity, LINK_RADIUS_DP)
        remaining.setOnClickListener {
            wholeLength = !wholeLength
            settings[Keys.TIME_WHOLE_LENGTH] = wholeLength
            lastShownSecond = -1
            updateSeek()
        }
        // What a finger takes hold of; the bar draws its own (WaveSeekBar).
        seek.thumb = thumb
        // The finger's height over the bar sets how far a move goes (FineScrub). The bar still handles the touch itself.
        seek.setOnTouchListener { view, event ->
            val over = -event.y / view.resources.displayMetrics.density
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> held.down(event.x)
                MotionEvent.ACTION_MOVE -> {
                    val dragging = viewModel.scrub.dragging
                    if (dragging && fine.lift(over)) Haptics.tick(view)
                    held.move(event.x, if (dragging) fine.rate else FineScrub.Rate.FULL)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> held.up()
            }
            false
        }
        seek.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (!viewModel.scrub.dragging) {
                    // TalkBack or a keyboard moved the bar: there is no finger to lift, so it seeks at once.
                    viewModel.seekTo(positionOf(progress))
                    return
                }
                val at = fine.move(progress)
                // Slower than the finger: the thumb goes where the song goes, not where the finger is.
                if (at != progress) seekBar.progress = at
                viewModel.scrub.drag(positionOf(at))
                updateSeek()
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) {
                fine.start(seekBar.progress, SEEK_STEPS)
                viewModel.scrub.drag(positionOf(seekBar.progress))
                updateSeek()
            }

            override fun onStopTrackingTouch(seekBar: SeslSeekBar) {
                val target = viewModel.scrub.release(state.song?.key)
                if (target != null) viewModel.seekTo(target)
                updateSeek()
            }
        })
    }

    private fun positionOf(progress: Int): Long = (progress.toLong() * state.durationMs / SEEK_STEPS)

    private val tick = Runnable { updateSeek() }

    /** Sets the seek bar and the times from the reading; while the song plays on screen, comes back when the thumb next moves a pixel or the clock a second. */
    fun updateSeek() {
        root.removeCallbacks(tick)
        val duration = state.durationMs.takeIf { it > 0 } ?: reading.durationMs
        val now = SystemClock.elapsedRealtime()
        val position = viewModel.scrub.shown(reading.positionAt(now), state.song?.key)
        if (duration > 0) {
            if (!viewModel.scrub.dragging) seek.progress = (position * SEEK_STEPS / duration).toInt()
            seek.secondaryProgress = (loadedTo(position, duration) * SEEK_STEPS / duration).toInt()
            seek.isEnabled = true
        } else {
            seek.progress = 0
            seek.secondaryProgress = 0
            seek.isEnabled = false
        }
        seek.running = reading.playing && duration > 0 && posedOpen
        val second = position / 1000
        if (second != lastShownSecond || duration <= 0) {
            lastShownSecond = second
            elapsed.text = PlayerTime.format(position)
            held.say(elapsed.text)
            remaining.text = if (duration > 0) PlayerTime.end(activity, position, duration, wholeLength) else ""
        }
        if (reading.playing && duration > 0 && root.isAttachedToWindow && root.isShown &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) {
            val speed = reading.speed.coerceAtLeast(MIN_SPEED)
            val perPixel = duration / speed / seek.width.coerceAtLeast(1)
            val toNextSecond = (1000 - position % 1000) / speed
            root.postDelayed(tick, minOf(perPixel, toNextSecond).toLong().coerceIn(MIN_TICK_MS, MAX_TICK_MS))
        }
    }

    /**
     * How far the song is loaded: the player's buffered position, or further by the stream status (it is newer while the song
     * loads, when the playhead does not tick); the whole song when it is all on the phone.
     */
    private fun loadedTo(position: Long, duration: Long): Long {
        val st = stream
        val fromStatus = when {
            st.phase == StreamPhase.SAVED || st.phase == StreamPhase.LOCAL || st.loadedToEnd -> duration
            st.phase != StreamPhase.NONE -> reading.positionMs + st.aheadMs
            else -> 0L
        }
        return maxOf(reading.bufferedMs, fromStatus, position).coerceAtMost(duration)
    }

    fun stop() {
        shown = false
        frost.setLiving(false)
        seek.running = false
        held.up()
        releasePresses()
        volume?.stop()
        outputs.stop()
        root.removeCallbacks(tick)
        root.removeCallbacks(speakLater)
        songVideo.onHidden() // Song / Video
        lyrics.onShown(false) // Lyrics
    }

    // The cover's swipe (the panel passes the page's sideways drags here).

    private val flick = ViewConfiguration.get(activity).scaledMinimumFlingVelocity.toFloat()

    /** Whether a sideways drag that began at ([x], [y]) in the page is the cover's: level with it, in its own column. */
    fun canSwipe(x: Float, y: Float): Boolean {
        // Nor while the lyrics or the queue have its place, or it is still on its way to another song.
        if (!settings[Keys.PLAYER_GESTURES]) return false
        if (covers.taken > 0f || covers.hidden > 0f || covers.landing || leftByKey != null) return false
        val places = page.places ?: return false
        val cover = if (pausing.value >= 0.5f) places.coverPaused else places.cover
        val bottom = if (places.full > 0f) places.touch.bottom else cover.bottom
        return cover.height > 0f && x >= places.pane.left && x <= places.pane.right && y >= cover.top && y <= bottom
    }

    /** The veil under the bar's icons while full covers are swiped; it goes as the page takes the new cover's colours. */
    private val veiling = Fade { artArea.swiped = it }

    fun onSwipeStart(): Boolean {
        if (state.song == null) return false
        veiling.to(1f, if (animate()) PAUSE_MS / 2 else 0L)
        covers.begin(state.beside(next = true), state.beside(next = false))
        return true
    }

    fun onSwipe(total: Float) = covers.drag(total)

    fun onSwipeEnd(total: Float, velocity: Float, cancelled: Boolean) {
        val beside = if (cancelled) null else covers.meant(total, velocity, flick)
        if (beside == null) {
            veiling.to(0f, if (animate()) PAUSE_MS else 0L)
            covers.cancel()
            return
        }
        Haptics.tick(root)
        val from = state.song?.key
        // The next cover comes to rest first; then the player goes to its song, and the words change with that.
        covers.finish(beside) { picture ->
            veiling.to(0f, if (animate()) PAUSE_MS * 2 else 0L)
            if (state.song?.key != from) return@finish
            leftByKey = from
            root.removeCallbacks(stayedPut)
            root.postDelayed(stayedPut, CONFIRM_MS)
            artLoader.adopt(beside.art, picture)
            viewModel.playRow(beside.row)
        }
    }

    // State.

    private fun render(state: NowPlayingState) {
        val old = this.state
        this.state = state
        if (state.idle) return
        val animate = bound && animate()
        updateAwake()
        if (old.error != state.error || old.speed != state.speed) renderStatus(animate)
        if (state.song?.key != leftByKey) {
            leftByKey = null
            artLoader.load(state.artUri)
        }
        artGlyph.visibility = if (state.artUri.isNullOrBlank()) View.VISIBLE else View.INVISIBLE

        info.show(state.song!!)
        headTitle.text = state.song.title
        headArtist.text = state.song.artist

        playGlyph.setPlaying(state.playing, animate && old.playing != state.playing)
        renderLoading(animate)
        play.contentDescription = activity.getString(if (state.playing) R.string.mini_player_pause else R.string.mini_player_play)

        next.isEnabled = state.hasNext
        previous.isEnabled = true
        renderModes(state, animate)
        if (old.durationMs != state.durationMs || old.song?.key != state.song.key) {
            lastShownSecond = -1
            updateSeek()
        }
        pauseTo(animate = animate && old.playing != state.playing)
        fillTo(animate)
        bound = true
    }

    /** [listeners] in this phone's session, 0: there is none. In one, every song plays once. */
    private fun renderParty(listeners: Int) {
        partyButton.isVisible = listeners > 0
        partyButton.contentDescription = if (listeners == 0) null
        else activity.getString(R.string.listen_together_button, activity.resources.getQuantityString(R.plurals.listen_together_people, listeners, listeners))
        repeat.isEnabled = listeners == 0
    }

    private fun renderModes(state: NowPlayingState, animate: Boolean) {
        shuffleGlyph.show(state.shuffle, animate)
        val (mode, label) = when (state.repeatMode) {
            Player.REPEAT_MODE_ALL -> RepeatGlyph.Mode.ALL to R.string.now_playing_repeat_all
            Player.REPEAT_MODE_ONE -> RepeatGlyph.Mode.ONE to R.string.now_playing_repeat_one
            else -> RepeatGlyph.Mode.OFF to R.string.now_playing_repeat_off
        }
        repeatGlyph.show(mode, animate)
        ViewCompat.setStateDescription(shuffle, activity.getString(if (state.shuffle) R.string.now_playing_shuffle_on else R.string.now_playing_shuffle_off))
        ViewCompat.setStateDescription(repeat, activity.getString(label))
    }

    // The page's colours: a frost of the cover when there is one, a quiet one from the theme otherwise; a change crossfades.

    private fun dark() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun neutralFrost(): Frost.Result =
        Frost.neutral(ThemeColors.attr(activity, android.R.attr.colorBackground) or OPAQUE, dark())

    /** What a full cover has over its upper edge, under the bar's icons. */
    private var veil = 0

    /** A new cover's small pixels ([size] square; none: no cover): its frost is worked out off the main thread, then shown. */
    private fun onCover(pixels: IntArray, size: Int) {
        frostJob?.cancel()
        val systemDark = dark()
        val background = ThemeColors.attr(activity, android.R.attr.colorBackground) or OPAQUE
        frostJob = activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                if (pixels.isEmpty()) Frost.neutral(background, systemDark) else Frost.fromCover(pixels, size, size, systemDark)
            }
            veil = withContext(Dispatchers.Default) { CoverArea.veilFor(pixels, size, Frost.textOn(result.dark)) }
            page.places?.let { artArea.veil(veil, it.bar.bottom + it.bar.height / 2f) }
            showFrost(result)
        }
    }

    private fun showFrost(result: Frost.Result) {
        val animate = bound && animate() && colors != PageColors.EMPTY
        vibrant = result.vibrant
        songLight.colors = SongLight.colorsOf(result)
        frost.show(result, animate)
        frostShown = result
        onFrost?.invoke(result, animate)
        val next = PageColors.frosted(result, result.vibrant)
        val from = colors
        colorAnimator?.cancel()
        if (!animate) {
            colors = next
            applyColors(next)
            return
        }
        val evaluator = ArgbEvaluator()
        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FrostDrawable.CROSSFADE_MS
            addUpdateListener {
                val t = it.animatedFraction
                fun mix(a: Int, b: Int) = evaluator.evaluate(t, a, b) as Int
                colors = PageColors(
                    top = mix(from.top, next.top), bottom = mix(from.bottom, next.bottom), title = mix(from.title, next.title),
                    secondary = mix(from.secondary, next.secondary), icon = mix(from.icon, next.icon), barIcon = mix(from.barIcon, next.barIcon),
                    time = mix(from.time, next.time), accent = mix(from.accent, next.accent), seek = mix(from.seek, next.seek), onAccent = mix(from.onAccent, next.onAccent), glass = mix(from.glass, next.glass),
                    glassStroke = mix(from.glassStroke, next.glassStroke), dark = if (t < 0.5f) from.dark else next.dark,
                )
                applyColors(colors)
            }
            start()
        }
    }

    private fun applyColors(c: PageColors) {
        songVideo.applyColors(c) // Song / Video
        // The card player's artist is a little off the title's white.
        val artistColor = if (page.card) ColorUtils.setAlphaComponent(c.title, ARTIST_ALPHA) else c.title
        info.setColor(c.title, artistColor)
        headTitle.setTextColor(c.title)
        headArtist.setTextColor(if (page.card) artistColor else c.secondary)
        elapsed.setTextColor(c.time)
        remaining.setTextColor(c.time)
        held.setColor(c.time)
        status.color = if (page.card) ColorUtils.setAlphaComponent(c.title, STATUS_ALPHA) else c.secondary
        artGlyph.imageTintList = ColorStateList.valueOf(c.secondary)
        fun faded(color: Int) = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(ColorUtils.setAlphaComponent(color, DISABLED_ALPHA), color),
        )
        val icon = faded(c.icon)
        val barIcon = faded(c.barIcon)
        for (b in plainButtons) b.imageTintList = if (b in barButtons) barIcon else icon
        for (b in pageButtons) PlayerButton.shade(b, c.dark)
        // The card player's play button is a solid disc with the glyph cut out of it in the page's colour.
        val onPlay = if (page.card) faded(c.bottom or OPAQUE) else icon
        playDisc.backgroundTintList = ColorStateList.valueOf(c.icon or OPAQUE)
        playImage.imageTintList = onPlay
        tintHeart()
        hearts.setColor(c.icon)
        volumeBar.setColors(c.secondary)
        lyrics.applyColors(c) // Lyrics
        queue.applyColors(c)
        (spinner as? com.fahadali.onemusic.ui.common.BusySpinner)?.tint(onPlay.defaultColor)
        ring.color = onPlay.defaultColor
        seek.setColors(c.seek, c.title)
        onColors?.invoke(c)
    }

    // The stream status: the line under the times, the play button's ring while the song loads, and Stream details.

    private fun setupStatus() {
        status.background = ThemeColors.roundedRipple(activity, STATUS_RADIUS_DP)
        status.setOnClickListener { if (stream.phase == StreamPhase.FAILED || state.error) viewModel.playPause() else if (placeNote() != null) OutputSheet.show(activity) else openStreamDetails() }
        sayTap(R.string.stream_a11y_open_details)
    }

    /** What TalkBack says a tap on the line does. */
    private fun sayTap(label: Int) {
        if (label == tapSays) return
        tapSays = label
        ViewCompat.replaceAccessibilityAction(status, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, activity.getString(label), null)
    }

    fun openStreamDetails() {
        if (stream.phase == StreamPhase.NONE) return
        StreamDetailsSheet.show(activity.supportFragmentManager, vibrant ?: 0)
    }

    private fun renderStream(st: StreamStatus) {
        val old = stream
        stream = st
        renderStatus(animate = bound && animate())
        speakPhase(force = false)
        renderLoading(animate = bound && animate() && old.mediaId == st.mediaId)
        updateSeek()
    }

    /**
     * The line under the times: how the song loads, why it can't play (a tap tries again), and once it simply plays, what is set for
     * now (a changed speed, a sleep timer) before the figures of its sound. On a TV it says which one instead, and a tap leads to the outputs.
     */
    private fun renderStatus(animate: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val st = steadySpeed.of(stream, now)
        status.removeCallbacks(speedOver)
        // Only once a rest has begun: while a part comes, its end is told.
        if (!stream.transferring) steadySpeed.leftMs(now).let { if (it > 0) status.postDelayed(speedOver, it) }
        val told = streamText.line(st, showFormat, showStreaming)
        val failed = st.phase == StreamPhase.FAILED || state.error
        val place = placeNote()
        val waits = tellsVideo()
        val line = when {
            failed -> activity.getString(R.string.now_playing_failed, told ?: activity.getString(R.string.now_playing_error))
            place != null -> listOfNotNull(place, sleepNote()).joinToString(activity.getString(R.string.stream_separator))
            waits -> activity.getString(R.string.now_playing_video_loading)
            st.phase.loading && told != null -> told
            else -> listOfNotNull(speedNote(), sleepNote(), told).joinToString(activity.getString(R.string.stream_separator)).ifEmpty { null }
        }
        // The card player also tells a kept song's sample rate and channels (a file's line has the rate already).
        val kept = st.phase == StreamPhase.SAVED || st.phase == StreamPhase.DOWNLOADED || st.phase == StreamPhase.FROM_CACHE
        val sound = if (!page.card || !showFormat || failed || place != null || waits || !(kept || st.phase == StreamPhase.LOCAL)) emptyList() else {
            listOfNotNull(st.sampleRateHz.takeIf { kept && it > 0 }?.let(streamText::khz), streamText.channels(st.channels))
        }
        val full = line?.let { (listOf(it) + sound).joinToString(activity.getString(R.string.stream_separator)) }
        // Keep the default layout steady during transitions. Reclaim the row when its details are switched off.
        page.showStatus(failed || (settings[Keys.PLAYER_INFO] && line != null) || (showFormat && showStreaming && settings[Keys.PLAYER_PROGRESS]))
        status.setText(full, if (failed) FAILED_KEY else if (place != null) PLACE_KEY else if (waits) VIDEO_KEY else StreamStatusText.keyOf(st), animate)
        status.contentDescription = if (waits || place != null && !failed) full else spokenPhase
        sayTap(if (failed) R.string.ytm_try_again else if (place != null) R.string.output_choose else R.string.stream_a11y_open_details)
        val known = line != null && (st.phase != StreamPhase.NONE || failed || place != null)
        status.isClickable = known
        status.isFocusable = known
        status.importantForAccessibility = if (known || waits) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The TV or speaker the music plays on, or is about to. */
    private fun placeNote(): String? = when (val at = activity.graph.cast.state.value) {
        CastState.Phone -> null
        is CastState.Connecting -> activity.getString(R.string.cast_connecting_to, at.device.name)
        is CastState.There -> activity.getString(if (at.waiting) R.string.cast_waiting_for else R.string.cast_on, at.device.name)
    }

    private fun speedNote(): String? = state.speed.takeIf { it != 1f }?.let { PlaySpeedSheet.label(activity, it) }

    private fun sleepNote(): String? {
        val timer = viewModel.sleepTimer
        val left = timer.remainingMs()
        return when {
            timer.afterTrack.value -> activity.getString(R.string.now_playing_sleep_song)
            timer.tracksLeft.value != null -> timer.tracksLeft.value!!.let { activity.resources.getQuantityString(R.plurals.now_playing_sleep_songs, it, it) }
            timer.afterQueue.value -> activity.getString(R.string.now_playing_sleep_queue)
            left != null -> activity.getString(R.string.now_playing_sleep_minutes, ((left + 59_999) / 60_000).toInt())
            else -> null
        }
    }

    /**
     * TalkBack hears the status line's phase, not its figures: its description is the phase alone, changed at most once every
     * [SPEAK_GAP_MS] (a quick run of phases is told once, as where it ended).
     */
    private fun speakPhase(force: Boolean) {
        val phrase = streamText.phrase(stream)
        if (phrase == spokenPhase) return
        val now = SystemClock.uptimeMillis()
        root.removeCallbacks(speakLater)
        if (!force && now - spokenAt < SPEAK_GAP_MS) {
            root.postDelayed(speakLater, SPEAK_GAP_MS - (now - spokenAt))
            return
        }
        spokenPhase = phrase
        spokenAt = now
        if (placeNote() == null && !tellsVideo()) status.contentDescription = phrase
    }

    /**
     * The play button while the song loads: a ring filling toward the buffer playback starts at while bytes are on their way, the
     * plain spinner while the stream is still being found (or the wait is the network's), the glyph otherwise.
     */
    private fun renderLoading(animate: Boolean) {
        val st = stream
        val lost = st.phase == StreamPhase.WAITING_OFFLINE || st.phase == StreamPhase.RETRYING
        val waiting = (state.buffering || (state.playing && st.phase.loading)) && (!songGoesOn || lost)
        val measured = st.phase == StreamPhase.CONNECTING || st.phase == StreamPhase.BUFFERING
        val showRing = waiting && measured
        spinner.visibility = if (waiting && !measured) View.VISIBLE else View.GONE
        ring.visibility = if (showRing) View.VISIBLE else View.GONE
        if (showRing) ring.setProgress(st.startFraction, animate)
        playImage.visibility = if (waiting) View.INVISIBLE else View.VISIBLE
        ViewCompat.setStateDescription(play, if (waiting) activity.getString(R.string.mini_player_loading) else null)
    }

    /** The heart filled while the song is a favourite, an outline otherwise, both in the page's icon colour. */
    private fun renderHeart(on: Boolean) {
        val moves = heartTapped && on != favourite && animate()
        heartTapped = false
        favourite = on
        heart.setImageResource(if (on) dev.oneuiproject.oneui.R.drawable.ic_oui_heart else PlayerAction.FAVOURITE.icon)
        tintHeart()
        heart.contentDescription = activity.getString(if (on) R.string.now_playing_unfavourite else R.string.now_playing_favourite)
        if (!moves) return
        heart.dip(fades = on)
        if (on && heart.isShown) {
            hearts.translationX = heart.x + heart.width / 2f - hearts.width / 2f
            hearts.rise()
        }
    }

    /** The card player's heart wears the song's accent while it is a favourite. */
    private fun tintHeart() {
        heart.imageTintList = ColorStateList.valueOf(if (page.card && favourite) colors.accent else colors.icon)
    }

    private fun playing(): Song? = activity.graph.playbackClient.snapshot.value.current

    private fun toggleFavourite() {
        val song = playing() ?: return
        Haptics.tick(heart)
        heartTapped = true
        activity.lifecycleScope.launch { activity.graph.userLists.toggleFavourite(song) }
    }

    private fun openMenu(anchor: View) = menu.open(anchor, playing())

    /** Opens a page of the song's (its album, its artist) on the main screen; the player's sheet folds as it comes. */
    private fun openPage(find: suspend SongPages.() -> PageAddress?) {
        val song = playing() ?: return
        activity.lifecycleScope.launch { SongPages(song).find()?.let(activity::openPage) }
    }

    /** The title leads to the album and the artist's name to the artist, where the song has them; and what can go into a playlist. */
    private fun renderLinks(song: Song?) {
        menu.updateShortcuts(song)
        val pages = song?.let(::SongPages)
        info.setLinks(
            title = if (pages?.hasAlbum == true) View.OnClickListener { openPage { album(activity) } } else null,
            artist = if (pages?.hasArtist == true) View.OnClickListener { openPage { artist(activity) } } else null,
        )
        // Songs on this phone and YouTube Music tracks go into playlists; a file another app opened does not.
        add.isEnabled = song != null && (song.localUri != null || song.isOnline())
    }

    /**
     * The screen stays on while there is something to watch: lyrics or a music video, with the page fully up and the song playing.
     * Anything else lets it time out as usual.
     */
    private fun updateAwake() {
        root.keepScreenOn = posedOpen && state.playing && (lyrics.on || videoShown)
    }

    fun release() {
        volume?.stop()
        outputs.stop()
        songVideo.release() // Song / Video
        lyrics.release() // Lyrics
        queue.release()
        root.removeCallbacks(tick)
        status.removeCallbacks(speedOver)
        artLoader.release()
        songLight.end()
        pausing.cancel()
        held.up()
        covers.release()
        root.viewTreeObserver.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(letGo)
        root.removeCallbacks(stayedPut)
        colorAnimator?.cancel()
        frostJob?.cancel()
        frost.stop()
        root.removeCallbacks(speakLater)
    }

    /**
     * The page's colours over its frost: [top] and [bottom] are the frost's own (the system bars' icons follow them), the rest goes
     * on it: One UI 9.5's own white or near-black for the text, the buttons ([icon]; those in the bar [barIcon]) and the times ([time]),
     * whichever of the two reads there. [dark]: a dark frost with white text; light: near-black text. [accent] and [seek] are the
     * cover's colour where it reads on the frost, else the text colour, [glass] and [glassStroke] the fill and edge of glass on the page
     * (the Song / Video switch). Never the theme's blue.
     */
    data class PageColors(
        val top: Int,
        val bottom: Int,
        val title: Int,
        val secondary: Int,
        val icon: Int,
        val barIcon: Int,
        val time: Int,
        val accent: Int,
        /** The seek bar: the cover's colour, as strong as it can be read on the part of the page the bar is on. */
        val seek: Int,
        val onAccent: Int,
        val glass: Int,
        val glassStroke: Int,
        val dark: Boolean,
    ) {
        companion object {
            val EMPTY = PageColors(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false)

            /** The colours on [frost], with [vibrant] (the cover's colourful tone, if any) for the seek bar. */
            fun frosted(frost: Frost.Result, vibrant: Int?): PageColors {
                val dark = frost.dark
                val text = Frost.textOn(dark)
                val accent = vibrant
                    ?.let { ArtworkTint.tone(it, if (dark) VIBRANT_ON_DARK else VIBRANT_ON_LIGHT) }
                    ?.takeIf { a -> listOf(frost.top, frost.mid, frost.bottom).all { ArtworkTint.contrast(a, it) >= ArtworkTint.CONTROL_CONTRAST } }
                    ?: text
                return PageColors(
                    top = frost.top,
                    bottom = frost.bottom,
                    title = text,
                    secondary = ColorUtils.setAlphaComponent(text, (255 * Frost.secondaryAlpha(frost.dark)).toInt()),
                    icon = if (dark) WHITE else text,
                    barIcon = if (dark) text else ColorUtils.setAlphaComponent(text, BAR_ON_LIGHT),
                    time = if (dark) TIME_ON_DARK else text,
                    accent = accent,
                    seek = vibrant?.let { colour ->
                        (if (dark) SEEK_ON_DARK else SEEK_ON_LIGHT).firstNotNullOfOrNull { tone ->
                            ArtworkTint.tone(colour, tone).takeIf { a -> listOf(frost.mid, frost.bottom).all { ArtworkTint.contrast(a, it) >= ArtworkTint.CONTROL_CONTRAST } }
                        }
                    } ?: text,
                    onAccent = text,
                    glass = if (dark) ColorUtils.setAlphaComponent(BLACK, GLASS_ON_DARK) else ColorUtils.setAlphaComponent(WHITE, GLASS_ON_LIGHT),
                    glassStroke = if (dark) ColorUtils.setAlphaComponent(WHITE, EDGE_ON_DARK) else ColorUtils.setAlphaComponent(BLACK, EDGE_ON_LIGHT),
                    dark = dark,
                )
            }

            private const val WHITE = 0xFFFFFFFF.toInt()
            private const val BLACK = 0xFF000000.toInt()
            private const val TIME_ON_DARK = 0xFFF5F5F5.toInt()

            /** The bar's buttons on a light page: 80 %. */
            private const val BAR_ON_LIGHT = 0xCC

            /** The cover's tone as the seek bar shows it: light on a dark frost, deep on a light one. */
            private const val VIBRANT_ON_DARK = 0.74f
            private const val VIBRANT_ON_LIGHT = 0.32f

            /** The seek bar's tones, the strongest colour first. */
            private val SEEK_ON_DARK = listOf(0.6f, 0.68f, 0.76f, 0.83f, 0.89f)
            private val SEEK_ON_LIGHT = listOf(0.4f, 0.32f, 0.26f, 0.2f)

            /** Glass on the page: the frost deepened under white glyphs, lifted under dark ones. Edges a hairline. */
            private const val GLASS_ON_DARK = 0x59
            private const val GLASS_ON_LIGHT = 0x99
            private const val EDGE_ON_DARK = 0x3D
            private const val EDGE_ON_LIGHT = 0x14
        }
    }

    companion object {
        /** The cover and the title to the paused song's places and back: One UI 9.5's time. */
        const val PAUSE_MS = 300L

        /** A song swiped to that has not come by then is not coming: the cover goes back to the one playing. */
        const val CONFIRM_MS = 1_000L

        private const val MIN_SPEED = 0.25f
        private const val MIN_TICK_MS = 16L
        private const val MAX_TICK_MS = 1000L

        private const val SEEK_STEPS = 10_000
        private const val BUTTON_RADIUS_DP = 24f

        /** A button that does nothing now: 40 %. */
        private const val DISABLED_ALPHA = 0x66
        private const val LINK_RADIUS_DP = 10f
        private const val STATUS_RADIUS_DP = 14f
        private const val LEAST_SCALE = 0.01f

        /** The name beside the small cover comes in from here, and has left its place under the cover by here (parts of the cover's way). */
        private const val HEAD_FROM = 0.7f
        private const val INFO_GONE = 0.4f
        private const val SLEEP_NOTE_MS = 20_000L
        private const val FAILED_KEY = -7
        private const val PLACE_KEY = -8
        private const val VIDEO_KEY = -9

        private const val OPAQUE = 0xFF000000.toInt()
        private const val ARTIST_ALPHA = 0xC4
        private const val STATUS_ALPHA = 0xB8

        /** TalkBack hears at most one phase change in this long. */
        const val SPEAK_GAP_MS = 1_500L
    }
}
