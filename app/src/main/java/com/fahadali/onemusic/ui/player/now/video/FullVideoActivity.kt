package com.fahadali.onemusic.ui.player.now.video

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SeslSeekBar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.player.now.NowPlayingState
import com.fahadali.onemusic.ui.player.now.NowPlayingViewModel
import com.fahadali.onemusic.ui.player.now.PlayerTime
import dev.oneuiproject.oneui.R as OuiR
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The music video over the whole screen, on black, on its side (upright for a tall video). A tap shows the controls (the song, the
 * seek bar, previous, play and next) and the system bars, which go again after a moment while it plays; two taps on the left or right
 * third go ten seconds back or on. It closes with its button or Back, and by itself when what plays next has no picture. Left for the
 * home screen while it plays, or with its button, it goes on in a floating window ([VideoWindow]).
 *
 * The player draws into this page's view while the page is on screen; Now Playing under it takes the picture back when it shows again.
 */
class FullVideoActivity : AppCompatActivity() {

    private val viewModel: NowPlayingViewModel by viewModels { NowPlayingViewModel.Factory }
    private val client get() = graph.playbackClient

    private lateinit var picture: TextureView
    private lateinit var controls: View
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var play: ImageButton
    private lateinit var previous: ImageButton
    private lateinit var next: ImageButton
    private lateinit var seek: SeslSeekBar
    private val disc: JumpDisc by lazy { findViewById(R.id.full_video_disc) }
    private lateinit var elapsed: TextView
    private lateinit var length: TextView
    private lateinit var skipped: TextView
    private lateinit var spinner: View
    private lateinit var loading: View
    private lateinit var floating: VideoWindow

    private var state = NowPlayingState()
    private var reading = PositionReading()
    private var aspect = VideoOffer.DEFAULT_ASPECT
    private var leaving: Job? = null

    /** The controls and the system bars are up. */
    var controlsShown = true
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContentView(R.layout.activity_full_video)
        client.bind(this)
        picture = findViewById(R.id.full_video_picture)
        controls = findViewById(R.id.full_video_controls)
        title = findViewById(R.id.full_video_title)
        artist = findViewById(R.id.full_video_artist)
        play = findViewById(R.id.full_video_play)
        previous = findViewById(R.id.full_video_previous)
        next = findViewById(R.id.full_video_next)
        seek = findViewById(R.id.full_video_seek)
        elapsed = findViewById(R.id.full_video_elapsed)
        length = findViewById(R.id.full_video_length)
        skipped = findViewById(R.id.full_video_skipped)
        spinner = findViewById(R.id.full_video_spinner)
        loading = findViewById(R.id.full_video_loading)
        floating = VideoWindow(this, picture)

        WindowCompat.getInsetsController(window, window.decorView).systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // The bars' room is kept while they are away, so the controls do not move.
        ViewCompat.setOnApplyWindowInsetsListener(controls) { v, insets ->
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        picture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            picture.fitPicture(aspect)
            floating.onLayout()
        }
        setupButtons()
        setupSeek()
        setupTaps()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { combine(viewModel.state, client.videoOffer) { state, offer -> state to offer }.collect { (state, offer) -> show(state, offer) } }
                launch {
                    viewModel.position.collect {
                        reading = it
                        updateSeek()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        client.setVideoView(picture)
        // Made again while it floats (the phone's theme changed), or the screen is on again.
        if (isInPictureInPictureMode) onAfloat() else showControls(true)
    }

    override fun onResume() {
        super.onResume()
        // Out of the floating window over the whole screen again: Now Playing may have taken the picture in between.
        if (!isInPictureInPictureMode) client.setVideoView(picture)
    }

    /** In the floating window, which has buttons of its own. */
    private fun onAfloat() {
        mutableAfloat.value = true
        controls.animate().cancel()
        controls.visibility = View.GONE
        controlsShown = false
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isFinishing) floating.onLeaving()
    }

