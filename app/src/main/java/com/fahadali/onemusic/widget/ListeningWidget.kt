package com.fahadali.onemusic.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.appcompat.content.res.AppCompatResources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.listening.BriefBars
import com.fahadali.onemusic.ui.listening.BriefHour
import com.fahadali.onemusic.ui.listening.ListeningActivity
import com.fahadali.onemusic.ui.listening.ListeningBrief
import com.fahadali.onemusic.ui.listening.ListeningText
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The listening widget's provider (res/xml/widget_listening); it draws with [ListeningWidgets]. */
class ListeningWidget : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ListeningWidgets.ACTION_HOUR) redraw(context, null) else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context, ids)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context, intArrayOf(id))

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { WidgetStore.forget(context, it) }

    override fun onDisabled(context: Context) = ListeningWidgets.forgetHour(context)

    private fun redraw(context: Context, ids: IntArray?) {
        // Null when the broadcast did not come through the system (a test calling onUpdate itself).
        val pending: PendingResult? = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MS) { ListeningWidgets.update(context.applicationContext, ids) }
            } finally {
                pending?.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        const val TIMEOUT_MS = 8_000L
    }
}

/**
 * Draws the listening widget: Your listening at a glance ([ListeningBrief]), on a card as see-through as its [WidgetLook] says, plain or in
 * the colours of the time of day ([WidgetLook.colourful]). One cell high it says how long; two cells high also what was played most, with that song's cover, and a bar to each day. A tap opens the page.
 *
 * What is on it is as large as the widget is high (its shares are One UI's), so it looks the same on every home screen; its colours
 * are there for light and dark, so it follows the phone's dark mode by itself. It is drawn again when another song plays or the music
 * stops ([heard]) and when the ground's colours or the day change ([ACTION_HOUR]).
 */
object ListeningWidgets {

    const val ACTION_HOUR = "com.fahadali.onemusic.widget.action.LISTENING_HOUR"

    enum class Form {
        SMALL, MEDIUM, LARGE;

        companion object {
            fun of(size: MusicWidgets.Size): Form = when {
                size.heightDp < TWO_CELLS_DP -> SMALL
                size.widthDp < WIDE_DP -> MEDIUM
                else -> LARGE
            }
        }
    }

    fun ids(context: Context, manager: AppWidgetManager = AppWidgetManager.getInstance(context)): IntArray =
        manager.getAppWidgetIds(ComponentName(context, ListeningWidget::class.java))

    /** Whether [id] is one of these. */
    fun isOne(context: Context, id: Int): Boolean =
        AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className == ListeningWidget::class.java.name

    /** Draws [ids] (all of them when null) with what has been heard until now. */
    suspend fun update(context: Context, ids: IntArray? = null) {
        val manager = AppWidgetManager.getInstance(context)
        val targets = ids ?: ids(context, manager)
        if (targets.isEmpty()) return
        val brief = ListeningBrief.now(context)
        val now = LocalDateTime.now()
        for (id in targets) {
            val look = WidgetStore.look(context, id)
            val views = withContext(Dispatchers.Default) {
                val sizes = MusicWidgets.sizes(context, manager, id).associateWith { build(context, brief, it, cover(context, brief, it, look), now, look) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sizes.size > 1) {
                    RemoteViews(sizes.mapKeys { (size, _) -> SizeF(size.widthDp.toFloat(), size.heightDp.toFloat()) })
                } else {
                    sizes.values.first()
                }
            }
            runCatching { manager.updateAppWidget(id, views) }
        }
        waitForHour(context, now)
    }

    /** The most played song's cover for a widget of [size], where [look] and the size have one. */
    suspend fun cover(context: Context, brief: ListeningBrief?, size: MusicWidgets.Size, look: WidgetLook): Bitmap? {
        val px = coverPx(context, size)?.takeIf { look.showCover } ?: return null
        return WidgetArt.load(context, brief?.summary?.songs?.firstOrNull()?.art, px, px, COVER_CORNER, keepColour = false)?.bitmap
    }

    /** What the player told last: only another song, or music that stops, is worth drawing again. */
    @Volatile
    private var last: Pair<String?, Boolean>? = null

    /** The player's [state]: drawn again where something has been heard since. */
    fun heard(context: Context, state: NowPlaying) {
        val now = state.mediaId to state.playing
        val before = last
        last = now
        if (before == null || before == now || (before.first == now.first && now.second)) return
        refresh(context)
    }

