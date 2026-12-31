package com.fahadali.onemusic.ui.player.now.video

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.BusySpinner
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.motion.Ease

/**
 * The music video's picture in Now Playing's cover box.
 *
 * A [TextureView] on a black screen is laid over the cover, inside the same rounded box, and the box's outline is narrowed from
 * the square to the picture's shape (16:9 for most videos): the cover morphs into the video and back. The box keeps its size and
 * place, so nothing else on the page moves; the rest of the square is the page itself. Until the player has drawn the first frame
 * ([show]'s drawn) the cover shows cropped to the picture's shape, dimmed, with a spinner on it.
 *
 * [openness] (0..1) is how far the page is open: as the sheet folds back into the mini player the box becomes the square cover
 * again, so the mini player stays the song's. (The sheet redraws the box's outline every frame it moves, through its corner
 * radius, so this is read without a hook of its own.)
 */
class VideoStage(
    private val box: ViewGroup,
    private val openness: () -> Float,
    onFullScreen: () -> Unit = {},
) {
    /** Where the player draws the picture; handed to the playback connection while Video is on screen. */
    val texture = TextureView(box.context)

    private val screen = FrameLayout(box.context).apply {
        setBackgroundColor(Color.BLACK)
        alpha = 0f
        visibility = View.GONE
        texture.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Over the cover while the picture is on its way ([wait]). The page's status line says it in words. */
    private val veil = FrameLayout(box.context).apply {
        setBackgroundColor(context.getColor(R.color.video_veil))
        alpha = 0f
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val size = resources.getDimensionPixelSize(R.dimen.spinner_size)
        addView(BusySpinner(context).apply { isIndeterminate = true; tint(Color.WHITE) }, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
    }

    /** Opens the picture over the whole screen; at its lower end corner. */
    private val full = ImageButton(box.context).apply {
        setImageResource(R.drawable.ic_full_screen)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        scaleType = ImageView.ScaleType.CENTER
        // A dark disc under the glyph, so it is seen on a bright picture.
        background = InsetDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(DISC) }, ThemeColors.dp(context, DISC_INSET_DP).toInt())
        foreground = ThemeColors.roundedRipple(context, FULL_DP / 2)
        contentDescription = context.getString(R.string.video_full_screen)
        setOnClickListener { onFullScreen() }
    }

    /** The box's own outline, narrowed by [morph]. */
    private val boxOutline: ViewOutlineProvider? = box.outlineProvider
    private var morph = 0f
    private var aspect = DEFAULT_ASPECT
    private var morphAnimator: ValueAnimator? = null
    private var fadeAnimator: ValueAnimator? = null
    private var on = false
    private var framed = false

    /** What the picture was last drawn on. The view gets another one when it has been off the screen, with nothing on it. */
    private var framedOn: SurfaceTexture? = null

    /** The shape on its way to [aspect]. */
    private var shape = DEFAULT_ASPECT
    private var shapeAnimator: ValueAnimator? = null

    private var waits = false
    private var shade = 0f
    private var shadeAnimator: ValueAnimator? = null
    private val r = Rect()

    init {
        box.addView(screen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val size = ThemeColors.dp(box.context, FULL_DP).toInt()
        val edge = ThemeColors.dp(box.context, EDGE_DP).toInt()
        screen.addView(full, FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END).apply { setMargins(edge, edge, edge, edge) })
        box.addView(veil, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        box.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                boxOutline?.getOutline(view, outline) ?: outline.setRect(0, 0, view.width, view.height)
                val f = morph * openness().coerceIn(0f, 1f)
                if (f <= 0f || !outline.getRect(r) || r.width() <= 0) return
                val tall = (r.width() / shape.coerceAtLeast(1f)).coerceAtMost(r.height().toFloat())
                val inset = ((r.height() - tall) / 2f * f).toInt()
                outline.setRoundRect(r.left, r.top + inset, r.right, r.bottom - inset, outline.radius)
            }
        }
        texture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
    }

    /** Whether the picture side is showing (the box morphed, the screen laid over the cover). */
    val showing: Boolean get() = on

    /**
     * Video ([video]) or the cover, for a picture [aspect] wide over tall; [drawn]: a frame of it is there to see. With [animate] the
     * box morphs over a third of a second; else it is there at once.
     */
    fun show(video: Boolean, drawn: Boolean, aspect: Float, animate: Boolean) {
        val known = aspect.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_ASPECT
        if (known != this.aspect) {
            this.aspect = known
            fit()
            shapeTo(known, animate && on)
        }
        if (video != on) {
            on = video
            if (video) {
                framed = false
                screen.visibility = View.VISIBLE
                screen.alpha = 0f
            } else {
                fade(0f, animate)
            }
            morphTo(if (video) 1f else 0f, animate)
            fadeOutline(video, animate)
        }
        if (video && drawn != framed) {
            framed = drawn
            if (drawn) {
                framedOn = texture.surfaceTexture
                fade(1f)
            } else if (!holdsFrame) {
                hide()
            }
        }
        // Not there yet, there is nothing to open.
        full.visibility = if (framed || screen.alpha > 0f) View.VISIBLE else View.INVISIBLE
    }

    /** The last frame is still on the view, though the player draws elsewhere or nowhere for now. */
    val holdsFrame: Boolean get() = framedOn != null && texture.surfaceTexture === framedOn && screen.alpha > 0f

    /** A new track: its first frame is waited for again, over the cover. */
    fun newTrack() {
        framed = false
        framedOn = null
        hide()
    }

    /** Off the cover at once: what the view held last is another picture's, or nothing. */
    private fun hide() {
        fadeAnimator?.cancel()
        screen.alpha = 0f
    }

    /** The spinner on the dimmed cover (or on the picture that has stopped coming), or not. */
    fun wait(now: Boolean, animate: Boolean) {
        if (now == waits) return
        waits = now
        shadeAnimator?.cancel()
        if (!animate || !veil.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            shade = if (now) 1f else 0f
            posed()
            return
        }
        shadeAnimator = ValueAnimator.ofFloat(shade, if (now) 1f else 0f).apply {
            duration = OUT_MS
            interpolator = Ease.SOFT
            addUpdateListener {
                shade = it.animatedValue as Float
                posed()
            }
            start()
        }
    }

    /** The page moved: on its way to the mini player, whose cover is never dimmed, the box loses its veil in the first half. */
    fun posed() {
        val alpha = shade * (openness() * 2f - 1f).coerceIn(0f, 1f)
        if (alpha == veil.alpha && (alpha > 0f) == (veil.visibility == View.VISIBLE)) return
        veil.alpha = alpha
        veil.visibility = if (alpha > 0f) View.VISIBLE else View.GONE
    }

    private fun shapeTo(target: Float, animate: Boolean) {
        shapeAnimator?.cancel()
        if (!animate || !box.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            shape = target
            box.invalidateOutline()
            return
        }
        shapeAnimator = ValueAnimator.ofFloat(shape, target).apply {
            duration = MORPH_MS
            interpolator = Ease.SOFT
            addUpdateListener {
                shape = it.animatedValue as Float
                box.invalidateOutline()
            }
            start()
        }
    }

    private fun morphTo(target: Float, animate: Boolean) {
        morphAnimator?.cancel()
        if (!animate || !box.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            morph = target
            box.invalidateOutline()
            return
        }
        morphAnimator = ValueAnimator.ofFloat(morph, target).apply {
            duration = MORPH_MS
            interpolator = Ease.SOFT
            addUpdateListener {
                morph = it.animatedValue as Float
                box.invalidateOutline()
            }
            start()
        }
    }

    private fun fade(target: Float, animate: Boolean = true) {
        fadeAnimator?.cancel()
        if (!animate || !screen.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            screen.alpha = target
            if (target == 0f) screen.visibility = View.GONE
            return
        }
        fadeAnimator = ValueAnimator.ofFloat(screen.alpha, target).apply {
            duration = if (target > screen.alpha) IN_MS else OUT_MS
            interpolator = Ease.SOFT
            addUpdateListener { screen.alpha = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (target == 0f && !on) screen.visibility = View.GONE
                }
            })
            start()
        }
    }

    /** The cover box's hairline edge is the square's: it fades out while the box is the picture. */
    private fun fadeOutline(video: Boolean, animate: Boolean) {
        val edge = box.foreground?.mutate() ?: return
        val target = if (video) 0 else 255
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            edge.alpha = target
            return
        }
        ValueAnimator.ofInt(edge.alpha, target).apply {
            duration = MORPH_MS
            interpolator = Ease.SOFT
            addUpdateListener { edge.alpha = it.animatedValue as Int }
            start()
        }
    }

    private fun fit() {
        texture.fitPicture(aspect)
        // The button stays on the picture, not under it.
        val under = ((texture.height - texture.width / aspect.coerceAtLeast(1f)) / 2f).coerceAtLeast(0f)
        full.translationY = -under
    }

    fun release() {
        morphAnimator?.cancel()
        fadeAnimator?.cancel()
        shapeAnimator?.cancel()
        shadeAnimator?.cancel()
    }

    companion object {
        const val DEFAULT_ASPECT = 16f / 9f
        const val MORPH_MS = 300L
        const val IN_MS = 400L
        const val OUT_MS = 250L
        private const val FULL_DP = 48f
        private const val EDGE_DP = 4f
        private const val DISC_INSET_DP = 6f
        private const val DISC = 0x66000000
    }
}

/** The picture, [aspect] wide over tall, as large as the view lets it be whole, centred. */
internal fun TextureView.fitPicture(aspect: Float) {
    val w = width.toFloat()
    val h = height.toFloat()
    if (w <= 0f || h <= 0f) return
    val m = Matrix()
    if (aspect >= w / h) {
        m.setScale(1f, (w / aspect) / h, w / 2f, h / 2f)
    } else {
        m.setScale((h * aspect) / w, 1f, w / 2f, h / 2f)
    }
    setTransform(m)
}
