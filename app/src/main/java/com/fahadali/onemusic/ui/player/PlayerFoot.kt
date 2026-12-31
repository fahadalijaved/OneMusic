package com.fahadali.onemusic.ui.player

import android.content.res.Configuration
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.PageFrameLayout
import com.fahadali.onemusic.ui.detail.FloatingPageBar
import com.fahadali.onemusic.ui.player.now.NowPlayingPanel
import com.fahadali.onemusic.ui.player.now.NowPlayingViewModel
import com.google.android.material.oneui.floatingactioncontainer.FloatingBottomLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.launch

/**
 * The foot of a screen of its own (the queue): its own mini player floating above the gesture bar and bound to the same playback as the main
 * screen's, Now Playing growing out of it over the page in this window (kept open through a fold or a restart of the screen: [save]), and
 * the room the list leaves at its bottom for both ([onBottomRoom]).
 *
 * A tap on the mini player or a pull up opens Now Playing. Back closes that first. [bar] is the page's, whose glass is left alone meanwhile.
 */
class PlayerFoot(
    private val activity: AppCompatActivity,
    private val frame: ToolbarLayout,
    private val bar: () -> FloatingPageBar?,
    private val onBottomRoom: (Int) -> Unit,
) {
    private val player: MiniPlayerViewModel by activity.viewModels { MiniPlayerViewModel.Factory }
    private val nowPlaying: NowPlayingViewModel by activity.viewModels { NowPlayingViewModel.Factory }
    private val floating: FloatingBottomLayout = activity.findViewById(R.id.floating_bottom)
    val miniPlayer: MiniPlayerView = activity.findViewById(R.id.mini_player)

    /** Keeps the floating pill's blur showing the page under it as the page moves or changes. */
    internal val glass = FloatingGlass.attach(floating).follow(frame.appBarLayout)
    private lateinit var panel: NowPlayingPanel
    private var navRoom = 0

    /** Sets up the floating mini player and Now Playing; [saved] is the screen's saved state (Now Playing was open). */
    fun setUp(saved: Bundle?) {
        setUpFloating()
        activity.graph.playbackClient.bind(activity)
        setUpMiniPlayer(saved?.getBoolean(KEY_PLAYER_OPEN) == true)
    }

    /** The full player is open over the page, or on its way there. */
    val playerOpen: Boolean get() = ::panel.isInitialized && panel.isOpen

    fun save(out: Bundle) {
        if (::panel.isInitialized) out.putBoolean(KEY_PLAYER_OPEN, panel.isOpen)
    }

    /** The mini player (or the selection actions) floats over the page's bottom, above the gesture bar, as on the main screen. */
    private fun setUpFloating() {
        val gap = activity.resources.getDimensionPixelSize(R.dimen.floating_bar_gap)
        var gestureBar = 0
        fun place() {
            navRoom = (gestureBar - frame.paddingBottom).coerceAtLeast(0)
            floating.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = navRoom }
            floating.setWindowBottomInset(navRoom + gap)
            updateBottomRoom()
        }
        // As on the main screen: the gesture bar's room goes as the keyboard takes it, not all at once when it is up.
        (frame as? PageFrameLayout)?.onKeyboardRoom = { if ((gestureBar - frame.paddingBottom).coerceAtLeast(0) != navRoom) place() }
        ViewCompat.setOnApplyWindowInsetsListener(floating) { _, insets ->
            gestureBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            place()
            insets
        }
        floating.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) updateBottomRoom()
        }
        updateBottomRoom()
        // Back on the page (from another screen or app).
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = glass.wake()
            override fun onResume(owner: LifecycleOwner) = glass.wake()
        })
    }

    /** The room the list leaves at its bottom: the gesture bar, a gap and the floating bar (when it shows). */
    fun updateBottomRoom() {
        val res = activity.resources
        val end = res.getDimensionPixelSize(R.dimen.space_l)
        val bar = if (!floating.isVisible) 0 else floating.height.takeIf { it > 0 } ?: res.getDimensionPixelSize(R.dimen.floating_height_guess)
        onBottomRoom(navRoom + end + bar)
    }

    private fun setUpMiniPlayer(open: Boolean) {
        miniPlayer.listener = object : MiniPlayerView.Listener {
            override fun onPlayPause() = player.playPause()
            override fun onNext() = player.next()
            override fun onPrevious() = player.previous()
            override fun onPlayIdle() = Unit
            override fun onOpen() {
                if (!miniPlayer.state.idle) panel.expand()
            }

            // The queue itself is what lies over it.
            override fun onQueue() = Unit
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { player.state.collect(miniPlayer::bind) }
                launch { player.position.collect(miniPlayer::setPosition) }
            }
        }
        panel = NowPlayingPanel(activity, activity.findViewById<FrameLayout>(android.R.id.content), frame, miniPlayer, nowPlaying, mainLightBars = ::lightBars)
        // As on the main screen: the song's colour lies over the glass, and under the sheet the glass is left alone.
        miniPlayer.glass = glass.blurred
        glass.onBlur = { miniPlayer.glass = it }
        BarColour.follow(activity, panel, miniPlayer)
        panel.onCover = {
            glass.cover(it)
            bar()?.glass?.cover(it)
        }
        panel.restore(open)
        panel.onFolded = ::settleGlass
    }

    private fun settleGlass() {
        glass.settle()
        bar()?.glass?.settle()
    }

    private fun lightBars(): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES

    private companion object {
        /** Saved state: Now Playing was open over the page. */
        const val KEY_PLAYER_OPEN = "detail:playerOpen"
    }
}