    /** Drawn again beside whatever else goes on (listening was cleared, or brought back from a backup). */
    fun refresh(context: Context) {
        val app = context.applicationContext
        if (ids(app).isNotEmpty()) app.graph.appScope.launch { update(app) }
    }

    /** The next time the ground's colours or the day change; a phone that sleeps then hears of it when it wakes. */
    private fun waitForHour(context: Context, now: LocalDateTime) {
        val next = (HOURS.map { now.toLocalDate().atTime(it, 0) } + now.toLocalDate().plusDays(1).atStartOfDay()).filter { it > now }.min()
        val at = next.plusSeconds(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, hour(context))
    }

    fun forgetHour(context: Context) = context.getSystemService(AlarmManager::class.java).cancel(hour(context))

    private fun hour(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, ListeningWidget::class.java).setAction(ACTION_HOUR), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The widget at one [size] in [look]; [brief] null: nothing heard yet. [cover]: the most played song's, at [coverPx]. */
    fun build(
        context: Context, brief: ListeningBrief?, size: MusicWidgets.Size, cover: Bitmap?, now: LocalDateTime = LocalDateTime.now(), look: WidgetLook = WidgetLook(),
    ): RemoteViews {
        val form = Form.of(size)
        val views = RemoteViews(context.packageName, if (form == Form.SMALL) R.layout.widget_listening_small else R.layout.widget_listening)
        // Its words are as they are on the plain card: a time of day's colours are nearly as light, or as dark.
        val colours = WidgetColours.of(look.copy(colourful = false), null, WidgetWallpaper.colour(context), frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val paint = MusicWidgets.Paint(views, night)
        card(context, views, paint, colours, night, look, size, now)
        paint.text(R.id.listening_widget_title, colours.text)
        paint.text(R.id.listening_widget_line, colours.text)
        views.setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(context, 0, Intent(context, ListeningActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        val words = ListeningText(context.resources)
        val res = context.resources
        val time = brief?.let { words.length(it.summary.totalMs) }
        val song = brief?.summary?.songs?.firstOrNull()
        views.setContentDescription(android.R.id.background, res.getString(R.string.listening_title) + ". " + (brief?.line ?: res.getString(R.string.listening_empty_text)))
        val most = song?.let { if (it.line.isEmpty()) res.getString(R.string.listening_most, it.name) else res.getString(R.string.listening_most_by, it.name, it.line) }
        if (form == Form.SMALL) {
            // On a wide one the sentence, where it is in on one line; else the time, and what it is the time of.
            val room = size.widthDp - 2 * SMALL_SIDE_DP
            val sentence = brief?.line?.takeIf { fits(context, it, room, SMALL_TITLE_DP, bold = true) }
            val line = if (sentence != null) most else brief?.let { label(context, it.summary.period, room, SMALL_LABEL_DP) }
            views.setTextViewText(R.id.listening_widget_title, sentence ?: time ?: res.getString(R.string.listening_title))
            views.setTextViewText(R.id.listening_widget_line, line)
            views.setViewVisibility(R.id.listening_widget_line, if (line == null) View.GONE else View.VISIBLE)
            return views
        }
        paint.text(R.id.listening_widget_name, colours.text)
        paint.text(R.id.listening_widget_most, colours.text)
        paint.tint(R.id.listening_widget_bars, colours.text)
        val high = high(size)
        val large = form == Form.LARGE
        val side = high * if (large) LARGE_SIDE else MEDIUM_SIDE
        val pad = px(context, side)
        views.setViewPadding(R.id.listening_widget_box, pad, pad, pad, pad)
        val icon = px(context, high * if (large) LARGE_ICON else MEDIUM_ICON)
        views.setImageViewBitmap(R.id.listening_widget_icon, if (large || cover == null) appIcon(context, icon) else cover)
        views.setTextViewTextSize(R.id.listening_widget_name, TypedValue.COMPLEX_UNIT_PX, px(context, high * NAME / LINE).toFloat())
        views.setViewVisibility(R.id.listening_widget_name, if (large) View.VISIBLE else View.INVISIBLE)
        val bars = brief?.bars?.takeIf { it.size > 1 }
        views.setViewVisibility(R.id.listening_widget_bars, if (bars == null) View.GONE else View.VISIBLE)
        if (bars != null) {
            val free = px(context, size.widthDp - 2 * side - 2 * NAME_GAP_DP) - icon
            views.setImageViewBitmap(R.id.listening_widget_bars, picture(context, bars, brief.now, (icon * if (large) LARGE_BARS else MEDIUM_BARS).roundToInt().coerceIn(1, maxOf(1, free)), icon))
        }

        val beside = cover?.takeIf { large }
        views.setViewVisibility(R.id.listening_widget_cover, if (beside == null) View.GONE else View.VISIBLE)
        beside?.let { views.setImageViewBitmap(R.id.listening_widget_cover, it) }
        val room = size.widthDp - 2 * side - if (beside == null) 0f else high * COVER + COVER_GAP_DP
        val title = when {
            // Never its last word alone on a line.
            brief == null -> res.getString(R.string.listening_empty_title).let { it.substringBeforeLast(' ') + '\u00A0' + it.substringAfterLast(' ') }
            large -> brief.line
            else -> time!!
        }
        val line = when {
            brief == null -> res.getString(if (large) R.string.listening_empty_text else R.string.listening_empty_short)
            large -> most
            else -> label(context, brief.summary.period, room, high * LABEL / LINE)
        }
        // The song's name has a line of its own.
        val song2x2 = song?.takeIf { !large }?.let { res.getString(R.string.listening_most, "\n" + it.name) }
        views.setTextViewText(R.id.listening_widget_title, title)
        views.setTextViewTextSize(R.id.listening_widget_title, TypedValue.COMPLEX_UNIT_PX, fit(context, title, room, high * if (large) LARGE_TITLE else if (brief == null) EMPTY_TITLE else MEDIUM_TITLE, if (large || brief == null) 2 else 1))
        views.setInt(R.id.listening_widget_line, "setMaxLines", if (brief == null || large) 2 else 1)
        for ((id, text) in listOf(R.id.listening_widget_line to line, R.id.listening_widget_most to song2x2)) {
            views.setTextViewText(id, text)
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, px(context, high * LABEL / LINE).toFloat())
            views.setViewVisibility(id, if (text == null) View.GONE else View.VISIBLE)
        }
        return views
    }

    /** The most played song's cover on a widget of [size], in pixels: beside the words, or in the icon's place; null: it shows none. */
    fun coverPx(context: Context, size: MusicWidgets.Size): Int? = when (Form.of(size)) {
        Form.SMALL -> null
        Form.MEDIUM -> px(context, high(size) * MEDIUM_ICON)
        Form.LARGE -> px(context, high(size) * COVER)
    }

    /** The frost, as the other widgets have it: the root's faint colour, which One UI Home blurs the wallpaper behind, and the card over it. */
    private fun card(
        context: Context, views: RemoteViews, paint: MusicWidgets.Paint, colours: WidgetColours, night: Boolean, look: WidgetLook, size: MusicWidgets.Size, now: LocalDateTime,
    ) {
        paint.color(android.R.id.background, "setBackgroundColor", colours.tint)
        val card = R.id.listening_widget_ground
        views.setViewVisibility(card, if (colours.surfaceAlpha > 0) View.VISIBLE else View.GONE)
        if (look.colourful) {
            // A light card has the day's colours, a dark one the night's, whichever of them the phone is in.
            val light = ground(now, dark = colours.surface.light == WidgetColours.SURFACE_DARK)
            val dark = ground(now, dark = colours.surface.dark == WidgetColours.SURFACE_DARK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setIcon(card, "setImageIcon", Icon.createWithResource(context, light), Icon.createWithResource(context, dark))
            } else {
                views.setImageViewResource(card, if (night) dark else light)
            }
            // As it is: the plain card's tint may still be on the view.
            views.setInt(card, "setColorFilter", 0)
        } else {
            views.setImageViewResource(card, if (size.oneUi != 0) R.drawable.widget_surface_square else R.drawable.widget_surface)
            paint.tint(card, colours.surface)
        }
        views.setInt(card, "setImageAlpha", colours.surfaceAlpha)
    }

    /** The colours of the time of day, as a light card has them or a [dark] one. */
    fun ground(now: LocalDateTime, dark: Boolean): Int = when (BriefHour.of(now)) {
        BriefHour.MORNING -> if (dark) R.drawable.widget_brief_morning_dark else R.drawable.widget_brief_morning_light
        BriefHour.WEEKEND -> if (dark) R.drawable.widget_brief_weekend_dark else R.drawable.widget_brief_weekend_light
        BriefHour.AFTERNOON -> if (dark) R.drawable.widget_brief_afternoon_dark else R.drawable.widget_brief_afternoon_light
        BriefHour.EVENING -> if (dark) R.drawable.widget_brief_evening_dark else R.drawable.widget_brief_evening_light
    }

    /** What the time on a small widget is the time of: "Music this week", or only "This week" where that is too long for [roomDp]. */
    private fun label(context: Context, period: ListeningPeriod, roomDp: Float, sizeDp: Float): String {
        val (long, short) = when (period) {
            ListeningPeriod.WEEK -> R.string.listening_music_week to R.string.listening_in_week
            ListeningPeriod.MONTH -> R.string.listening_music_month to R.string.listening_in_month
            ListeningPeriod.YEAR -> R.string.listening_music_year to R.string.listening_in_year
            ListeningPeriod.ALL -> R.string.listening_music_all to R.string.listening_in_all
        }
        return context.getString(long).takeIf { fits(context, it, roomDp, sizeDp, bold = false) } ?: context.getString(short)
    }

    /** Whether [text], written [sizeDp] large, is in [roomDp] on one line. */
    private fun fits(context: Context, text: String, roomDp: Float, sizeDp: Float, bold: Boolean): Boolean =
        paint(bold).apply { textSize = sizeDp * context.resources.displayMetrics.density }.measureText(text) <= px(context, roomDp)

    private fun paint(bold: Boolean) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        typeface = if (!bold) Typeface.DEFAULT else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT_BOLD
    }

    /** The height everything is a share of: a widget higher than two of One UI's cells does not blow its words up. */
    private fun high(size: MusicWidgets.Size): Float = size.heightDp.toFloat().coerceAtMost(MOST_HIGH_DP)

    private fun px(context: Context, dp: Float): Int = (dp * context.resources.displayMetrics.density).roundToInt()

    /** The size [text] is written at so that it is in [roomDp] on [lines]: a line's box [rowDp] high, less where that is too large. */
    private fun fit(context: Context, text: String, roomDp: Float, rowDp: Float, lines: Int): Float {
        val wide = px(context, roomDp).coerceAtLeast(1)
        val paint = paint(bold = true)
        var size = px(context, rowDp / LINE).toFloat()
        val least = size * LEAST
        while (size > least) {
            paint.textSize = size
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, wide).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            if (layout.lineCount <= lines && (0 until layout.lineCount).all { layout.getLineWidth(it) <= wide }) return size
            size -= 1f
        }
        return least
    }

