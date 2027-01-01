package com.fahadali.onemusic.ui.listening

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.soundtrack.Mix
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.engine.soundtrack.Soundtrack
import com.fahadali.onemusic.ui.common.OneUiFont
import kotlin.math.PI
import kotlin.math.sin

/** What the cards of Music for today are of. [soundtrack] null: it opens the page of new albums. */
internal enum class SoundtrackCard(val soundtrack: Soundtrack?) {
    NEW_TO_YOU(Soundtrack.NEW_TO_YOU),
    LONG_MIX(Soundtrack.LONG_MIX),
    YOUR_ARTISTS(Soundtrack.YOUR_ARTISTS),
    NEW_ALBUMS(null),
    MOOD(Soundtrack.MOOD);

    @StringRes
    fun name(mood: Mood): Int = soundtrack?.let { nameOf(it, mood) } ?: R.string.soundtrack_new_albums

    /** What is in it, under its [name]. */
    @get:StringRes
    val about: Int
        get() = when (this) {
            NEW_TO_YOU -> R.string.soundtrack_about_new_to_you
            LONG_MIX -> R.string.soundtrack_about_long_mix
            YOUR_ARTISTS -> R.string.brief_day_your_artists
            NEW_ALBUMS -> R.string.soundtrack_new_albums
            MOOD -> R.string.brief_day_mood
        }

    companion object {
        /** What a mix is called. */
        @StringRes
        fun nameOf(soundtrack: Soundtrack, mood: Mood): Int = when (soundtrack) {
            Soundtrack.NEW_TO_YOU -> R.string.soundtrack_new_to_you
            Soundtrack.LONG_MIX -> R.string.soundtrack_long_mix
            Soundtrack.YOUR_ARTISTS -> R.string.soundtrack_your_artists
            Soundtrack.MOOD -> when (mood) {
                Mood.WAKE -> R.string.soundtrack_mood_wake
                Mood.FOCUS -> R.string.soundtrack_mood_focus
                Mood.RELAX -> R.string.soundtrack_mood_relax
                Mood.SLEEP -> R.string.soundtrack_mood_sleep
            }
        }

        /** What to say where a [mix] of [soundtrack] could not be had. */
        @StringRes
        fun sorry(soundtrack: Soundtrack, mix: Mix): Int = when {
            mix.missed -> R.string.soundtrack_failed
            soundtrack == Soundtrack.YOUR_ARTISTS -> R.string.soundtrack_nothing_new
            else -> R.string.soundtrack_too_early
        }

        /** What there is before anything was played. */
        val AT_FIRST = listOf(MOOD, NEW_ALBUMS)

        /** [cards] side by side in [shelf], all of them in its sight where [room] pixels are enough for that; [making] is the one that turns. */
        fun fill(shelf: LinearLayout, cards: List<SoundtrackCard>, mood: Mood, making: SoundtrackCard?, room: Int, tap: (SoundtrackCard) -> Unit) {
            shelf.removeAllViews()
            val ctx = shelf.context
            val gap = ctx.resources.getDimensionPixelSize(R.dimen.soundtrack_tile_gap)
            // Larger letters get a larger card, up to a point.
            val usual = (ctx.resources.getDimension(R.dimen.soundtrack_tile) * ctx.resources.configuration.fontScale.coerceIn(1f, 1.35f)).toInt()
            val share = (room - gap * (cards.size - 1)) / cards.size
            val side = if (share in (usual * LEAST).toInt()..(usual * MOST).toInt()) share else usual
            for (card in cards) {
                val view = LayoutInflater.from(ctx).inflate(R.layout.item_soundtrack_tile, shelf, false)
                val name = ctx.getString(card.name(mood))
                view.tag = card
                val art = SoundtrackArt(card, mood)
                view.findViewById<TextView>(R.id.soundtrack_name).run {
                    text = name
                    typeface = OneUiFont.of(OneUiFont.SEMI_BOLD)
                    addOnLayoutChangeListener { words, _, top, _, _, _, _, _, _ -> art.wordsFrom = top + words.paddingTop }
                }
                view.contentDescription = name
                view.background = RippleDrawable(ColorStateList.valueOf(RIPPLE), art, null)
                view.outlineProvider = Rounded
                view.clipToOutline = true
                ViewCompat.setAccessibilityDelegate(view, ButtonRole)
                turn(view, card == making)
                view.setOnClickListener { tap(card) }
                val does = ctx.getString(if (card.soundtrack == null) R.string.soundtrack_open else R.string.brief_play)
                ViewCompat.replaceAccessibilityAction(view, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, does, null)
                // In line with the title over them; a shelf's other cards bring this room with them.
                val edge = ctx.resources.getDimensionPixelSize(R.dimen.space_xs)
                shelf.addView(view, LinearLayout.LayoutParams(side, side).apply {
                    marginStart = if (shelf.childCount > 0) gap else edge
                    if (card == cards.last()) marginEnd = edge
                })
            }
        }

        /** The card being made has a ring that turns; TalkBack hears of it. */
        fun turn(view: View, making: Boolean) {
            view.findViewById<View>(R.id.soundtrack_making).isVisible = making
            ((view.background as RippleDrawable).getDrawable(0) as SoundtrackArt).quiet = making
            ViewCompat.setStateDescription(view, if (making) view.context.getString(R.string.soundtrack_making) else null)
        }

        /** Shows which of the cards in [list] is being made. */
        fun mark(list: ViewGroup, making: SoundtrackCard?) {
            for (card in entries) list.findViewWithTag<View>(card)?.let { turn(it, card == making) }
        }

        private const val RIPPLE = 0x33FFFFFF

        /** How much smaller or larger a card may be for all of them to be seen. */
        private const val LEAST = 0.9f
        private const val MOST = 1.25f
    }

