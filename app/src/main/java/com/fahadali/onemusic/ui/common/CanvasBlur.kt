package com.fahadali.onemusic.ui.common

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.View
import androidx.annotation.ColorInt
import androidx.annotation.VisibleForTesting
import androidx.core.oneui.OneUI
import androidx.core.view.SemBlurCompat
import androidx.reflect.feature.SeslFloatingFeatureReflector
import androidx.reflect.provider.SeslSettingsReflector
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Samsung's canvas blur (One UI 8.5 and later) on a view: the view shows what is drawn behind it in the window, blurred and toned by
 * a colour curve, under its own background and content. It samples what is behind only when the view itself is redrawn.
 *
 * Where it cannot be on (another maker's phone, an older One UI, a Samsung theme, Reduce transparency) [apply] returns false and the
 * view keeps whatever fill it has. Robolectric has no such blur, so tests and screen renders always see the fallback.
 *
 * The first [apply] in a process writes one warning-level line under [TAG] (kept in release builds): "canvas blur: on", or "canvas
 * blur: off" and why ([offReason]), so the phone's log tells whether the glass is real.
 */
@SuppressLint("RestrictedApi")
object CanvasBlur {

    /**
     * How the glass tones what is behind it: blur [radius], [saturation] (1 keeps the colours), and a brightness curve of [level]
     * that maps the backdrop's tones ([from]..235) onto [low]..[high]. A narrow, high range is a thick white glass; a wide one shows
     * more of what is behind.
     */
    class Tone(val radius: Int, val saturation: Float, val level: Float, val from: Float, val low: Float, val high: Float) {
        internal val curve by lazy { SemBlurCompat.CurveParameter(radius, saturation, level, from, CURVE_TO, low, high) }
    }

    /**
     * Puts [tone]'s glass on [view]; false when the phone cannot, and the view is left as it was.
     *
     * The blur is square: the caller rounds it by clipping the view to its outline. Canvas blur takes no corner radius of its own
     * (the phone refuses one and logs "can not set backgroundCornerRadius"), so none is passed.
     */
    fun apply(view: View, tone: Tone): Boolean {
        var failure: Throwable? = null
        val on = try {
            engine.apply(view, tone)
        } catch (t: Throwable) {
            failure = t
            false
        }
        if (logged.compareAndSet(false, true)) {
            Log.w(TAG, if (on) "canvas blur: on" else "canvas blur: off (" + (failure?.let(::describe) ?: offReason(view.context)) + ")")
        }
        return on
    }

    /**
     * The same for something in a window of its own (a dialog): the glass shows what lies behind the window, under a layer of [colour] and
     * with corners of [radius]. False where the phone cannot, and the view is left as it was.
     */
    fun applyToWindow(view: View, tone: Tone, @ColorInt colour: Int, radius: Float): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && available(view.context) && runCatching {
            SemBlurCompat.setBlurEffectPreset(
                view, SemBlurCompat.BLUR_MODE_WINDOW, tone.curve, colour, radius, SemBlurCompat.CANVAS_BLUR_USE_TYPE_STATIC,
            )
        }.getOrDefault(false)

    /**
     * Why the canvas blur cannot be on here, as SemBlurCompat decides it: "not supported" (another maker's phone, or One UI before
     * 8.5), "Reduce transparency is on", "a theme is applied"; or null when nothing stops it.
     */
    fun offReason(context: Context): String = try {
        when {
            !supported() -> "not supported on this phone"
            reduceTransparency(context) -> "Reduce transparency is on"
            Settings.System.getString(context.contentResolver, THEME_SETTING) != null -> "a theme is applied"
            else -> "the blur call failed"
        }
    } catch (t: Throwable) {
        describe(t)
    }

    /** A Galaxy theme is applied: its own surfaces are left as they are. */
    fun themed(context: Context): Boolean =
        runCatching { Settings.System.getString(context.contentResolver, THEME_SETTING) != null }.getOrDefault(false)

    /** Whether nothing stops the blur here (it may still fail on a view). */
    fun available(context: Context): Boolean = try {
        engine.available(context)
    } catch (_: Throwable) {
        false
    }

    /** What does the blurring: Samsung's, through SemBlurCompat. Tests put a stand-in here (Robolectric has no such blur). */
    interface Engine {
        fun apply(view: View, tone: Tone): Boolean
        fun clear(view: View)
        fun available(context: Context): Boolean
    }

    private object Samsung : Engine {
        override fun apply(view: View, tone: Tone): Boolean = SemBlurCompat.setBlurEffectPreset(
            view,
            SemBlurCompat.BLUR_MODE_CANVAS,
            tone.curve,
            null,
            null,
            SemBlurCompat.CANVAS_BLUR_USE_TYPE_DYNAMIC,
        )

        override fun clear(view: View) = SemBlurCompat.setBlurInfoClear(view)

        override fun available(context: Context): Boolean =
            supported() && !reduceTransparency(context) && Settings.System.getString(context.contentResolver, THEME_SETTING) == null
    }

    @VisibleForTesting
    internal var engine: Engine = Samsung

    /**
     * Whether this phone has the blur at all, on or off for now. To see what is behind it the blur draws the page once more, without the
     * graphics chip, and a picture that is kept in the chip's own memory is left out of that: only the colour of its box came through the
     * glass (tried on One UI 9.0's own code). Where this is true the app keeps its pictures in ordinary memory.
     */
    val hasIt: Boolean by lazy { runCatching { supported() }.getOrDefault(false) }

    private fun supported(): Boolean =
        SeslFloatingFeatureReflector.getString(SURFACE_FLAG)?.toBoolean() == true && OneUI.isGreaterOrEqual(OneUI.Version.ONEUI_8_5)

    private fun reduceTransparency(context: Context): Boolean {
        val key = SeslSettingsReflector.SeslSystemReflector.getField_SEM_ACCESSIBILITY_REDUCE_TRANSPARENCY()
        return key != "not_supported" && Settings.System.getInt(context.contentResolver, key, 0) == 1
    }

    private fun describe(t: Throwable) = "exception: " + t.javaClass.simpleName + (t.message?.let { ": $it" } ?: "")

    /** Takes the glass off [view] (nothing happens where there was none). */
    fun clear(view: View) {
        try {
            engine.clear(view)
        } catch (_: Throwable) {
            // No blur here to clear.
        }
    }

    /** The thick one of One UI 9.5's glasses, for dialogs and open side menus: little of the colour behind comes through. */
    val THICK_LIGHT = Tone(radius = 270, saturation = 0.35f, level = 25f, from = 15f, low = 204.9f, high = 250.8f)
    val THICK_DARK = Tone(radius = 270, saturation = 0.35f, level = -15f, from = 0f, low = 35.8f, high = 91.9f)

    fun night(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** The log tag of the glass lines (this one and the floating pill's, [FloatingGlass]). */
    const val TAG = "OneMusicGlass"

    private val logged = AtomicBoolean(false)

    // What SemBlurCompat itself reads to decide (its own checks are private).
    private const val SURFACE_FLAG = "SEC_FLOATING_FEATURE_GRAPHICS_SUPPORT_3D_SURFACE_TRANSITION_FLAG"
    private const val THEME_SETTING = "current_sec_active_themepackage"

    private const val CURVE_TO = 235f
}