    private fun picture(context: Context, bars: List<Float>, now: Int, wide: Int, high: Int): Bitmap = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888).also {
        BriefBars(bars, now, Color.BLACK, context.resources.displayMetrics.density).apply { setBounds(0, 0, wide, high) }.draw(Canvas(it))
    }

    private fun appIcon(context: Context, side: Int): Bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { out ->
        AppCompatResources.getDrawable(context, R.mipmap.ic_launcher)?.apply { setBounds(0, 0, side, side) }?.draw(Canvas(out))
    }

    /** The hours at which the ground changes ([BriefHour]). */
    private val HOURS = listOf(5, 12, 17)

    /** A widget lower than this is one cell high; from this width on it is a wide one. */
    private const val TWO_CELLS_DP = 100
    private const val WIDE_DP = 240
    private const val MOST_HIGH_DP = 176f

    /** Shares of the widget's height, a text's being that of its line's box ([LINE] times the size it is written at). */
    private const val LARGE_SIDE = 0.105f
    private const val MEDIUM_SIDE = 0.1f
    private const val LARGE_ICON = 0.178f
    private const val MEDIUM_ICON = 0.245f
    private const val NAME = 0.135f
    private const val LARGE_TITLE = 0.16425f
    private const val MEDIUM_TITLE = 0.16425f
    private const val EMPTY_TITLE = 0.115f
    private const val LABEL = 0.0975f
    private const val COVER = 0.415f
    private const val LINE = 1.17f

    /** The bars' width to their height. */
    private const val LARGE_BARS = 2.4f
    private const val MEDIUM_BARS = 1.5f
    private const val COVER_GAP_DP = 10f

    /** On either side of the page's name, as the layout has it. */
    private const val NAME_GAP_DP = 8f
    private const val COVER_CORNER = 0.2f
    private const val LEAST = 0.6f

    /** One cell high, as the layout has it: the words' distance from the sides, and their sizes. */
    private const val SMALL_SIDE_DP = 10f
    private const val SMALL_TITLE_DP = 14f
    private const val SMALL_LABEL_DP = 12f
}