    override fun onPictureInPictureModeChanged(inWindow: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inWindow, newConfig)
        if (inWindow) return onAfloat()
        mutableAfloat.value = false
        // Back over the whole screen, or closed: Android stops the page before it says so. The song then goes on without its picture.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) showControls(true) else finish()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) mutableAfloat.value = false
        super.onDestroy()
    }

    override fun onStop() {
        client.dropVideoView(picture)
        controls.removeCallbacks(hide)
        controls.removeCallbacks(tick)
        super.onStop()
    }

    private fun setupButtons() {
        findViewById<View>(R.id.full_video_back).setOnClickListener { finish() }
        findViewById<View>(R.id.full_video_leave).setOnClickListener { finish() }
        findViewById<View>(R.id.full_video_float).apply {
            isVisible = floating.possible
            setOnClickListener {
                // Said before it is so: Now Playing under this page comes back at once, and must leave the picture alone.
                mutableAfloat.value = true
                if (!floating.enter()) {
                    mutableAfloat.value = false
                    Toast.makeText(this@FullVideoActivity, R.string.video_float_refused, Toast.LENGTH_LONG).show()
                }
            }
        }
        Press.button(play, previous, next)
        play.setOnClickListener { act(viewModel::playPause) }
        previous.setOnClickListener { act(viewModel::previous) }
        next.setOnClickListener { act(viewModel::next) }
    }

    /** A button's [action]; the controls stay a moment longer. */
    private fun act(action: () -> Unit) {
        action()
        stay()
    }

    private fun setupSeek() {
        seek.max = SEEK_STEPS
        seek.setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeslSeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (viewModel.scrub.dragging) viewModel.scrub.drag(positionOf(progress)) else viewModel.seekTo(positionOf(progress))
                updateSeek()
            }

            override fun onStartTrackingTouch(seekBar: SeslSeekBar) {
                viewModel.scrub.drag(positionOf(seekBar.progress))
                controls.removeCallbacks(hide)
            }

            override fun onStopTrackingTouch(seekBar: SeslSeekBar) {
                viewModel.scrub.release(state.song?.key)?.let(viewModel::seekTo)
                updateSeek()
                stay()
            }
        })
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // A tap is also the picture's click; the two-tap jumps have the seek bar.
    private fun setupTaps() {
        picture.setOnClickListener { showControls(!controlsShown) }
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean = picture.performClick()

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val third = picture.width / 3f
                when {
                    e.x < third -> jump(-JUMP_MS)
                    e.x > third * 2 -> jump(JUMP_MS)
                    else -> viewModel.playPause()
                }
                return true
            }
        })
        val touch = View.OnTouchListener { _, event -> taps.onTouchEvent(event) }
        picture.setOnTouchListener(touch)
        // Between the buttons the controls pass touches on to the picture.
        controls.setOnTouchListener(touch)
    }

    /** Ten seconds back or on, with a word of it at that side. */
    private fun jump(by: Long) {
        val duration = duration()
        if (duration <= 0) return
        val to = (reading.positionAt(SystemClock.elapsedRealtime()) + by).coerceIn(0, duration)
        viewModel.seekTo(to)
        Haptics.tick(picture)
        skipped.setText(if (by < 0) R.string.video_back_ten else R.string.video_on_ten)
        skipped.animate().cancel()
        skipped.translationX = picture.width / 3f * (if (by < 0) -1 else 1)
        skipped.alpha = 1f
        skipped.animate().alpha(0f).setStartDelay(JumpDisc.IN_MS).setDuration(JumpDisc.OUT_MS).start()
        disc.show(if (by < 0) -1 else 1)
    }

    /** What plays and whether it has a picture. */
    private fun show(state: NowPlayingState, offer: VideoOffer) {
        this.state = state
        // Back after a while away the player is being found again: that is not an empty queue.
        val song = state.song ?: return if (client.snapshot.value.connected) finish() else Unit
        title.text = song.title
        artist.text = song.artist
        play.setImageResource(if (state.playing) OuiR.drawable.ic_oui_control_pause else OuiR.drawable.ic_oui_control_play)
        play.contentDescription = getString(if (state.playing) R.string.mini_player_pause else R.string.mini_player_play)
        val mine = offer.mediaId != null && song.key.startsWith(offer.mediaId + "\u0000")
        pictureLate = mine && offer.available && offer.mode == VideoMode.VIDEO && !offer.drawn
        showBusy()
        next.isEnabled = state.hasNext
        next.alpha = if (state.hasNext) 1f else DISABLED_ALPHA
        picture.keepScreenOn = state.playing
        floating.update(state.playing, state.hasNext, offer.aspect)
        if (mine && offer.available && offer.mode == VideoMode.VIDEO) {
            leaving?.cancel()
            leaving = null
            if (offer.aspect != aspect || requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                aspect = offer.aspect
                picture.fitPicture(aspect)
                requestedOrientation = if (aspect < 1f) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else if (leaving == null) {
            // The next song's picture takes a moment to be known; without one there is nothing to watch here.
            leaving = lifecycleScope.launch {
                delay(NO_PICTURE_MS)
                finish()
            }
        }
        updateSeek()
        stay()
    }

    /** Something is said to be waited for. */
    private val busy get() = spinner.isVisible || loading.isVisible
    private var busySince = 0L
    private val busyDue = Runnable(::showBusy)

    /** The song plays and its picture has not been drawn yet. */
    private var pictureLate = false

    /**
     * Waiting for more than a moment: a spinner in the play button's place, or words under it while the song plays and only its picture
     * is late. The controls stay up.
     */
    private fun showBusy() {
        controls.removeCallbacks(busyDue)
        val on = state.buffering || pictureLate
        val now = SystemClock.elapsedRealtime()
        busySince = if (!on) 0L else if (busySince == 0L) now else busySince
        val show = on && now - busySince >= BUSY_AFTER_MS
        if (on && !show) controls.postDelayed(busyDue, BUSY_AFTER_MS)
        val news = show && !busy
        spinner.isVisible = show && state.buffering
        loading.isVisible = show && pictureLate
        play.imageAlpha = if (spinner.isVisible) 0 else 255
        // After they show: the controls ask for them before they plan to go away.
        if (news) showControls(true)
    }

    private fun duration(): Long = state.durationMs.takeIf { it > 0 } ?: reading.durationMs

    private fun positionOf(progress: Int): Long = duration() * progress / SEEK_STEPS

    private val tick = Runnable { updateSeek() }

    private fun updateSeek() {
        controls.removeCallbacks(tick)
        val duration = duration()
        val position = viewModel.scrub.shown(reading.positionAt(SystemClock.elapsedRealtime()), state.song?.key)
        seek.isEnabled = duration > 0
        if (duration > 0) {
            if (!viewModel.scrub.dragging) seek.progress = (position * SEEK_STEPS / duration).toInt()
            seek.secondaryProgress = (maxOf(reading.bufferedMs, position).coerceAtMost(duration) * SEEK_STEPS / duration).toInt()
        }
        elapsed.text = PlayerTime.format(position)
        length.text = if (duration > 0) PlayerTime.end(this, position, duration, graph.settings[Keys.TIME_WHOLE_LENGTH]) else ""
        if (controlsShown && reading.playing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) controls.postDelayed(tick, TICK_MS)
    }

    private val hide = Runnable { showControls(false) }

    /** The controls go in a while from now, if the video plays; for whoever needs longer, as long as their phone is set to. */
    private fun stay() {
        controls.removeCallbacks(hide)
        if (!controlsShown || !state.playing || busy) return
        val manager = getSystemService(AccessibilityManager::class.java)
        if (manager?.isTouchExplorationEnabled == true) return
        val wait = if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            manager.getRecommendedTimeoutMillis(CONTROLS_MS, AccessibilityManager.FLAG_CONTENT_CONTROLS)
        } else {
            CONTROLS_MS
        }
        controls.postDelayed(hide, wait.toLong())
    }

    private fun showControls(on: Boolean) {
        if (on && isInPictureInPictureMode) return
        controlsShown = on
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (on) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
        controls.animate().cancel()
        if (on) controls.visibility = View.VISIBLE
        controls.animate().alpha(if (on) 1f else 0f).setDuration(CONTROLS_MOVE_MS).withEndAction { if (!controlsShown) controls.visibility = View.GONE }.start()
        // The title's bar comes from over the picture and the seek bar's from under it, and they go back there.
        for ((bar, way) in listOf(findViewById<View>(R.id.full_video_top) to -1, findViewById<View>(R.id.full_video_bottom) to 1)) {
            bar.animate().cancel()
            if (on && bar.translationY == 0f && controls.alpha == 0f) bar.translationY = (way * bar.height).toFloat()
            bar.animate().translationY(if (on) 0f else (way * bar.height).toFloat()).setDuration(CONTROLS_MOVE_MS).start()
        }
        if (on) updateSeek() else controls.removeCallbacks(tick)
        stay()
    }

    companion object {
        fun open(context: Context) = context.startActivity(Intent(context, FullVideoActivity::class.java))

        private val mutableAfloat = MutableStateFlow(false)

        /** The music video is in the floating window: the picture is there, and Now Playing shows the cover until it is closed. */
        val afloat: StateFlow<Boolean> = mutableAfloat.asStateFlow()

        private const val SEEK_STEPS = 1000
        private const val JUMP_MS = 10_000L
        private const val CONTROLS_MS = 3000
        private const val CONTROLS_MOVE_MS = 300L
        private const val BUSY_AFTER_MS = 400L
        private const val TICK_MS = 250L

        /** How long a song may go without a picture before the page closes. */
        private const val NO_PICTURE_MS = 5000L
        private const val DISABLED_ALPHA = 0.4f
    }
}
