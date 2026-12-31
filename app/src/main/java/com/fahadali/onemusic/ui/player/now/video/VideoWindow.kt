package com.fahadali.onemusic.ui.player.now.video

import android.app.Activity
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import android.view.View
import com.fahadali.onemusic.R
import com.fahadali.onemusic.widget.WidgetActionReceiver
import dev.oneuiproject.oneui.R as OuiR

/**
 * The music video in Android's floating window (picture-in-picture) with previous, play and next on it: from the full-screen page's
 * button, and by itself when that page is left for the home screen while the video plays.
 */
internal class VideoWindow(private val activity: Activity, private val picture: View) {

    /** The phone has it. It can still be turned off for OneMusic in Android's settings, and [enter] then says no. */
    val possible: Boolean get() = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private var playing = false
    private var aspect = WIDE_ASPECT
    private var hasNext = true

    /** What plays now: the window's shape and buttons follow, and leaving the page floats it only while it [playing]. */
    fun update(playing: Boolean, hasNext: Boolean, aspect: Float) {
        if (this.playing == playing && this.hasNext == hasNext && this.aspect == aspect && updated) return
        this.playing = playing
        this.hasNext = hasNext
        this.aspect = aspect
        updated = true
        if (possible) runCatching { activity.setPictureInPictureParams(params()) }
    }

    private var updated = false

    /** The picture was laid out: the window grows out of where it is now. */
    fun onLayout() {
        if (updated && possible && !activity.isInPictureInPictureMode) runCatching { activity.setPictureInPictureParams(params()) }
    }

    /** Into the window now; false when Android would not. */
    fun enter(): Boolean = possible && runCatching { activity.enterPictureInPictureMode(params()) }.getOrDefault(false)

    /** The page is left for the home screen or another app: before Android 12 the page has to ask for the window itself. */
    fun onLeaving() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && playing) enter()
    }

    private fun params(): PictureInPictureParams = PictureInPictureParams.Builder()
        .setAspectRatio(ratio(aspect))
        .setActions(actions())
        .apply {
            // The window grows out of the picture itself, not out of the black around it.
            shownRect()?.let(::setSourceRectHint)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setAutoEnterEnabled(playing)
                setSeamlessResizeEnabled(true)
            }
        }
        .build()

    private fun shownRect(): Rect? {
        val whole = Rect()
        if (!picture.getGlobalVisibleRect(whole) || whole.isEmpty) return null
        val width = minOf(whole.width().toFloat(), whole.height() * aspect)
        val height = width / aspect
        return Rect(
            (whole.exactCenterX() - width / 2).toInt(), (whole.exactCenterY() - height / 2).toInt(),
            (whole.exactCenterX() + width / 2).toInt(), (whole.exactCenterY() + height / 2).toInt(),
        )
    }

    private fun actions(): List<RemoteAction> = listOf(
        action(R.drawable.ic_control_skip_previous, R.string.mini_player_previous, WidgetActionReceiver.ACTION_PREVIOUS),
        action(
            if (playing) OuiR.drawable.ic_oui_control_pause else OuiR.drawable.ic_oui_control_play,
            if (playing) R.string.mini_player_pause else R.string.mini_player_play, WidgetActionReceiver.ACTION_PLAY_PAUSE,
        ),
        action(R.drawable.ic_control_skip_next, R.string.mini_player_next, WidgetActionReceiver.ACTION_NEXT).apply { isEnabled = hasNext },
    )

    private fun action(icon: Int, label: Int, action: String): RemoteAction = activity.getString(label).let { words ->
        RemoteAction(Icon.createWithResource(activity, icon), words, words, WidgetActionReceiver.pendingIntent(activity, action))
    }

    companion object {
        private const val WIDE_ASPECT = 16f / 9f

        /** Android takes a window between 1 : 2.39 and 2.39 : 1; a picture outside that gets the nearest. */
        internal fun ratio(aspect: Float): Rational {
            val held = aspect.takeIf { it.isFinite() && it > 0 } ?: WIDE_ASPECT
            return Rational((held.coerceIn(1 / WIDEST, WIDEST) * 10_000).toInt(), 10_000)
        }

        private const val WIDEST = 2.38f
    }
}
