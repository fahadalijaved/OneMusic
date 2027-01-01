package com.fahadali.onemusic.ui.search

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.RectF
import android.text.InputType
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.GlassPlate
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.standOver
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.player.BarTintDrawable
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.motion.Ease
import dev.oneuiproject.oneui.R as OuiR
import kotlin.math.roundToInt

/**
 * The search field as One UI 9.5 has it: a floating pill of glass at the bottom of the screen, under the mini player and in reach of a
 * thumb, going up with the keyboard. An arrow ends the search, a cross clears the words; with none there, a microphone takes them by
 * voice ([hasVoice]).
 *
 * It grows out of the round search button and goes back into that ([open]'s place), or rises from under the player's bar and goes back
 * down there. On its way out of the button and into it, it is the button: one glass with one shadow, which has the button's colour and glyph
 * ([buttonLook]) for as much as it has its shape. The button itself is not seen meanwhile, so nothing changes as the one takes the other's place.
 */
class SearchDock @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    interface Listener {
        fun onWords(words: String)
        fun onSubmit(words: String)

        /** The arrow. */
        fun onLeave()

        /** The microphone. */
        fun onVoice()
    }

    var listener: Listener? = null

    private val plate = GlassPlate(context)

    /** The round button's colour and glyph, on the glass while that is on its way between the two. */
    private val tint = BarTintDrawable()
    private val colour = View(context).apply { background = tint }
    private val glyph = ImageView(context)
    private val edge = EdgeLight(context)

    /** The shade of the finger that opened it, on its way out. */
    private val held = View(context).apply { background = ThemeColors.roundedRect(context, ThemeColors.attr(context, androidx.appcompat.R.attr.colorControlHighlight), PILL_DP) }

    /** The glass and what of the button lies on it: they move and give way as one. */
    private val body: List<View> = listOf(plate, colour, glyph, held)

    /** How the round button looks now; null: there is none. */
    var buttonLook: () -> SearchCircle.Look? = { null }

    private val input = EditText(context)
    private val row = LinearLayout(context)
    private val clear = button(OuiR.drawable.ic_oui_close, R.string.search_clear)
    private val voice = button(OuiR.drawable.ic_oui_voice, R.string.search_voice)

    /** The phone can listen: the microphone shows while there are no words. */
    var hasVoice = false
        set(value) {
            field = value
            showEnd()
        }

    /** Keeps the glass showing what is behind it now. */
    val glass: FloatingGlass

    /** The field is up. */
    var isOpen: Boolean = false
        private set

    init {
        clipChildren = false
        plate.standOver()
        glyph.setImageResource(OuiR.drawable.ic_oui_search)
        glyph.scaleType = ImageView.ScaleType.CENTER
        for (over in listOf(colour, row, glyph, held)) over.translationZ = plate.elevation
        for (part in listOf(colour, glyph, held)) {
            part.isInvisible = true
            part.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(plate, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(colour, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val back = button(OuiR.drawable.ic_oui_back, R.string.search_leave)
        back.setOnClickListener { listener?.onLeave() }
        clear.setOnClickListener {
            input.setText("")
            keyboard(true)
        }
        voice.setOnClickListener { listener?.onVoice() }
        showEnd()
        input.apply {
            background = null
            setPadding(0, 0, 0, 0)
            TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_SearchField)
            setHintTextColor(ThemeColors.textSecondary(context))
            setHint(R.string.search_hint)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            // Its words are the search page's, which are kept with it.
            isSaveEnabled = false
            doAfterTextChanged { words ->
                showEnd()
                listener?.onWords(words?.toString().orEmpty())
            }
            setOnEditorActionListener { _, _, _ ->
                listener?.onSubmit(text.toString())
                keyboard(false)
                true
            }
        }
        val size = resources.getDimensionPixelSize(R.dimen.touch_min)
        row.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val side = resources.getDimensionPixelSize(R.dimen.space_xs)
            setPaddingRelative(side, 0, side, 0)
            addView(back, LinearLayout.LayoutParams(size, size))
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(clear, LinearLayout.LayoutParams(size, size))
            addView(voice, LinearLayout.LayoutParams(size, size))
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(glyph, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(held, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        glass = FloatingGlass(this, GlassPlate.Together(listOf(plate)))
        isVisible = false
    }

    private fun button(icon: Int, name: Int) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(ThemeColors.textPrimary(context))
        scaleType = ImageView.ScaleType.CENTER
        background = ThemeColors.roundedRipple(context, BUTTON_RADIUS_DP)
        contentDescription = context.getString(name)
        Press.button(this)
    }

    /** The button at the field's end: the cross with words in it, else the microphone. */
    private fun showEnd() {
        clear.isVisible = input.text.isNotEmpty()
        voice.isVisible = hasVoice && input.text.isEmpty()
    }

    val words: String get() = input.text.toString()

    fun setWords(words: String) {
        if (words == this.words) return
        input.setText(words)
        input.setSelection(input.length())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Its glass's shadow reaches past it.
        (parent as? ViewGroup)?.clipChildren = false
    }

    /**
     * Shows the field with [words] and the keyboard, and rides up with that. [from] the round search button (its place on the screen) it
     * grows out of that, which [looks] so under the finger at this moment; without one it rises to its place, or with [animate] false simply
     * stands there.
     */
    fun open(words: String, from: Rect? = null, looks: SearchCircle.Look? = null, animate: Boolean = false) {
        animate().cancel()
        // Asked for again on its way back into the button: it turns round where it is.
        val turns = from != null && leaving && origin != null
        if (!turns) stopGrowing()
        rising.forEach { it.cancel() }
        rising.clear()
        isOpen = true
        leaving = false
        alpha = 1f
        translationY = 0f
        isVisible = true
        plate.show(1f)
        setWords(words)
        glass.settle()
        if (turns) {
            showWords(0)
            spread(1f)
        } else if (from != null) {
            row.alpha = 0f
            doOnNextLayout { grow(from, looks) }
        } else if (animate) {
            translationY = height.takeIf { it > 0 }?.toFloat() ?: ThemeColors.dp(context, RISE_DP)
            plate.alpha = 0f
            plate.translationZ = -plate.elevation
            row.alpha = 0f
            fade(1f, FADE_MS)
            rising += SpringAnimation(this, DynamicAnimation.TRANSLATION_Y, 0f).apply { spring = SpringForce(0f).setStiffness(SIDES_STIFFNESS).setDampingRatio(1f) }
            rising.forEach { it.start() }
        }
        // With no words yet there is something to type; a search opened again shows what it found.
        if (words.isEmpty()) keyboard(true)
    }

    private val rising = mutableListOf<SpringAnimation>()

    /**
     * The glass and the words each by itself: a shadow fades with the view that casts it, not with what that stands in. The glass comes up
     * and goes down as it fades, so that its shadow is not seen through it.
     */
    private fun fade(to: Float, ms: Long) {
        for (part in listOf(plate, row)) {
            part.animate().cancel()
            part.animate().alpha(to).setStartDelay(0).setDuration(ms).setInterpolator(Ease.EVEN).start()
        }
        plate.animate().translationZ(if (to > 0f) 0f else -plate.elevation)
    }

    // Growing out of the round button, and going back into it.

    /** The button's place in the field's own coordinates, while the field has grown out of it. */
    private var origin: RectF? = null

    /** How wide the plate is and how near its place, from the button (0) to the field (1). */
    private var wide = 1f
    private var near = 1f
    private val springs = mutableListOf<SpringAnimation>()
    private val glassOnly = Rect()

    /** Where the round button stands among the field's neighbours, while the field is on its way back into it. */
    val seat: RectF? get() = origin?.takeIf { leaving }?.let { RectF(it).apply { offset(x, y) } }

    private fun grow(from: Rect, look: SearchCircle.Look?) {
        val here = IntArray(2).also(::getLocationOnScreen)
        origin = RectF(from).apply { offset(-here[0].toFloat(), -here[1].toFloat()) }
        wide = 0f
        near = 0f
        val pressed = look?.scale ?: 1f
        for (part in body) {
            part.scaleX = pressed
            part.scaleY = pressed
        }
        if (look?.pressed == true) {
            held.isInvisible = false
            held.alpha = 1f
            held.animate().alpha(0f).setDuration(SHADE_OUT_MS).withEndAction { held.isInvisible = true }.start()
        }
        pose()
        showWords(WORDS_AFTER_MS)
        // Pressed in by the finger that opened it, and out again.
        spring(DynamicAnimation.SCALE_X, PRESSED, PRESS_STIFFNESS)
        spring(DynamicAnimation.SCALE_Y, PRESSED, PRESS_STIFFNESS)
        postDelayed(outAgain, PRESSED_MS)
        spread(1f)
    }

    private fun showWords(after: Long) {
        row.animate().cancel()
        row.animate().alpha(1f).setStartDelay(after).setDuration(WORDS_MS).setInterpolator(Ease.QUICK).start()
    }

    /** Takes the round button's looks as they are at this moment: a new song's colour may just be coming in. */
    private fun wear() {
        val look = buttonLook() ?: return
        tint.show(look.layer, animate = false)
        // The light along the edge goes over the colour too, as on the button.
        val light = if (look.layer == 0) null else edge
        if (colour.foreground !== light) colour.foreground = light
        if (glyph.imageTintList !== look.icons) glyph.imageTintList = look.icons
    }

    private val outAgain = Runnable {
        spring(DynamicAnimation.SCALE_X, 1f, OUT_STIFFNESS)
        spring(DynamicAnimation.SCALE_Y, 1f, OUT_STIFFNESS)
    }

    /** The plate goes to the field's bounds (1) or to the button's (0); [then] once it is there. */
    private fun spread(to: Float, then: () -> Unit = {}) {
        springs.forEach { it.cancel() }
        springs.clear()
        var left = 2
        fun run(from: Float, stiffness: Float, damping: Float, set: (Float) -> Unit) = SpringAnimation(FloatValueHolder(from)).apply {
            spring = SpringForce(to).setStiffness(stiffness).setDampingRatio(damping)
            minimumVisibleChange = SMALLEST
            addUpdateListener { _, value, _ ->
                // Never smaller than the button.
                set(if (to == 0f) value.coerceAtLeast(0f) else value)
                pose()
            }
            addEndListener { _, cancelled, _, _ -> if (!cancelled && --left == 0) then() }
            springs += this
            start()
        }
        run(wide, WIDTH_STIFFNESS, WIDTH_DAMPING) { wide = it }
        run(near, SIDES_STIFFNESS, 1f) { near = it }
    }

    private fun stopGrowing() {
        removeCallbacks(outAgain)
        springs.forEach { it.cancel() }
        springs.clear()
        row.animate().cancel()
        row.alpha = 1f
        plate.animate().cancel()
        plate.translationZ = 0f
        held.animate().cancel()
        for (part in body) {
            part.scaleX = 1f
            part.scaleY = 1f
        }
        held.isInvisible = true
        colour.isInvisible = true
        glyph.isInvisible = true
        origin = null
        row.clipBounds = null
        wide = 1f
        near = 1f
        if (isLaidOut) plate.layout(0, 0, width, height)
    }

    private fun pose() {
        val from = origin ?: return
        val w = from.width() + (width - from.width()) * wide
        fun between(a: Float, b: Float) = a + (b - a) * near
        // It holds on to the side the button stands at.
        val atEnd = from.centerX() > width / 2f
        val l = if (atEnd) between(from.right, width.toFloat()) - w else between(from.left, 0f)
        plate.layout(l.roundToInt(), between(from.top, 0f).roundToInt(), (l + w).roundToInt(), between(from.bottom, height.toFloat()).roundToInt())
        wear()
        for (part in listOf(colour, held)) part.layout(plate.left, plate.top, plate.right, plate.bottom)
        val size = from.width().roundToInt()
        val glyphLeft = if (atEnd) plate.right - size else plate.left
        glyph.layout(glyphLeft, plate.top, glyphLeft + size, plate.bottom)
        // As much of the button's colour as there is of its shape; its glyph only near it, where the field's words are not.
        colour.alpha = (1f - wide).coerceIn(0f, 1f)
        glyph.alpha = (1f - wide / GLYPH_FROM).coerceIn(0f, 1f)
        colour.isInvisible = colour.alpha == 0f
        glyph.isInvisible = glyph.alpha == 0f
        // The words end where the glass does.
        glassOnly.set(plate.left, 0, plate.right, height)
        row.clipBounds = glassOnly
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        pose()
    }

    /** The words are searched for: the keyboard goes, the field stays. */
    fun rest() {
        keyboard(false)
        input.clearFocus()
    }

    /** On its way out; [onGone] is told once it is. */
    var leaving: Boolean = false
        private set
    var onGone: (() -> Unit)? = null

    fun close() {
        // Closed from here on, whatever is still on its way out: the player's bar goes back down at once.
        isOpen = false
        keyboard(false)
        input.clearFocus()
        animate().cancel()
        if (!isShown || !ValueAnimator.areAnimatorsEnabled()) {
            gone()
        } else {
            leaving = true
            if (origin != null) {
                // Back into the round button it came from.
                row.animate().cancel()
                row.animate().alpha(0f).setStartDelay(0).setDuration(WORDS_OUT_MS).start()
                spread(0f, ::gone)
            } else {
                // Down again under the player's bar, where it came from.
                rising.forEach { it.cancel() }
                fade(0f, LEAVE_MS)
                animate().translationY(ThemeColors.dp(context, RISE_DP)).setDuration(LEAVE_MS).setInterpolator(Ease.EVEN).withEndAction(::gone).start()
            }
        }
        input.setText("")
    }

    private fun gone() {
        leaving = false
        plate.show(0f)
        isVisible = false
        alpha = 1f
        translationY = 0f
        stopGrowing()
        onGone?.invoke()
    }

    private fun keyboard(up: Boolean) {
        val manager = context.getSystemService(InputMethodManager::class.java) ?: return
        if (up) {
            input.requestFocus()
            post { if (isOpen) manager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
        } else {
            manager.hideSoftInputFromWindow(windowToken, 0)
        }
    }

    private fun spring(property: DynamicAnimation.ViewProperty, to: Float, stiffness: Float) {
        for (part in body) {
            SpringAnimation(part, property, to).apply { spring = SpringForce(to).setStiffness(stiffness).setDampingRatio(1f) }.start()
        }
    }

    /** Keep the standard field width even when the compact Now bar is above it. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec)
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) room else MiniPlayerView.widthIn(room, resources)
        super.onMeasure(if (width < room) MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY) else widthMeasureSpec, heightMeasureSpec)
    }

    companion object {
        private const val BUTTON_RADIUS_DP = 24f
        private const val PILL_DP = 999f

        /** One UI 9.5's round search button turning into its field: the width on one spring, the sides on another. */
        private const val WIDTH_STIFFNESS = 439f
        private const val WIDTH_DAMPING = 0.84f
        const val SIDES_STIFFNESS = 361f
        private const val SMALLEST = 0.002f

        /** Pressed in to this, and after so long out again. */
        private const val PRESSED = 0.88f
        private const val PRESSED_MS = 55L
        private const val PRESS_STIFFNESS = 1200f
        private const val OUT_STIFFNESS = 420f

        /** Its words come once it is under way, and go at once. */
        private const val WORDS_AFTER_MS = 150L
        private const val WORDS_MS = 150L
        private const val WORDS_OUT_MS = 100L

        /** The finger's shade on the button goes in this time. */
        private const val SHADE_OUT_MS = 150L
        private const val LEAVE_MS = 150L

        /** From under the player's bar, and down there again. */
        private const val RISE_DP = 52f
        private const val FADE_MS = 150L

        /** The button's glyph is there for this last part of the way to it. */
        private const val GLYPH_FROM = 0.35f
    }
}
