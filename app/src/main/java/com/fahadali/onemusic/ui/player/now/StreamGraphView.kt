package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.engine.playback.stream.status.StreamHistory

/**
 * Stream details' graph: the download speed over the last [WINDOW_MS] as a soft area chart, newest at the right, on a faint
 * baseline, with a dot on the newest reading. Its scale is the highest speed in view, with headroom; the figure itself is in the
 * speed tile above it. Redrawn when [history] has a new reading ([refresh]); drawing reuses one path and allocates nothing.
 */
class StreamGraphView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var history: StreamHistory? = null
        set(value) {
            field = value
            drawnVersion = -1
            invalidate()
        }

    private var drawnVersion = -1L
    private val density = resources.displayMetrics.density
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LINE_DP * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val baseline = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = density }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotRadius = DOT_DP * density
    private val haloRadius = (DOT_DP + HALO_DP) * density
    private var accent = 0

    /** The line and dot ([accent]: the cover's colour), the baseline ([rule]) and the ring round the dot ([surface]: the card). */
    fun setColors(accent: Int, rule: Int, surface: Int) {
        this.accent = accent
        line.color = accent
        dot.color = accent
        baseline.color = rule
        halo.color = surface
        updateFill()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateFill()
    }

    /** The area under the line: the accent, fading to nothing at the baseline. */
    private fun updateFill() {
        if (height <= 0) return
        fill.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            ColorUtils.setAlphaComponent(accent, FILL_TOP_ALPHA), ColorUtils.setAlphaComponent(accent, 0), Shader.TileMode.CLAMP)
    }

    /** Draws again if the history has moved on. */
    fun refresh() {
        val h = history ?: return
        if (h.version != drawnVersion) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val baseY = height - baseline.strokeWidth / 2f
        canvas.drawLine(0f, baseY, width.toFloat(), baseY, baseline)
        val h = history ?: return
        drawnVersion = h.version
        val n = h.size
        if (n < 2) return
        // Room for the dot and its ring at the right and top edges.
        val right = width - haloRadius
        val top = haloRadius
        val bottom = height - baseline.strokeWidth
        val newest = h.timeAt(n - 1)
        val from = newest - WINDOW_MS
        var first = 0
        while (first < n - 1 && h.timeAt(first) < from) first++
        if (n - first < 2) return
        var max = 1L
        for (i in first until n) if (h.speedAt(i) > max) max = h.speedAt(i)
        val scale = max * HEADROOM
        fun x(i: Int) = ((h.timeAt(i) - from).toFloat() / WINDOW_MS) * right
        fun y(i: Int) = bottom - (bottom - top) * (h.speedAt(i) / scale)

        // A smooth line through the midpoints between readings, ending on the newest.
        path.reset()
        path.moveTo(x(first), y(first))
        for (i in first until n - 1) {
            val mx = (x(i) + x(i + 1)) / 2f
            val my = (y(i) + y(i + 1)) / 2f
            path.quadTo(x(i), y(i), mx, my)
        }
        path.lineTo(x(n - 1), y(n - 1))
        canvas.drawPath(path, line)
        path.lineTo(x(n - 1), bottom)
        path.lineTo(x(first), bottom)
        path.close()
        canvas.drawPath(path, fill)

        val cx = x(n - 1)
        val cy = y(n - 1)
        canvas.drawCircle(cx, cy, haloRadius, halo)
        canvas.drawCircle(cx, cy, dotRadius, dot)
    }

    private companion object {
        const val WINDOW_MS = 60_000L
        const val HEADROOM = 1.2f
        const val FILL_TOP_ALPHA = 0x5C
        const val LINE_DP = 2f
        const val DOT_DP = 4f
        const val HALO_DP = 2f
    }
}
