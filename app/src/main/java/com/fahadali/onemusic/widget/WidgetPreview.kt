package com.fahadali.onemusic.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.RemoteViews
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.listening.ListeningBrief
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The widget on its settings page: its own views ([MusicWidgets.build], [PlaylistWidgets.build], [ListeningWidgets.build]) at the size it has on the home screen, in
 * the middle of a stand-in for the wallpaper, scaled down where there is not that much room. The blur shows on the home screen only.
 */
class WidgetPreview @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private val host = FrameLayout(context)
    private var corners = FloatArray(4)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        background = wallpaper(context)
        host.clipToOutline = true
        host.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = cut(view, outline)
        }
        addView(host, LayoutParams(0, 0, Gravity.CENTER))
    }

    /** The size the widget has on the home screen (the first the launcher lists). */
    fun size(): MusicWidgets.Size = MusicWidgets.sizes(context, AppWidgetManager.getInstance(context), widgetId).first()

    /** The music widget with [state] in it. */
    fun show(look: WidgetLook, state: NowPlaying) {
        val size = size()
        val views = MusicWidgets.build(context, state, look, size, MusicWidgets.cachedCover(context, state.artworkUrl, size, full = MusicWidgets.full(look, size, state)), WidgetWallpaper.colour(context))
        put(views, size, if (size.oneUi == 0) null else when (size.form) {
            WidgetForm.PILL -> FloatArray(4) { size.heightDp / 2f }
            WidgetForm.SMALL -> look.shape.corners(MusicWidgets.cornerDp(context, size))
            else -> null
        })
    }

    /** The playlist widget, with [tiles] and the [covers] there are in it, as [scene] has it. */
    fun show(look: WidgetLook, tiles: List<PlaylistTile>, covers: Map<Pair<String, Int>, Bitmap>, scene: PlaylistWidgets.Scene) {
        val size = size()
        put(PlaylistWidgets.build(context, tiles, look, size, covers, scene), size, null)
    }

    /** The listening widget, with [brief] and the most played song's [cover]. */
    fun show(look: WidgetLook, brief: ListeningBrief?, cover: Bitmap?) {
        val size = size()
        put(ListeningWidgets.build(context, brief, size, cover, look = look), size, null)
    }

    /** [cornersDp]: as One UI Home cuts it, or null for the corner every launcher gives. */
    private fun put(views: RemoteViews, size: MusicWidgets.Size, cornersDp: FloatArray?) {
        val d = resources.displayMetrics.density
        val radius = resources.getDimension(R.dimen.widget_radius)
        corners = FloatArray(4) { i -> cornersDp?.let { it[i] * d } ?: radius }
        host.removeAllViews()
        // Inflated as the launcher would, with plain views: the page's own inflater would swap in AppCompat ones.
        host.addView(views.apply(context.applicationContext, host), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        host.layoutParams = LayoutParams((size.widthDp * d).roundToInt(), (size.heightDp * d).roundToInt(), Gravity.CENTER)
        host.invalidateOutline()
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    private fun fit() {
        val wide = host.layoutParams.width
        val high = host.layoutParams.height
        if (width == 0 || wide <= 0 || high <= 0) return
        val air = 2 * resources.getDimensionPixelSize(R.dimen.widget_preview_air)
        val scale = min(1f, min((width - air) / wide.toFloat(), (height - air) / high.toFloat())).coerceAtLeast(SMALLEST)
        host.scaleX = scale
        host.scaleY = scale
    }

    private fun cut(view: View, outline: Outline) {
        if (corners.all { it == corners[0] } || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            outline.setRoundRect(0, 0, view.width, view.height, corners[0])
        } else {
            outline.setPath(Path().apply {
                addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), FloatArray(8) { corners[it / 2] }, Path.Direction.CW)
            })
        }
    }

    companion object {
        private const val SMALLEST = 0.2f

        /** A soft stand-in for the wallpaper in its own two main colours (or two of ours), so the glass has something to sit on. */
        fun wallpaper(context: Context): GradientDrawable {
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val colours = WidgetWallpaper.pair(context)?.let { (first, second) -> intArrayOf(first, second) }
                ?: if (night) intArrayOf(0xFF1D2B4A.toInt(), 0xFF4A2D52.toInt()) else intArrayOf(0xFF8DB4E2.toInt(), 0xFFF0B9C8.toInt())
            return GradientDrawable(GradientDrawable.Orientation.TL_BR, colours)
        }
    }
}
