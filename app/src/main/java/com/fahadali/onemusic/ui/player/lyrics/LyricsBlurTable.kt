package com.fahadali.onemusic.ui.player.lyrics

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * The blurs the lyric lines use, one per radius rounded to the nearest [STEP_PX], made the first time a radius is asked for and kept:
 * a hand-over that runs a line from 0 to 2.4 dp of blur passes a dozen steps once, and from then on nothing is made while the song
 * plays. [made] counts what was made (tests: none at steady state).
 */
class LyricsBlurTable<T : Any>(private val create: (radiusPx: Float) -> T) {
    private var effects = arrayOfNulls<Any>(16)

    var made = 0
        private set

    /** The step a radius falls on (0: no blur). */
    fun stepOf(radiusPx: Float): Int = if (radiusPx < STEP_PX) 0 else (radiusPx / STEP_PX + 0.5f).toInt()

    /** The effect for [step] (> 0), made once. */
    @Suppress("UNCHECKED_CAST")
    fun effect(step: Int): T {
        if (step >= effects.size) effects = effects.copyOf(maxOf(step + 1, effects.size * 2))
        effects[step]?.let { return it as T }
        made++
        return create(step * STEP_PX).also { effects[step] = it }
    }

    companion object {
        /** Radii are kept to this precision; a line's blur is changed only when its step does. */
        const val STEP_PX = 0.5f

        /** The platform's table: a decal-edged blur effect for each step (Android 12+). */
        @RequiresApi(Build.VERSION_CODES.S)
        fun renderEffects() = LyricsBlurTable { r -> RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL) }
    }
}