    private object Rounded : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) =
            outline.setRoundRect(0, 0, view.width, view.height, view.resources.getDimension(R.dimen.soundtrack_tile_corner))
    }

    private object ButtonRole : AccessibilityDelegateCompat() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }
}

/**
 * A card's picture: two shades of its colour, the darker one where the white letters are, and a figure in lines of light over them. Everything
 * is measured in parts of the card's side.
 */
internal class SoundtrackArt(private val card: SoundtrackCard, private val mood: Mood) : Drawable() {
    private val ground = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fade = Paint()
    private val path = Path()

    /** Its figure is faint: something stands on it. */
    var quiet = false
        set(value) {
            if (field != value) invalidateSelf()
            field = value
        }

    /** Where the words begin, in pixels from the top: by then the figure has faded out, however many lines they take. */
    var wordsFrom = 0
        set(value) {
            if (field == value) return
            field = value
            fadeOut()
            invalidateSelf()
        }

    /** Drawn by [picture]: only what is whole in it, a little to the left of its place. */
    private var small = false

    private val shades: Pair<Int, Int> = when (card) {
        SoundtrackCard.NEW_TO_YOU -> 0xFF4C6FFF.toInt() to 0xFF2436A8.toInt()
        SoundtrackCard.LONG_MIX -> 0xFF9A5CF0.toInt() to 0xFF4B2199.toInt()
        SoundtrackCard.YOUR_ARTISTS -> 0xFFF0628A.toInt() to 0xFF97214F.toInt()
        SoundtrackCard.NEW_ALBUMS -> 0xFF19A79A.toInt() to 0xFF07584F.toInt()
        SoundtrackCard.MOOD -> when (mood) {
            Mood.WAKE -> 0xFFF2A03D.toInt() to 0xFF9C4410.toInt()
            Mood.FOCUS -> 0xFF3E9AD6.toInt() to 0xFF14507F.toInt()
            Mood.RELAX -> 0xFFEE7B5B.toInt() to 0xFF7E2F55.toInt()
            Mood.SLEEP -> 0xFF4A5AA8.toInt() to 0xFF161D4A.toInt()
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        ground.shader = LinearGradient(
            bounds.right.toFloat(), bounds.top.toFloat(), bounds.left + bounds.width() * 0.35f, bounds.bottom.toFloat(),
            intArrayOf(shades.first, shades.second, shades.second), floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP,
        )
        fadeOut()
    }

    private val fadeTop: Float get() = wordsFrom - bounds.height() * 0.22f

    private fun fadeOut() {
        fade.shader = LinearGradient(0f, fadeTop, 0f, wordsFrom.toFloat(), shades.second and 0xFFFFFF, shades.second, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipRect(bounds)
        canvas.drawRect(bounds, ground)
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        val side = bounds.width().toFloat()
        canvas.withTranslation(if (small) -ASIDE * side else 0f, 0f) {
            when (card) {
                SoundtrackCard.NEW_TO_YOU -> rings(this, side)
                SoundtrackCard.LONG_MIX -> waves(this, side)
                SoundtrackCard.YOUR_ARTISTS -> microphone(this, side)
                SoundtrackCard.NEW_ALBUMS -> records(this, side)
                SoundtrackCard.MOOD -> sky(this, side)
            }
        }
        // Nothing of it is behind the words.
        canvas.drawRect(0f, fadeTop.coerceAtLeast(0f), side, bounds.height().toFloat(), fade)
        canvas.restoreToCount(save)
    }

    /** While something turns on it the bright parts are gone: that is where it turns. */
    private fun light(alpha: Float) = ((if (!quiet) alpha else if (alpha > 0.9f) 0f else alpha * 0.3f) * 255).toInt()

    private fun stroke(side: Float, width: Float, alpha: Float) = line.apply {
        style = Paint.Style.STROKE
        strokeWidth = side * width
        this.alpha = light(alpha)
    }

    private fun fill(alpha: Float) = line.apply {
        style = Paint.Style.FILL
        this.alpha = light(alpha)
    }

    /** Something never heard before, spreading. */
    private fun rings(canvas: Canvas, side: Float) {
        canvas.drawCircle(side * 0.8f, side * 0.2f, side * 0.07f, fill(0.95f))
        val step = if (small) 0.055f else 0.115f
        for (i in 1..if (small) 2 else 6) canvas.drawCircle(side * 0.8f, side * 0.2f, side * (0.07f + i * step), stroke(side, 0.022f, 0.62f - i * 0.085f))
    }

    /** One line after another, on and on. */
    private fun waves(canvas: Canvas, side: Float) {
        for (i in 0..5) {
            path.rewind()
            for (step in 0..STEPS) {
                val x = step / STEPS.toFloat()
                val y = 0.1f + i * 0.085f + 0.05f * sin((x * 1.35f + i * 0.06f) * 2 * PI).toFloat()
                if (step == 0) path.moveTo(-0.02f * side, y * side) else path.lineTo((x * 1.04f - 0.02f) * side, y * side)
            }
            canvas.drawPath(path, stroke(side, 0.02f, 0.72f - i * 0.11f))
        }
    }

    /** What they sing into, and the sound of it. */
    private fun microphone(canvas: Canvas, side: Float) {
        val x = side * 0.73f
        val y = side * 0.2f
        canvas.withRotation(28f, x, y) {
            drawRoundRect(x - side * 0.07f, y - side * 0.135f, x + side * 0.07f, y + side * 0.085f, side * 0.07f, side * 0.07f, fill(0.95f))
            drawArc(x - side * 0.125f, y - side * 0.1f, x + side * 0.125f, y + side * 0.15f, 15f, 150f, false, stroke(side, 0.026f, 0.72f))
            drawLine(x, y + side * 0.15f, x, y + side * 0.235f, stroke(side, 0.026f, 0.72f))
        }
        if (!small) for (i in 0..2) {
            val r = side * (0.25f + i * 0.1f)
            canvas.drawArc(x - r, y - r, x + r, y + r, 150f, 60f, false, stroke(side, 0.022f, 0.5f - i * 0.13f))
        }
    }

    /** Records, one behind the other. */
    private fun records(canvas: Canvas, side: Float) {
        for ((at, alpha) in listOf(0.34f to 0.16f, 0.56f to 0.24f, 0.78f to 0.36f)) {
            canvas.drawCircle(side * at, side * 0.25f, side * 0.2f, fill(alpha))
        }
        canvas.drawCircle(side * 0.78f, side * 0.25f, side * 0.135f, stroke(side, 0.012f, 0.55f))
        canvas.drawCircle(side * 0.78f, side * 0.25f, side * 0.05f, fill(0.95f))
    }

    /** The sky of the hour: the sun up, over water or going down in it, or the moon. */
    private fun sky(canvas: Canvas, side: Float) {
        when (mood) {
            Mood.SLEEP -> {
                path.rewind()
                path.addCircle(side * 0.76f, side * 0.24f, side * 0.13f, Path.Direction.CW)
                val bite = Path().apply { addCircle(side * 0.7f, side * 0.19f, side * 0.115f, Path.Direction.CW) }
                path.op(bite, Path.Op.DIFFERENCE)
                canvas.drawPath(path, fill(0.95f))
                if (!small) for ((x, y, r) in STARS) canvas.drawCircle(side * x, side * y, side * r, fill(0.7f))
            }
            Mood.FOCUS -> {
                // What one looks at, between the corners of a viewfinder.
                val x = side * 0.72f
                val y = side * 0.27f
                canvas.drawCircle(x, y, side * 0.065f, fill(0.95f))
                // Where Play stands there is no corner.
                for (corner in 0..3) if (!small || corner != 2) canvas.withRotation(corner * 90f, x, y) {
                    path.rewind()
                    path.moveTo(x - side * 0.18f, y - side * 0.09f)
                    path.lineTo(x - side * 0.18f, y - side * 0.13f)
                    path.quadTo(x - side * 0.18f, y - side * 0.18f, x - side * 0.13f, y - side * 0.18f)
                    path.lineTo(x - side * 0.09f, y - side * 0.18f)
                    drawPath(path, stroke(side, 0.026f, 0.7f))
                }
            }
            else -> {
                val up = mood == Mood.WAKE
                val save = canvas.save()
                canvas.clipRect(0f, 0f, side, side * 0.4f)
                canvas.drawCircle(side * 0.7f, side * if (up) 0.34f else 0.4f, side * 0.17f, fill(0.95f))
                canvas.restoreToCount(save)
                for (i in 0..2) {
                    val wide = 0.5f - i * 0.12f
                    canvas.drawLine(side * (0.7f - wide / 2), side * (0.455f + i * 0.06f), side * (0.7f + wide / 2), side * (0.455f + i * 0.06f), stroke(side, 0.02f, 0.6f - i * 0.15f))
                }
            }
        }
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    companion object {
        /**
         * The card as a small picture of its own ([side] pixels, [corner] a part of that), without words: its figure in the middle, and Play on it;
         * [making]: room for a ring that turns.
         */
        fun picture(card: SoundtrackCard, mood: Mood, side: Int, corner: Float, making: Boolean): Bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { out ->
            val canvas = Canvas(out)
            canvas.clipPath(Path().apply { addRoundRect(0f, 0f, side.toFloat(), side.toFloat(), side * corner, side * corner, Path.Direction.CW) })
            val whole = (side / CUT).toInt()
            val art = SoundtrackArt(card, mood)
            art.wordsFrom = 2 * whole
            art.quiet = making
            // Clear of Play; the waves run from side to side.
            art.small = card != SoundtrackCard.LONG_MIX
            art.setBounds(0, 0, whole, whole)
            canvas.withTranslation(-CUT_FROM * whole, 0f) { art.draw(this) }
            if (making) return@also
            val at = side * 0.76f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawCircle(at, at, side * 0.18f, paint)
            val mark = side * 0.08f
            paint.color = art.shades.second
            canvas.drawPath(Path().apply { moveTo(at - mark * 0.72f, at - mark); lineTo(at + mark * 1.05f, at); lineTo(at - mark * 0.72f, at + mark); close() }, paint)
        }

        /** The part of a card its figure is in: from here on, so much of it. */
        private const val CUT_FROM = 0.4f
        private const val CUT = 0.6f
        private const val ASIDE = 0.1f
        private const val STEPS = 48
        private val STARS = listOf(Triple(0.2f, 0.16f, 0.012f), Triple(0.38f, 0.3f, 0.016f), Triple(0.5f, 0.12f, 0.01f), Triple(0.28f, 0.42f, 0.01f), Triple(0.9f, 0.45f, 0.012f))
    }
}
