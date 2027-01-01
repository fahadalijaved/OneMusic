package com.fahadali.onemusic.ui.player.lyrics

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.ceil

/**
 * The glow behind the words being sung (Settings > Lyrics > Glowing words): what is lit of a line, drawn once more in the glow's
 * colour and blurred, close and bright with a wide faint rest, under the letters themselves. One per row; the phone's graphics blur it.
 */
@RequiresApi(Build.VERSION_CODES.S)
class WordGlow(density: Float) {
    private val node = RenderNode("glow")
    private val room = ceil(FAR_DP * density * 2.5f).toInt()

    init {
        node.setRenderEffect(
            RenderEffect.createBlendModeEffect(
                RenderEffect.createBlurEffect(FAR_DP * density, FAR_DP * density, Shader.TileMode.DECAL),
                RenderEffect.createBlurEffect(NEAR_DP * density, NEAR_DP * density, Shader.TileMode.DECAL),
                BlendMode.PLUS,
            ),
        )
    }

    /** Draws what [lit] draws (in a box of [width] x [height] at the canvas's origin), blurred, at [strength]. */
    inline fun draw(canvas: Canvas, width: Int, height: Int, strength: Float, lit: (Canvas) -> Unit) {
        val into = begin(width, height)
        lit(into)
        end(canvas, strength)
    }

    fun begin(width: Int, height: Int): Canvas {
        node.setPosition(-room, -room, width + room, height + room)
        return node.beginRecording().also { it.translate(room.toFloat(), room.toFloat()) }
    }

    fun end(canvas: Canvas, strength: Float) {
        node.endRecording()
        node.alpha = strength
        canvas.drawRenderNode(node)
    }

    private companion object {
        const val NEAR_DP = 3f
        const val FAR_DP = 9f
    }
}
