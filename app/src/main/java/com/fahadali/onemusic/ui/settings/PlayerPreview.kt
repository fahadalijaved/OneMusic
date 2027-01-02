package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.sound.SoundRuntime
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.motion.PlayPauseDrawable
import com.fahadali.onemusic.ui.player.now.CoverArea
import com.fahadali.onemusic.ui.player.now.Frost
import com.fahadali.onemusic.ui.player.now.FrostDrawable
import com.fahadali.onemusic.ui.player.now.InfoSong
import com.fahadali.onemusic.ui.player.now.OutputDevices
import com.fahadali.onemusic.ui.player.now.OutputIndicator
import com.fahadali.onemusic.ui.player.now.PlayerPageLayout
import com.fahadali.onemusic.ui.player.now.PlayerTime
import com.fahadali.onemusic.ui.player.now.SongInfoView
import com.fahadali.onemusic.ui.player.now.StatusLineView
import com.fahadali.onemusic.ui.player.now.StreamStatusText
import com.fahadali.onemusic.ui.player.now.VolumeBarView
import com.fahadali.onemusic.ui.player.now.WaveSeekBar
import com.fahadali.onemusic.ui.player.now.video.SongVideoSwitch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Runs only while the settings row is attached and its screen is visible. */
internal suspend fun Context.followPlayerOutput(show: (OutputIndicator) -> Unit) {
    val routes = OutputDevices(this, graph.runtime)
    try {
        routes.watch { show(routes.indicator(graph.cast.state.value)) }
        combine(graph.runtime.flow(SoundRuntime.OUTPUT), graph.cast.state) { _, cast ->
            routes.indicator(cast)
        }.collect { show(it) }
    } finally {
        routes.stop()
    }
}

/** A scaled copy of the player. No playback session, audio controls or network requests. */
class PlayerPreview(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val player = LayoutInflater.from(context).inflate(R.layout.view_now_playing, this, false)
    private val page = player.findViewById<PlayerPageLayout>(R.id.np_column)
    private val status = page.findViewById<StatusLineView>(R.id.np_status)
    private val frost = FrostDrawable()
    private val sample = StreamStatus(phase = StreamPhase.STREAMING, codecMime = "audio/opus", kbps = 160, aheadMs = 24000)
    private val text = StreamStatusText(context)
    private var observing: Job? = null

    init {
        addView(player)
        player.pivotX = 0f
        player.pivotY = 0f
        player.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 32f * resources.displayMetrics.density)
            }
        }
        player.clipToOutline = true
        // Its ground alone: the page's music note stands where the picture has its sun.
        val cover = requireNotNull(context.getDrawable(R.drawable.widget_preview_cover)).let { (it as? LayerDrawable)?.getDrawable(0) ?: it }
        page.findViewById<View>(R.id.np_art_box).background = cover
        val pixels = IntArray(64 * 64)
        cover.toBitmap(64, 64).getPixels(pixels, 0, 64, 0, 0, 64, 64)
        frost.show(Frost.fromCover(pixels, 64, 64, systemDark = true), animate = false)
        // The full cover melts into the page here as it does in the player.
        page.fullShare = 1f
        page.onPlaced = { page.findViewById<CoverArea>(R.id.np_art_area).melt(it.cover, it.melt, it.full) }
        player.background = frost
        page.findViewById<SongInfoView>(R.id.np_info).apply {
            show(InfoSong("preview", context.getString(R.string.player_preview_title), context.getString(R.string.player_preview_artist)))
            setColor(Color.WHITE)
        }
        page.findViewById<FrameLayout>(R.id.np_switch_slot).addView(
            SongVideoSwitch(context), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        page.findViewById<ImageView>(R.id.np_play_glyph).setImageDrawable(PlayPauseDrawable(context))
        val tint = ColorStateList.valueOf(Color.WHITE)
        for (view in page.descendants) when (view) {
            is ImageView -> view.imageTintList = tint
            is TextView -> view.setTextColor(Color.WHITE)
        }
        page.findViewById<TextView>(R.id.np_elapsed).text = PlayerTime.format(72000L)
        page.findViewById<TextView>(R.id.np_remaining).text = PlayerTime.format(216000L)
        page.findViewById<WaveSeekBar>(R.id.np_seek).apply {
            setColors(Color.WHITE, Color.WHITE)
            progress = max / 3
        }
        page.findViewById<VolumeBarView>(R.id.np_volume).apply {
            quietly = true
            setColors(Color.WHITE)
            setRange(0, 15)
            setStep(9)
        }
        status.color = Color.WHITE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val owner = findViewTreeLifecycleOwner() ?: return
        val settings = context.graph.settings
        observing = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    val button = page.findViewById<ImageView>(R.id.np_output)
                    context.followPlayerOutput { it.show(button) }
                }
                combine(Keys.playerOptions.map { settings.flow(it) } + settings.flow(Keys.PLAYER_ORDER) + settings.flow(Keys.PLAYER_SHORTCUTS)) { Unit }.collect {
                    page.applyControls(settings)
                    // The card player's play button is a white disc: its glyph is dark.
                    page.findViewById<ImageView>(R.id.np_play_glyph).imageTintList = ColorStateList.valueOf(if (page.card) Color.BLACK else Color.WHITE)
                    frost.livingEnabled = settings[Keys.MOVING_BACKGROUND]
                    frost.setLiving(true)
                    val line = text.line(sample, settings[Keys.PLAYER_FORMAT], settings[Keys.PLAYER_STREAM])
                    status.setText(line, 0, animate = false)
                    page.showStatus(settings[Keys.PLAYER_INFO] && line != null)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        observing?.cancel()
        frost.setLiving(false)
        super.onDetachedFromWindow()
    }

    override fun dispatchTouchEvent(ev: MotionEvent) = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val config = resources.configuration
        val density = resources.displayMetrics.density
        val width = (config.screenWidthDp * density).roundToInt().coerceAtLeast(1)
        val height = (config.screenHeightDp * density).roundToInt().coerceAtLeast(1)
        player.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        val scale = minOf((measuredWidth - paddingLeft - paddingRight).toFloat() / width, (measuredHeight - paddingTop - paddingBottom).toFloat() / height)
        player.scaleX = scale
        player.scaleY = scale
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val x = ((width - player.measuredWidth * player.scaleX) / 2).roundToInt()
        val y = ((height - player.measuredHeight * player.scaleY) / 2).roundToInt()
        player.layout(x, y, x + player.measuredWidth, y + player.measuredHeight)
    }
}
