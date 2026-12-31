package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.fahadali.onemusic.ui.common.ThemeColors

/** The place to hold a QR code: clear, with a white bracket at each corner. All of the page around it is dimmed, past this view's edges. */
class ScanWindowView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val corner = ThemeColors.dp(context, 28f)
    private val dim = Path()
    private val brackets = Path()
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0x73, 0, 0, 0) }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = ThemeColors.dp(context, 4f)
        strokeCap = Paint.Cap.ROUND
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val far = FAR * maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        dim.rewind()
        dim.fillType = Path.FillType.EVEN_ODD
        dim.addRect(-far, -far, w + far, h + far, Path.Direction.CW)
        dim.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), corner, corner, Path.Direction.CW)

        val arm = minOf(w, h) * ARM
        brackets.rewind()
        for ((x, y, start) in listOf(Triple(0f, 0f, 180f), Triple(w.toFloat(), 0f, 270f), Triple(w.toFloat(), h.toFloat(), 0f), Triple(0f, h.toFloat(), 90f))) {
            val right = x > 0
            val low = y > 0
            val round = RectF(if (right) x - 2 * corner else x, if (low) y - 2 * corner else y, if (right) x else x + 2 * corner, if (low) y else y + 2 * corner)
            val across = if (right) x - corner - arm else x + corner + arm
            val along = if (low) y - corner - arm else y + corner + arm
            // Clockwise: from the arm before the corner, around it, to the arm after it.
            if (right == low) brackets.moveTo(x, along) else brackets.moveTo(across, y)
            brackets.arcTo(round, start, 90f, false)
            if (right == low) brackets.lineTo(across, y) else brackets.lineTo(x, along)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(dim, dimPaint)
        canvas.drawPath(brackets, linePaint)
    }

    private companion object {
        const val FAR = 2f

        /** How far a bracket goes on after its corner, of the window's side. */
        const val ARM = 0.08f
    }
}
