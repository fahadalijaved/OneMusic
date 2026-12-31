package com.fahadali.onemusic.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Haptics

/** The outline of a 2x2 widget, chosen from the shapes themselves. */
class WidgetShapePreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {

    var shape = WidgetShape.DEFAULT
        set(value) {
            field = value
            notifyChanged()
        }
    var onShape: (WidgetShape) -> Unit = {}

    init {
        layoutResource = R.layout.pref_widget_shape
        isSelectable = false
        isPersistent = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val row = holder.findViewById(R.id.widget_shapes) as LinearLayout
        if (row.childCount == 0) {
            val res = context.resources
            val wide = res.getDimensionPixelSize(R.dimen.widget_shape_width)
            val high = res.getDimensionPixelSize(R.dimen.widget_shape_height)
            WidgetShape.entries.forEachIndexed { i, shape ->
                val tile = ShapeTile(context, shape).apply {
                    contentDescription = if (i == 0) context.getString(R.string.widget_shape_default) else context.getString(R.string.widget_shape_leaf, i)
                    setOnClickListener {
                        if (shape == this@WidgetShapePreference.shape) return@setOnClickListener
                        Haptics.tick(it)
                        this@WidgetShapePreference.shape = shape
                        onShape(shape)
                    }
                }
                row.addView(tile, LinearLayout.LayoutParams(wide, high).apply { if (i > 0) marginStart = res.getDimensionPixelSize(R.dimen.widget_shape_gap) })
            }
        }
        for (i in 0 until row.childCount) (row.getChildAt(i) as ShapeTile).let { it.isSelected = it.shape == shape }
    }
}

/** One shape, drawn in its own outline; the chosen one darker, with a tick. In the same colours in the dark. */
private class ShapeTile(context: Context, val shape: WidgetShape) : View(context) {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Path()
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = TICK
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val d = resources.displayMetrics.density
        val c = shape.corners(1f).map { (if (it < 1f) SHARP_DP else if (it > 1f) ROUND_DP else CORNER_DP) * d }
        path.reset()
        path.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), floatArrayOf(c[0], c[0], c[1], c[1], c[2], c[2], c[3], c[3]), Path.Direction.CW)
        val side = TICK_DP * d
        fun x(share: Float) = w / 2f + (share - 0.5f) * side
        fun y(share: Float) = h / 2f + (share - 0.5f) * side
        tick.reset()
        tick.moveTo(x(0.2f), y(0.52f))
        tick.lineTo(x(0.42f), y(0.73f))
        tick.lineTo(x(0.8f), y(0.3f))
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = if (isSelected) CHOSEN else PLAIN
        canvas.drawPath(path, paint)
        if (isSelected) canvas.drawPath(tick, pen)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = RadioButton::class.java.name
        info.isCheckable = true
        @Suppress("DEPRECATION")
        info.isChecked = isSelected
    }

    private companion object {
        /** The usual corner in a tile, and a leaf's sharp and round ones. */
        const val CORNER_DP = 10
        const val SHARP_DP = 5
        const val ROUND_DP = 14
        const val TICK_DP = 25
        const val TICK = 0xFFFFFFFF.toInt()
        const val PLAIN = 0xFFDEDEE1.toInt()

        /** [PLAIN] under half of black. */
        const val CHOSEN = 0xFF6F6F70.toInt()
    }
}
