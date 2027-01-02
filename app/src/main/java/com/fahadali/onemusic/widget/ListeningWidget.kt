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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.RemoteViews
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.os.bundleOf
import com.fahadali.onemusic.R
import com.fahadali.onemusic.brief.DailyBriefReceiver
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.engine.soundtrack.Soundtrack
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.listening.BriefBars
import com.fahadali.onemusic.ui.listening.BriefHour
import com.fahadali.onemusic.ui.listening.ListeningActivity
import com.fahadali.onemusic.ui.listening.ListeningBrief
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.listening.ListeningText
import com.fahadali.onemusic.ui.listening.SoundtrackArt
import com.fahadali.onemusic.ui.listening.SoundtrackCard
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
 * Draws the listening widget, on a card as see-through as its [WidgetLook] says, plain or in the colours of the time of day
 * ([WidgetLook.colourful]). It turns by itself while it can be seen: first Your listening at a glance ([ListeningBrief]), one cell high how long,
 * two cells high also what was played most, with that song's cover, and a bar to each day; then Music for today, a mix at a time ([mixes]). A tap
 * opens the page; a tap on a mix's picture plays it ([play]).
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

    /** The number of each widget's newest drawing: an older one that is ready later is not shown any more. */
    private val newest = HashMap<Int, Int>()
    private val drawings = AtomicInteger()

    /** The mix somebody tapped, while it is made: the widget stands still on it. */
    @Volatile
    private var making: Soundtrack? = null

    /** Draws [ids] (all of them when null) with what has been heard until now. */
    suspend fun update(context: Context, ids: IntArray? = null) {
        val manager = AppWidgetManager.getInstance(context)
        val targets = ids ?: ids(context, manager)
        if (targets.isEmpty()) return
        val drawing = drawings.incrementAndGet()
        synchronized(newest) { for (id in targets) newest[id] = drawing }
        val brief = ListeningBrief.now(context)
        val now = LocalDateTime.now()
        for (id in targets) {
            val look = WidgetStore.look(context, id)
            val views = withContext(Dispatchers.Default) {
                val sizes = MusicWidgets.sizes(context, manager, id).associateWith {
                    val busy = making
                    build(context, brief, it, if (busy == null) cover(context, brief, it, look) else null, now, look, busy)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sizes.size > 1) {
                    RemoteViews(sizes.mapKeys { (size, _) -> SizeF(size.widthDp.toFloat(), size.heightDp.toFloat()) })
                } else {
                    sizes.values.first()
                }
            }
            synchronized(newest) { if (newest[id] == drawing) runCatching { manager.updateAppWidget(id, views) } }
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

    /** The widget stands still on [kind] while that mix is made, if it takes more than a moment. Without a widget only [make] is done. */
    suspend fun whileMaking(context: Context, kind: Soundtrack, make: suspend () -> Unit) = coroutineScope {
        val ring = launch {
            delay(RING_AFTER_MS)
            making = kind
            update(context)
        }
        try {
            make()
        } finally {
            ring.cancel()
            if (making != null) {
                making = null
                refresh(context)
            }
        }
    }

    /** What of Music for today is on it, as the page has it: with nothing heard yet ([brief] null) only what goes with the hour. */
    internal fun mixes(brief: ListeningBrief?): List<SoundtrackCard> =
        (if (brief == null) SoundtrackCard.AT_FIRST else SoundtrackCard.entries).filter { it.soundtrack != null }

    /**
     * The widget at one [size] in [look]; [brief] null: nothing heard yet. [cover]: the most played song's, at [coverPx]. [making]: it stands still on
     * this mix.
     */
    fun build(
        context: Context, brief: ListeningBrief?, size: MusicWidgets.Size, cover: Bitmap?, now: LocalDateTime = LocalDateTime.now(), look: WidgetLook = WidgetLook(),
        making: Soundtrack? = null,
    ): RemoteViews {
        val form = Form.of(size)
        val views = RemoteViews(context.packageName, R.layout.widget_listening)
        // Its words are as they are on the plain card: a time of day's colours are nearly as light, or as dark.
        val colours = WidgetColours.of(look.copy(colourful = false), null, WidgetWallpaper.colour(context), frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val paint = MusicWidgets.Paint(views, night)
        card(context, views, paint, colours, night, look, size, now)
        val mood = Mood.at(now.hour)
        fun fits(card: SoundtrackCard) = form != Form.SMALL || mixFits(context, card, mood, size)
        val busy = SoundtrackCard.entries.firstOrNull { making != null && it.soundtrack == making && fits(it) }
        views.setViewVisibility(R.id.listening_widget_faces, if (busy == null) View.VISIBLE else View.INVISIBLE)
        views.setViewVisibility(R.id.listening_widget_making, if (busy == null) View.GONE else View.VISIBLE)
        views.removeAllViews(R.id.listening_widget_making)
        if (busy != null) {
            // Over the faces, which are left as they are and come back where they were.
            views.addView(R.id.listening_widget_making, mix(context, busy, mood, size, colours, night, busy = true))
            return views
        }
        val faces = buildMap {
            put(0, listening(context, brief, size, cover, colours, night))
            for (card in mixes(brief).filter(::fits)) put(1 + card.ordinal, mix(context, card, mood, size, colours, night, busy = false))
        }
        // Drawn over what is there. From Android 12 a face is known by its number and drawn in its place, so the one that shows stays;
        // before, all of them go and it begins again with the first.
        views.removeAllViews(R.id.listening_widget_faces)
        for ((number, face) in faces) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) views.addStableView(R.id.listening_widget_faces, face, number)
            else views.addView(R.id.listening_widget_faces, face)
        }
        // One face alone would only blink, and TalkBack would lose its place.
        val touched = context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        views.setInt(R.id.listening_widget_faces, "setFlipInterval", if (faces.size > 1 && !touched) TURNS_MS else STANDS_MS)
        return views
    }

    /** The face that tells of Your listening. */
    private fun listening(context: Context, brief: ListeningBrief?, size: MusicWidgets.Size, cover: Bitmap?, colours: WidgetColours, night: Boolean): RemoteViews {
        val form = Form.of(size)
        val views = RemoteViews(context.packageName, if (form == Form.SMALL) R.layout.widget_listening_face_small else R.layout.widget_listening_face)
        val paint = MusicWidgets.Paint(views, night)
        paint.text(R.id.listening_widget_title, colours.text)
        paint.text(R.id.listening_widget_line, colours.text)
        views.setOnClickPendingIntent(
            R.id.listening_widget_box,
            PendingIntent.getActivity(context, 0, Intent(context, ListeningActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        val words = ListeningText(context.resources)
        val res = context.resources
        val time = brief?.let { words.length(it.summary.totalMs) }
        val song = brief?.summary?.songs?.firstOrNull()
        views.setContentDescription(R.id.listening_widget_box, res.getString(R.string.listening_title) + ". " + (brief?.line ?: res.getString(R.string.listening_empty_text)))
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
            val free = px(context, size.widthDp.toFloat()) - 2 * pad - 2 * px(context, NAME_GAP_DP) - icon
            views.setImageViewBitmap(R.id.listening_widget_bars, picture(context, bars, brief.now, (icon * if (large) LARGE_BARS else MEDIUM_BARS).roundToInt().coerceIn(1, maxOf(1, free)), icon))
        }

        val beside = cover?.takeIf { large }
        views.setViewVisibility(R.id.listening_widget_cover, if (beside == null) View.GONE else View.VISIBLE)
        beside?.let { views.setImageViewBitmap(R.id.listening_widget_cover, it) }
        val room = size.widthDp - 2 * side - if (beside == null) 0f else high * COVER + COVER_GAP_DP
        val title = when {
            brief == null -> res.getString(R.string.listening_empty_title).keepEnd()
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

    /** One cell high a mix's name is on one line, or it is not on the widget. */
    private fun mixFits(context: Context, card: SoundtrackCard, mood: Mood, size: MusicWidgets.Size): Boolean =
        fits(context, context.getString(card.name(mood)), size.widthDp - 2 * SMALL_SIDE_DP, SMALL_TITLE_DP, bold = true)

    /** The face of one of today's mixes: what it is called, what is in it, and its picture, which plays it; [busy]: that is being made. */
    private fun mix(context: Context, card: SoundtrackCard, mood: Mood, size: MusicWidgets.Size, colours: WidgetColours, night: Boolean, busy: Boolean): RemoteViews {
        val form = Form.of(size)
        val res = context.resources
        val name = res.getString(card.name(mood))
        val title = name.keepEnd()
        val today = res.getString(R.string.soundtrack_title)
        // The page, with the music first.
        val open = PendingIntent.getActivity(
            context, MIXES_REQUEST,
            PageAddress(PageAddress.Kind.LISTENING, bundleOf(ListeningFragment.KEY_MUSIC_FIRST to true)).intent(context, alone = true)
                .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (form == Form.SMALL) {
            val views = RemoteViews(context.packageName, R.layout.widget_listening_face_small)
            val paint = MusicWidgets.Paint(views, night)
            for ((id, text) in listOf(R.id.listening_widget_title to name, R.id.listening_widget_line to today)) {
                views.setTextViewText(id, text)
                paint.text(id, colours.text)
            }
            views.setOnClickPendingIntent(R.id.listening_widget_box, open)
            views.setContentDescription(R.id.listening_widget_box, "$today. $name")
            return views
        }
        val views = RemoteViews(context.packageName, R.layout.widget_listening_mix)
        val paint = MusicWidgets.Paint(views, night)
        val large = form == Form.LARGE
        val high = high(size)
        val side = high * if (large) LARGE_SIDE else MEDIUM_SIDE
        val pad = px(context, side)
        // 2x2 the picture is small: the corner around it plays too.
        val near = if (large) 0 else px(context, NEAR_DP)
        views.setViewPadding(R.id.listening_mix_box, if (large) pad else 0, if (large) pad else 0, pad, pad)
        views.setViewPadding(R.id.listening_mix_top_play, pad, pad, near, near)
        views.setViewPadding(R.id.listening_mix_foot, if (large) 0 else pad, 0, 0, 0)
        views.setOnClickPendingIntent(R.id.listening_mix_box, open)
        views.setContentDescription(R.id.listening_mix_box, "$today. $name")
        views.setViewVisibility(R.id.listening_mix_icon, if (large) View.VISIBLE else View.GONE)
        if (large) views.setImageViewBitmap(R.id.listening_mix_icon, appIcon(context, px(context, high * LARGE_ICON)))
        views.setViewVisibility(R.id.listening_mix_head, if (large) View.VISIBLE else View.INVISIBLE)

        // Its picture, where the other face has the cover.
        views.setViewVisibility(R.id.listening_mix_side_play, if (large) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.listening_mix_top_play, if (large) View.GONE else View.VISIBLE)
        val (cell, picture, ring) = if (large) Triple(R.id.listening_mix_side_play, R.id.listening_mix_side, R.id.listening_mix_side_making)
        else Triple(R.id.listening_mix_top_play, R.id.listening_mix_top, R.id.listening_mix_top_making)
        views.setImageViewBitmap(picture, SoundtrackArt.picture(card, mood, px(context, high * if (large) COVER else MEDIUM_ICON), COVER_CORNER, busy))
        views.setViewVisibility(ring, if (busy) View.VISIBLE else View.GONE)
        if (!busy) views.setOnClickPendingIntent(cell, play(context, checkNotNull(card.soundtrack), mood))
        views.setContentDescription(cell, res.getString(if (busy) R.string.soundtrack_making else R.string.soundtrack_play, name))

        val room = size.widthDp - 2 * side - if (large) high * COVER + COVER_GAP_DP else 0f
        views.setTextViewText(R.id.listening_mix_title, title)
        views.setTextViewTextSize(R.id.listening_mix_title, TypedValue.COMPLEX_UNIT_PX, fit(context, title, room, high * if (large) LARGE_TITLE else EMPTY_TITLE, 2))
        views.setTextViewText(R.id.listening_mix_line, if (large) res.getString(card.about).keepEnd() else today)
        views.setTextViewTextSize(R.id.listening_mix_line, TypedValue.COMPLEX_UNIT_PX, px(context, high * LABEL / LINE).toFloat())
        views.setTextViewTextSize(R.id.listening_mix_head, TypedValue.COMPLEX_UNIT_PX, px(context, high * NAME / LINE).toFloat())
        for (id in listOf(R.id.listening_mix_head, R.id.listening_mix_title, R.id.listening_mix_line)) paint.text(id, colours.text)
        return views
    }

    /** Its last word never stands alone on a line. */
    private fun String.keepEnd(): String = if (' ' in this) substringBeforeLast(' ') + '\u00A0' + substringAfterLast(' ') else this

    /** A tap on a mix's picture. */
    private fun play(context: Context, kind: Soundtrack, mood: Mood): PendingIntent = PendingIntent.getBroadcast(
        context, MIXES_REQUEST + 1 + kind.ordinal,
        Intent(context, DailyBriefReceiver::class.java).setAction(DailyBriefReceiver.PLAY).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra(DailyBriefReceiver.KIND, kind.name).putExtra(DailyBriefReceiver.MOOD, mood.name).putExtra(DailyBriefReceiver.FROM_WIDGET, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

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
        typeface = OneUiFont.of(if (bold) OneUiFont.SEMI_BOLD else OneUiFont.REGULAR)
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

    /** The hours at which the ground ([BriefHour]) or the mix for the time of day ([Mood]) changes. */
    private val HOURS = listOf(5, 11, 12, 17, 22)

    /** How long a face stands, and when there is only one. */
    private const val TURNS_MS = 8_000
    private const val STANDS_MS = 24 * 60 * 60 * 1000

    /** A mix that is there sooner needs no ring. */
    private const val RING_AFTER_MS = 300L

    /** What belongs to a small picture beyond its own two sides. */
    private const val NEAR_DP = 4f
    private const val MIXES_REQUEST = 4_720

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
