package com.fahadali.onemusic.ui.player.now.video

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.spotify.PlayerSources
import com.fahadali.onemusic.engine.playback.video.VideoMode
import com.fahadali.onemusic.engine.playback.video.VideoOffer
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.player.now.NowPlayingPage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Now Playing's Song / Video switch and the music video's picture, kept apart from the page itself: the page calls the few hooks
 * marked "Song / Video" and owns nothing of this.
 *
 *  - **The switch** ([SongVideoSwitch]) stands in the middle of the bar over the page, for a track that has a picture (the service's
 *    [VideoOffer]). Without one nothing does.
 *  - **The picture** ([VideoStage]) takes the cover's place on Video: the player is given the stage's surface only while the page
 *    is open and the app on screen, so closing the page, going to the background or locking the phone leaves the music playing as
 *    audio, and coming back brings the picture back.
 *
 * The mini player is untouched: it always shows the song's cover.
 */
class NowPlayingVideo(
    private val activity: AppCompatActivity,
    root: View,
    artBox: ViewGroup,
    openness: () -> Float,
) {
    private val client get() = activity.graph.playbackClient
    private val stage = VideoStage(artBox, openness) { FullVideoActivity.open(activity) }
    private val switch = SongVideoSwitch(activity).apply {
        onChoose = { video -> choose(video) }
        visibility = View.GONE
    }

    private var offer = VideoOffer.NONE
    private var currentId: String? = null
    private var shown = false

    /** Hears whether the music video shows in the cover's place (lyrics give way to it). */
    var onVideoShown: ((Boolean) -> Unit)? = null

    /** Hears that the picture is not there (late), and once that has lasted a moment, that the page says so (told). */
    var onVideoWaits: ((late: Boolean, told: Boolean) -> Unit)? = null
    private var late = false
    private var told = false
    private var telling: Job? = null

    /** The side the listener just tapped, shown until the service's answer for it comes. */
    private var pending: Boolean? = null

    /** The song whose picture was asked for ahead of the tap. */
    private var preparedId: String? = null
    private var preparing: Job? = null

    init {
        // Back in front after the full-screen page: the picture is this page's again.
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) = attach()
        })
        root.findViewById<FrameLayout>(R.id.np_switch_slot)
            .addView(switch, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(client.videoOffer, client.snapshot, FullVideoActivity.afloat, PlayerSources.spotify) { offer, snapshot, afloat, spotify ->
                    if (spotify == null) Triple(offer, snapshot.current?.videoId, afloat)
                    else Triple(VideoOffer.NONE, null, afloat)
                }
                    .distinctUntilChanged()
                    .collectLatest { (offer, id) ->
                        // A song giving way to its video: the new row is heard of a moment before the offer for it. The box keeps still.
                        if (stage.showing && offer.mediaId != id) delay(OFFER_LATE_MS)
                        render(offer, id)
                    }
            }
        }
    }

    /** Song / Video hook: the page's colours changed. */
    fun applyColors(c: NowPlayingPage.PageColors) {
        switch.setColors(c.glass, c.glassStroke, c.title, c.secondary, c.dark)
    }

    /** Song / Video hook: the page came on screen. */
    fun onShown() {
        shown = true
        attach()
        prepare()
        await(stage.showing && !offer.drawn, animate = true)
    }

    /** Song / Video hook: the page left the screen (folded into the mini player, or the app stopped). */
    fun onHidden() {
        shown = false
        attach()
        prepare()
        await(false, animate = false)
    }

    /** Song / Video hook: the page moved between the mini player and all the way up. */
    fun onPosed() = stage.posed()

    /** Song / Video hook: the page is gone. */
    fun release() {
        shown = false
        client.dropVideoView(stage.texture)
        stage.release()
    }

    private fun choose(video: Boolean) {
        pending = video
        render(offer, currentId)
        activity.lifecycleScope.launch { client.setVideoMode(video) }
    }

    private fun render(offer: VideoOffer, id: String?) {
        val newTrack = id != currentId
        if (newTrack) {
            pending = null
            stage.newTrack()
        }
        currentId = id
        val mine = if (offer.mediaId != null && offer.mediaId == id) offer else VideoOffer.NONE
        val news = mine != this.offer
        val failed = mine.failed && !this.offer.failed
        if (pending != null && news && (mine.failed || mine.mode == (if (pending == true) VideoMode.VIDEO else VideoMode.SONG))) pending = null
        this.offer = mine
        val video = pending ?: (mine.mode == VideoMode.VIDEO)
        // In the floating window the picture is there: here the cover shows.
        val here = mine.available && video && !FullVideoActivity.afloat.value
        // The next song's cover takes the picture's place at once, in a box that opens up to it.
        val animate = shown && (!newTrack || !here)
        switch.set(video, animate)
        switch.visibility = if (mine.available) View.VISIBLE else View.GONE
        stage.show(here, mine.drawn, mine.aspect, animate)
        onVideoShown?.invoke(here)
        await(shown && here && !mine.drawn, animate)
        attach()
        prepare()
        if (failed && shown) activity.snack(R.string.now_playing_video_failed)
    }

    /**
     * The picture is waited for ([now]) or not. It is said after a moment, by the spinner and the status line together, so a picture
     * that is there almost at once comes without either; later still while the last frame stands (back from the full-screen page).
     */
    private fun await(now: Boolean, animate: Boolean) {
        if (now == late) return
        late = now
        telling?.cancel()
        telling = null
        onVideoWaits?.invoke(late, told)
        if (!now) return tell(false, animate)
        telling = activity.lifecycleScope.launch {
            delay(if (stage.holdsFrame) FRAME_STANDS_MS else TELL_AFTER_MS)
            tell(true, animate = true)
        }
    }

    private fun tell(now: Boolean, animate: Boolean) {
        stage.wait(now, animate)
        if (now == told) return
        told = now
        onVideoWaits?.invoke(late, told)
    }

    /**
     * The page has been open on this song's Song side for a moment: its video is looked up already, so that a tap on Video does not
     * have to wait for that part. Once for each song, and not for the ones swiped past.
     */
    private fun prepare() {
        val id = offer.mediaId.takeIf { shown && offer.available && offer.mode == VideoMode.SONG && !offer.failed && pending != true }
        if (id == preparedId && id != null) return
        preparing?.cancel()
        preparedId = null
        if (id == null) return
        preparedId = id
        preparing = activity.lifecycleScope.launch {
            delay(PREPARE_AFTER_MS)
            client.prepareVideo()
        }
    }

    /** The surface goes to the player only while the picture is wanted and can be seen. */
    private fun attach() {
        // Asked here too: this page comes back before [render] has heard that the picture floats.
        val wanted = shown && stage.showing && !FullVideoActivity.afloat.value
        // The full-screen page may have taken the picture by the time this one is gone.
        val front = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (!wanted) {
            client.dropVideoView(stage.texture)
        } else if (front || client.showsNowhere) {
            client.setVideoView(stage.texture)
        }
    }

    private companion object {
        /** How long the page waits for a new row's offer before it takes it for a song without a video. */
        const val OFFER_LATE_MS = 400L
        const val PREPARE_AFTER_MS = 1_500L
        const val TELL_AFTER_MS = 250L
        const val FRAME_STANDS_MS = 600L
    }
}
