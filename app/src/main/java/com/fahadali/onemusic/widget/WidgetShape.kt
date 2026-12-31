package com.fahadali.onemusic.widget

import android.os.Build
import android.widget.RemoteViews

/**
 * The outline of a 2x2 widget on One UI 9 and later, as its own widgets offer: the system's corner, or one of four leaves, with one or
 * two corners nearly sharp. One UI Home cuts the widget (and the blur behind it) to the corners the widget names.
 */
enum class WidgetShape(private val topLeft: Float, private val topRight: Float, private val bottomRight: Float, private val bottomLeft: Float) {
    DEFAULT(M, M, M, M),
    BUD_FALLING(L, S, L, S),
    BUD_RISING(S, L, S, L),
    SPROUT_LEFT(S, L, L, L),
    SPROUT_RIGHT(L, S, L, L);

    /** The corners where the home screen's own is [corner], in the same unit: top left, top right, bottom right, bottom left. */
    fun corners(corner: Float): FloatArray = floatArrayOf(topLeft * corner, topRight * corner, bottomRight * corner, bottomLeft * corner)

    /**
     * Names this shape's corners to One UI Home, on [root]; its own corner is named too, or the leaf before it would stay. Nothing on
     * another phone.
     */
    fun tellHome(views: RemoteViews, root: Int, cornerDp: Float) {
        if (Build.VERSION.SDK_INT < SDK_SHAPES) return
        val tag = stringTag ?: return
        corners(cornerDp).forEachIndexed { i, radius -> runCatching { tag.invoke(views, root, TAGS[i], radius.toString()) } }
    }

    companion object {
        /** Whether this phone's home screen takes a shape. */
        val offered: Boolean get() = Build.VERSION.SDK_INT >= SDK_SHAPES && stringTag != null

        /** Home reads these from the root's tags: the corners in the order of [corners], in dp. */
        private val TAGS = intArrayOf(0xED000000.toInt(), 0xEE000000.toInt(), 0xF0000000.toInt(), 0xEF000000.toInt())

        /** The first Android whose One UI Home reads them. */
        private const val SDK_SHAPES = 37

        /** One UI's own call for a tag on a widget's view; null on every other phone. */
        private val stringTag by lazy {
            runCatching {
                RemoteViews::class.java.getDeclaredMethod("hidden_semSetStringTag", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
        }
    }
}

/** A leaf's sharp and round corners as shares of the home screen's own (12 and 36 dp beside its 24, as One UI 9.5's music widget has them). */
private const val S = 0.5f
private const val M = 1f
private const val L = 1.5f
