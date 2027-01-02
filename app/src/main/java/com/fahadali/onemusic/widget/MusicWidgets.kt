package com.fahadali.onemusic.widget

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.text.BidiFormatter
import android.util.SizeF
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.LayoutRes
import androidx.media3.common.Player
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.fahadali.onemusic.ui.shell.MainActivity
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import dev.oneuiproject.oneui.R as OneUiR

/**
 * Draws the home-screen music widgets: one [RemoteViews] per size the launcher may show a widget at (the cover screen's and the inner
 * screen's on a foldable; portrait and landscape), each in the [WidgetForm] for that size, with the widget's [WidgetLook] and the
 * last [NowPlaying].
 *
 * The frost, as One UI's own widgets have it: the root view is `@android:id/background` with no background of its own; it gets a
 * faint translucent colour ([WidgetColours.tint]), which One UI Home blurs the wallpaper behind (the providers' One UI metadata make
 * Home treat the widgets as its own and cut them to its capsule, its corner or the chosen [WidgetShape]), and a card over it
 * (`widget_surface`) brings the rest of the chosen opacity. Every colour is given for a light and a dark home screen at once (Android 12
 * and later), so the widget follows the phone's dark mode by itself.
 */
object MusicWidgets {

    /** The widget's provider (one, in every size). */
    val providers: List<Class<out MusicWidgetProvider>> = listOf(WideMusicWidget::class.java)

    /**
     * A size the launcher may show a widget at, in dp. From One UI Home also its name for the size ([oneUi], `semWidgetSize`; 0 on
     * another launcher) and the corner it gives widgets ([cornerDp], `semShapeRadius`; 0: the system's).
     */
    data class Size(val widthDp: Int, val heightDp: Int, val oneUi: Int = 0, val cornerDp: Float = 0f) {
        val form: WidgetForm get() = WidgetForm.of(oneUi, widthDp, heightDp)
        val measures: WidgetMeasures get() = measures(NowPlaying.UP_NEXT)

        /** With [queued] songs to come. */
        fun measures(queued: Int): WidgetMeasures = WidgetMeasures.of(form, widthDp, heightDp, queued)
    }

    /** The ids of every music widget on the home screen. */
    fun ids(context: Context, manager: AppWidgetManager = AppWidgetManager.getInstance(context)): IntArray =
        providers.flatMap { manager.getAppWidgetIds(ComponentName(context, it)).asList() }.toIntArray()

    /** Whether any widget on the home screen shows how far the song is (4x2 and up): only then are they redrawn as it plays. */
    fun anyShowsProgress(context: Context, manager: AppWidgetManager = AppWidgetManager.getInstance(context)): Boolean =
        ids(context, manager).any { id -> sizes(context, manager, id).any { it.form.showsProgress } }

    /**
     * Redraws [ids] (every music widget when null) with [state] and its cover. A cover that takes longer than a moment to load (a new
     * song's, from the network) is not waited for: the widgets are drawn at once without it, then again when it is there.
     */
    suspend fun update(context: Context, ids: IntArray? = null, state: NowPlaying = WidgetStore.nowPlaying(context)) {
        val manager = AppWidgetManager.getInstance(context)
        val targets = ids ?: ids(context, manager)
        if (targets.isEmpty()) return
        val queue = if (state.idle) emptyList() else {
            val rows = targets.filter { WidgetStore.look(context, it).showCover }.flatMap { sizes(context, manager, it) }.maxOfOrNull { rows(it, state) } ?: 0
            state.upNext.take(rows).mapNotNull { it.art }.distinct()
        }
        val covers = if (state.idle || state.artworkUrl.isNullOrBlank()) {
            emptySet()
        } else {
            targets.filter { id -> WidgetStore.look(context, id).let { it.showCover || it.colourful } }
                .flatMap { id -> WidgetStore.look(context, id).let { look -> sizes(context, manager, id).map { coverPx(context, it, state.upNext.size, full(look, it, state)) } } }
                .toSet()
        }
        val small = rowCoverPx(context)
        suspend fun loadAll() = coroutineScope {
            covers.forEach { launch { WidgetArt.load(context, state.artworkUrl, it.widthPx, it.heightPx, it.corner, strip = it.strip) } }
            queue.forEach { launch { WidgetArt.load(context, it, small, small, ROW_COVER_CORNER, keepColour = false) } }
        }
        if (covers.size + queue.size > 0) coroutineScope {
            val loading = launch { loadAll() }
            // The last song's cover can stand a moment more, to slide away when the new one is there: then the name changes at once.
            val standing = if (slides()) turns.standing(state) else null
            if (withTimeoutOrNull(if (standing != null) READY_ART_MS else QUICK_ART_MS) { loading.join() } != null) return@coroutineScope
            if (standing != null) {
                updateNow(context, state, targets, standing = standing)
                if (withTimeoutOrNull(STANDING_MS) { loading.join() } != null) return@coroutineScope
            }
            // In the last song's colour meanwhile.
            updateNow(context, state, targets, colour = WidgetArt.lastColour)
        }
        updateNow(context, state, targets)
        // The next song's too, so that it is there when it is asked for.
        val next = state.upNext.firstOrNull()?.art
        if (slides() && state.playing && covers.isNotEmpty() && next != null && next != state.artworkUrl) {
            context.graph.appScope.launch {
                covers.forEach { WidgetArt.load(context, next, it.widthPx, it.heightPx, it.corner, keepColour = false, strip = it.strip) }
            }
        }
    }

    private val turns = CoverTurns()

    /** Draws the widgets once more when a cover has slid, without the one that left. */
    private var settling: Job? = null

    /** From Android 12 a part of a widget that is drawn again stays what it is, so a slide goes on; and not with the phone's animations off. */
    private fun slides(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ValueAnimator.areAnimatorsEnabled()

    private fun settle(context: Context, turn: CoverTurns.Turn) {
        settling?.cancel()
        val app = context.applicationContext
        settling = app.graph.appScope.launch {
            delay(SETTLED_MS)
            if (turns.settled(turn)) updateNow(app, WidgetStore.nowPlaying(app))
        }
    }

    /**
     * Redraws [ids] (every music widget when null) with [state] at once, with the covers already loaded (none are loaded); one that is
     * not there yet leaves the card [colour], or is stood in for by the one at [standing].
     */
    fun updateNow(context: Context, state: NowPlaying, ids: IntArray? = null, colour: Int? = null, standing: String? = null) {
        val manager = AppWidgetManager.getInstance(context)
        val turn = if (standing != null) null else turns.to(state, slides())
        val wallpaper = WidgetWallpaper.colour(context)
        for (id in ids ?: ids(context, manager)) {
            val sizes = sizes(context, manager, id)
            val look = WidgetStore.look(context, id)
            fun cover(url: String?, size: Size) = cachedCover(context, url, size, state.upNext.size, full(look, size, state))
            val views = views(context, state, look, sizes, wallpaper, colour, slide = { size -> turn?.let { Slide(it.number, it.back, cover(it.from, size)?.bitmap) } }) { size ->
                cover(standing ?: state.artworkUrl, size)
            }
            runCatching { manager.updateAppWidget(id, views) }
        }
        if (turn != null) settle(context, turn)
    }

    /**
     * The widget's views for every size in [sizes]: one layout per size on Android 12 and later (the launcher picks as it shows the
     * widget), the size of the current orientation before.
     */
    fun views(context: Context, state: NowPlaying, look: WidgetLook, sizes: List<Size>, wallpaper: Int? = null, colour: Int? = null, slide: (Size) -> Slide? = { null }, art: (Size) -> WidgetArt.Art?): RemoteViews {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sizes.size > 1) {
            return RemoteViews(sizes.associate { size -> SizeF(size.widthDp.toFloat(), size.heightDp.toFloat()) to build(context, state, look, size, art(size), wallpaper, colour, slide(size)) })
        }
        val size = sizes.first()
        return build(context, state, look, size, art(size), wallpaper, colour, slide(size))
    }

    /**
     * The sizes widget [id] may be shown at: the launcher's list (Android 12 and later), else portrait (narrowest, tallest) or
     * landscape (widest, shortest) for the current orientation; the size it is placed at ([DEFAULT_SIZE]) when the launcher has not
     * said.
     */
    fun sizes(context: Context, manager: AppWidgetManager, id: Int): List<Size> {
        val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull() ?: Bundle.EMPTY
        return sizes(context, options, DEFAULT_SIZE)
    }

    fun sizes(context: Context, options: Bundle, fallback: Size): List<Size> {
        val oneUi = options.getInt(OPTION_ONE_UI_SIZE)
        val corner = options.getFloat(OPTION_ONE_UI_CORNER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val listed = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            if (!listed.isNullOrEmpty()) return listed.map { Size(it.width.roundToInt(), it.height.roundToInt(), oneUi, corner) }.distinct()
        }
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (minW <= 0 || minH <= 0) return listOf(fallback)
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return listOf(if (landscape) Size(maxOf(minW, maxW), minH, oneUi, corner) else Size(minW, maxOf(minH, maxH), oneUi, corner))
    }

    /** The size the widget is placed at (4x2) on One UI's home screen, for when the launcher has not said. */
    val DEFAULT_SIZE = Size(350, 170)

    /** [form]'s layout. */
    @LayoutRes
    fun layoutOf(form: WidgetForm): Int = when (form) {
        WidgetForm.SMALL -> R.layout.widget_music_small
        WidgetForm.PILL -> R.layout.widget_music_pill
        WidgetForm.WIDE -> R.layout.widget_music_wide
        WidgetForm.LARGE -> R.layout.widget_music_large
    }

    /** A cover's box: its size in px, its corner radius as a share of its short side, and the share of its height that is the frosted foot. */
    data class Cover(val widthPx: Int, val heightPx: Int, val corner: Float, val strip: Float = 0f)

    /** The cover slides in, [back] from the left, and [from] leaves before it. Drawn again under the same [number] it goes on. */
    class Slide(val number: Int, val back: Boolean, val from: Bitmap?)

    /** Whether the widget is all cover at [size]: a 2x2 set to it, with a song. */
    fun full(look: WidgetLook, size: Size, state: NowPlaying): Boolean = look.fullCover && look.showCover && size.form == WidgetForm.SMALL && !state.idle

    /** How many of the queue's next songs the widget lists at [size]. Before Android 12 the cover keeps the layout's size. */
    fun rows(size: Size, state: NowPlaying): Int = when {
        size.form != WidgetForm.LARGE || state.idle -> 0
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> minOf(WidgetForm.largeRows(size.heightDp), state.upNext.size)
        else -> minOf(WidgetForm.largeRows(size.heightDp, LAYOUT_COVER_DP), state.upNext.size)
    }

    /** The side of the small cover beside a song of the queue. */
    private fun rowCoverPx(context: Context): Int = (ROW_COVER_DP * context.resources.displayMetrics.density).roundToInt()

    /** The cover's box at [size], with [queued] songs to come: a circle in the bar, a rounded square in the others, all of it where it is [full]. */
    fun coverPx(context: Context, size: Size, queued: Int = NowPlaying.UP_NEXT, full: Boolean = false): Cover {
        if (full) {
            val d = context.resources.displayMetrics.density
            val strip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) WidgetMeasures.full(size.widthDp, size.heightDp).strip else LAYOUT_STRIP_DP
            return Cover(
                (size.widthDp * d).roundToInt().coerceAtLeast(1), (size.heightDp * d).roundToInt().coerceAtLeast(1),
                // One UI Home cuts the widget to its corners itself.
                corner = if (size.oneUi != 0) 0f else cornerDp(context, size) / minOf(size.widthDp, size.heightDp),
                strip = (strip / size.heightDp).coerceIn(0f, 1f),
            )
        }
        val m = size.measures(queued)
        val side = (m.cover * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        return Cover(side, side, (m.coverRadius / m.cover).coerceIn(0f, 0.5f))
    }

    /** [url]'s cover for [size] if it is already loaded. */
    fun cachedCover(context: Context, url: String?, size: Size, queued: Int = NowPlaying.UP_NEXT, full: Boolean = false): WidgetArt.Art? =
        coverPx(context, size, queued, full).let { WidgetArt.cached(url, it.widthPx, it.heightPx, it.corner, it.strip) }

    /** [url]'s cover for [size], loaded if it is not yet. */
    suspend fun loadCover(context: Context, url: String?, size: Size, queued: Int = NowPlaying.UP_NEXT, full: Boolean = false): WidgetArt.Art? =
        coverPx(context, size, queued, full).let { WidgetArt.load(context, url, it.widthPx, it.heightPx, it.corner, strip = it.strip) }

    /**
     * One layout: [state] in [look] at [size], with the cover [art] (null: none, or not loaded; the card is [colour] then, if given), on
     * a wallpaper that is mostly [wallpaper]. The cover comes in by [slide], if it is another song's.
     */
    fun build(context: Context, state: NowPlaying, look: WidgetLook, size: Size, art: WidgetArt.Art?, wallpaper: Int? = null, colour: Int? = null, slide: Slide? = null): RemoteViews {
        val form = size.form
        val song = if (state.idle) null else art?.colour ?: colour
        val full = full(look, size, state)
        val colours = WidgetColours.of(look, song, wallpaper, frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            .let { own -> art?.strip?.takeIf { full }?.let(own::on) ?: own }
        val v = RemoteViews(context.packageName, if (full) R.layout.widget_music_full else layoutOf(form))
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val paint = Paint(v, night)
        val cover = art?.bitmap?.takeIf { look.showCover && !state.idle }
        val coverShown = look.showCover && (form != WidgetForm.PILL || WidgetForm.pillShowsCover(size.widthDp, size.heightDp))
        val measures = if (full) WidgetMeasures.full(size.widthDp, size.heightDp) else size.measures(if (state.idle) 0 else state.upNext.size)
        if (full) measureFull(v, measures) else measure(v, form, measures, coverShown)

        // The frost: the root's faint colour (One UI Home blurs the wallpaper behind it) and the card over it.
        paint.color(android.R.id.background, "setBackgroundColor", colours.tint)
        v.setViewVisibility(R.id.widget_surface, if (colours.surfaceAlpha > 0) View.VISIBLE else View.GONE)
        v.setImageViewResource(R.id.widget_surface, if (size.oneUi != 0) R.drawable.widget_surface_square else R.drawable.widget_surface)
        paint.tint(R.id.widget_surface, colours.surface)
        v.setInt(R.id.widget_surface, "setImageAlpha", colours.surfaceAlpha)
        if (form == WidgetForm.SMALL && size.oneUi != 0) look.shape.tellHome(v, android.R.id.background, cornerDp(context, size))

        // A tap anywhere but the buttons opens Now Playing.
        val open = if (state.idle) openApp(context) else context.graph.playbackDependencies.sessionActivity(context)
        v.setOnClickPendingIntent(android.R.id.background, open)

        if (form == WidgetForm.PILL) {
            // The song and its artist are one line; without the cover beside it there is room for the title alone, over the buttons.
            v.setTextViewText(R.id.widget_title, if (coverShown) line(context, state) else title(context, state))
            v.setInt(R.id.widget_line, "setGravity", Gravity.CENTER_VERTICAL or if (coverShown) Gravity.START else Gravity.CENTER_HORIZONTAL)
        } else {
            v.setTextViewText(R.id.widget_title, title(context, state))
        }
        if (form != WidgetForm.PILL && !full) {
            v.setTextViewText(R.id.widget_artist, if (state.idle) context.getString(R.string.widget_idle_subtitle) else state.artist)
            // With nothing playing a small one has room for one line said whole.
            v.setViewVisibility(R.id.widget_artist, if (if (state.idle) form.showsProgress else state.artist.isNotBlank()) View.VISIBLE else View.GONE)
            paint.text(R.id.widget_artist, colours.secondary)
        }
        paint.text(R.id.widget_title, colours.text)

        // The cover.
        v.setViewVisibility(R.id.widget_cover_box, if (coverShown) View.VISIBLE else View.GONE)
        if (full) {
            // Without a picture the card shows, with the empty box's glyph over the title.
            v.setViewVisibility(R.id.widget_cover, if (cover != null) View.VISIBLE else View.GONE)
            v.setViewVisibility(R.id.widget_cover_empty, if (cover != null) View.GONE else View.VISIBLE)
            if (cover != null) v.setImageViewBitmap(R.id.widget_cover, cover) else paint.tint(R.id.widget_cover_empty, colours.secondary)
        } else if (cover != null) {
            v.setImageViewBitmap(R.id.widget_cover, cover)
            // No tint on the picture (a transparent filter draws it as it is; the layout's tint is for the empty box's glyph).
            v.setInt(R.id.widget_cover, "setColorFilter", 0)
        } else {
            v.setImageViewResource(
                R.id.widget_cover,
                if (form == WidgetForm.LARGE) R.drawable.widget_cover_placeholder_large else R.drawable.widget_cover_placeholder,
            )
            paint.tint(R.id.widget_cover, colours.secondary)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val slid = slide?.takeIf { cover != null }
            v.removeAllViews(R.id.widget_cover_slide)
            if (slid != null) {
                val both = RemoteViews(context.packageName, if (slid.back) R.layout.widget_cover_slide_back else R.layout.widget_cover_slide_next)
                both.setImageViewBitmap(R.id.widget_slide_from, slid.from)
                both.setImageViewBitmap(R.id.widget_slide_to, cover)
                v.addStableView(R.id.widget_cover_slide, both, slid.number)
            }
            v.setViewVisibility(R.id.widget_cover_slide, if (slid != null) View.VISIBLE else View.GONE)
            if (slid != null) v.setViewVisibility(R.id.widget_cover, View.INVISIBLE) else if (!full) v.setViewVisibility(R.id.widget_cover, View.VISIBLE)
        }
        // The empty box in the card's own colour; under a picture nothing, or it would show past the picture's corners.
        if (!full) paint.backgroundTint(R.id.widget_cover_box, if (cover != null) WidgetColours.Shade(0, 0) else colours.coverFill)
        v.setOnClickPendingIntent(R.id.widget_cover_box, open)
        v.setContentDescription(R.id.widget_cover_box, if (state.idle) context.getString(R.string.widget_open_app) else context.getString(R.string.widget_cover, state.title))

        // Play / pause: with nothing playing it picks up the last queue. On its disc (all but the bar) in the card's own colour.
        v.setImageViewResource(R.id.widget_play_glyph, if (state.playing) OneUiR.drawable.ic_oui_control_pause else OneUiR.drawable.ic_oui_control_play)
        button(context, v, R.id.widget_play, WidgetActionReceiver.ACTION_PLAY_PAUSE, if (state.playing) R.string.mini_player_pause else R.string.mini_player_play)
        if (measures.disc > 0f) {
            paint.tint(R.id.widget_play_disc, colours.icon)
            paint.tint(R.id.widget_play_glyph, colours.onIcon)
        } else {
            paint.tint(R.id.widget_play_glyph, colours.icon)
        }

        // Previous and next: there with nothing playing too, so the row keeps its shape, but faint.
        button(context, v, R.id.widget_prev, WidgetActionReceiver.ACTION_PREVIOUS, R.string.mini_player_previous)
        button(context, v, R.id.widget_next, WidgetActionReceiver.ACTION_NEXT, R.string.mini_player_next)
        paint.tint(R.id.widget_prev_glyph, colours.icon)
        paint.tint(R.id.widget_next_glyph, colours.icon)
        v.setInt(R.id.widget_prev_glyph, "setImageAlpha", if (state.idle) DISABLED_ALPHA else OPAQUE_ALPHA)
        v.setInt(R.id.widget_next_glyph, "setImageAlpha", if (state.hasNext) OPAQUE_ALPHA else DISABLED_ALPHA)

        if (form == WidgetForm.PILL) {
            val shown = if (measures.five) View.VISIBLE else View.GONE
            v.setViewVisibility(R.id.widget_shuffle, shown)
            v.setViewVisibility(R.id.widget_repeat, shown)
            v.setImageViewResource(R.id.widget_shuffle_glyph, if (state.shuffle) OneUiR.drawable.ic_oui_shuffle else OneUiR.drawable.ic_oui_shuffle_off)
            v.setImageViewResource(
                R.id.widget_repeat_glyph,
                when (state.repeat) {
                    Player.REPEAT_MODE_ALL -> OneUiR.drawable.ic_oui_repeat_all
                    Player.REPEAT_MODE_ONE -> OneUiR.drawable.ic_oui_repeat_1
                    else -> OneUiR.drawable.ic_oui_repeat_off
                },
            )
            button(context, v, R.id.widget_shuffle, WidgetActionReceiver.ACTION_SHUFFLE, if (state.shuffle) R.string.widget_shuffle_on else R.string.widget_shuffle_off)
            button(
                context, v, R.id.widget_repeat, WidgetActionReceiver.ACTION_REPEAT,
                when (state.repeat) {
                    Player.REPEAT_MODE_ALL -> R.string.widget_repeat_all
                    Player.REPEAT_MODE_ONE -> R.string.widget_repeat_one
                    else -> R.string.widget_repeat_off
                },
            )
            for ((id, on) in listOf(R.id.widget_shuffle_glyph to state.shuffle, R.id.widget_repeat_glyph to (state.repeat != Player.REPEAT_MODE_OFF))) {
                paint.tint(id, colours.icon)
                v.setInt(id, "setImageAlpha", if (on && !state.idle) OPAQUE_ALPHA else OFF_ALPHA)
            }
        }

        if (form.showsProgress) {
            // Favourite and Queue. A song that cannot be one of the favourites leaves the heart's place empty.
            v.setViewVisibility(R.id.widget_like, if (!measures.five) View.GONE else if (!state.idle && state.canLike) View.VISIBLE else View.INVISIBLE)
            v.setViewVisibility(R.id.widget_queue, if (!measures.five) View.GONE else if (state.idle) View.INVISIBLE else View.VISIBLE)
            v.setImageViewResource(R.id.widget_like_glyph, if (state.liked) OneUiR.drawable.ic_oui_heart else OneUiR.drawable.ic_oui_heart_outline)
            paint.tint(R.id.widget_like_glyph, colours.icon)
            paint.tint(R.id.widget_queue_glyph, colours.icon)
            button(context, v, R.id.widget_like, WidgetActionReceiver.ACTION_LIKE, if (state.liked) R.string.now_playing_unfavourite else R.string.now_playing_favourite)
            v.setOnClickPendingIntent(R.id.widget_queue, openQueue(context))

            // The progress line: where the song was at the last update (they come every few seconds while it plays).
            v.setViewVisibility(R.id.widget_progress, if (state.idle) View.INVISIBLE else View.VISIBLE)
            v.setProgressBar(R.id.widget_progress, NowPlaying.PROGRESS_MAX, state.progress, false)
            paint.progress(R.id.widget_progress, colours.icon, colours.track)
        }

        if (form == WidgetForm.LARGE) {
            val rows = state.upNext.take(rows(size, state))
            v.setViewVisibility(R.id.widget_up_next, if (rows.isEmpty()) View.GONE else View.VISIBLE)
            paint.text(R.id.widget_up_next_label, colours.secondary)
            v.removeAllViews(R.id.widget_up_next_rows)
            rows.forEachIndexed { i, next -> v.addView(R.id.widget_up_next_rows, row(context, next, i, colours, night, look.showCover)) }
        }
        return v
    }

    /** A song of the queue, [place] after the one playing; a tap plays it. */
    private fun row(context: Context, next: NowPlaying.Line, place: Int, colours: WidgetColours, night: Boolean, withCover: Boolean): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_music_row)
        val paint = Paint(v, night)
        v.setOnClickPendingIntent(R.id.widget_row, WidgetActionReceiver.pendingIntent(context, WidgetActionReceiver.ACTIONS_UP_NEXT[place]))
        v.setTextViewText(R.id.widget_row_title, next.title)
        v.setTextViewText(R.id.widget_row_artist, next.artist)
        v.setViewVisibility(R.id.widget_row_artist, if (next.artist.isBlank()) View.GONE else View.VISIBLE)
        paint.text(R.id.widget_row_title, colours.text)
        paint.text(R.id.widget_row_artist, colours.secondary)
        v.setViewVisibility(R.id.widget_row_cover, if (withCover) View.VISIBLE else View.GONE)
        val side = rowCoverPx(context)
        val cover = if (withCover) WidgetArt.cached(next.art, side, side, ROW_COVER_CORNER) else null
        if (cover != null) {
            v.setImageViewBitmap(R.id.widget_row_cover, cover.bitmap)
            v.setInt(R.id.widget_row_cover, "setColorFilter", 0)
        } else {
            v.setImageViewResource(R.id.widget_row_cover, R.drawable.widget_cover_placeholder)
            paint.tint(R.id.widget_row_cover, colours.secondary)
        }
        paint.backgroundTint(R.id.widget_row_cover, if (cover != null) WidgetColours.Shade(0, 0) else colours.coverFill)
        return v
    }

    private fun title(context: Context, state: NowPlaying): String = if (state.idle) context.getString(R.string.widget_idle_title) else state.title

    /** The song and who it is by, each kept in its own direction. */
    private fun line(context: Context, state: NowPlaying): String {
        if (state.idle || state.artist.isBlank()) return title(context, state)
        val own = BidiFormatter.getInstance()
        return context.getString(R.string.widget_song_line, own.unicodeWrap(state.title), own.unicodeWrap(state.artist))
    }

    /** The corner the home screen gives the widget, in dp. */
    fun cornerDp(context: Context, size: Size): Float =
        if (size.cornerDp > 0f) size.cornerDp else context.resources.getDimension(R.dimen.widget_radius) / context.resources.displayMetrics.density

    private fun button(context: Context, v: RemoteViews, id: Int, action: String, label: Int) {
        v.setOnClickPendingIntent(id, WidgetActionReceiver.pendingIntent(context, action))
        v.setContentDescription(id, context.getString(label))
    }

    /** The same for the 2x2 that is all cover. */
    private fun measureFull(v: RemoteViews, m: WidgetMeasures) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val dp = TypedValue.COMPLEX_UNIT_DIP
        for ((id, side) in listOf(
            R.id.widget_play to m.row, R.id.widget_play_disc to m.disc, R.id.widget_play_glyph to m.playGlyph,
            R.id.widget_prev_glyph to m.glyph, R.id.widget_next_glyph to m.glyph,
        )) {
            v.setViewLayoutWidth(id, side, dp)
            v.setViewLayoutHeight(id, side, dp)
        }
        v.setTextViewTextSize(R.id.widget_title, dp, m.title)
        v.setViewLayoutHeight(R.id.widget_title, m.titleLine, dp)
        v.setViewLayoutHeight(R.id.widget_transport, m.row, dp)
        v.setViewLayoutHeight(R.id.widget_column, m.strip, dp)
        v.setViewLayoutMargin(R.id.widget_title, RemoteViews.MARGIN_TOP, m.top, dp)
        v.setViewLayoutMargin(R.id.widget_title, RemoteViews.MARGIN_START, m.start, dp)
        v.setViewLayoutMargin(R.id.widget_title, RemoteViews.MARGIN_END, m.end, dp)
        v.setViewLayoutMargin(R.id.widget_prev_glyph, RemoteViews.MARGIN_LEFT, m.start, dp)
        v.setViewLayoutMargin(R.id.widget_next_glyph, RemoteViews.MARGIN_RIGHT, m.end, dp)
    }

    /** Gives [form]'s parts their sizes (Android 12 and later; before, the layouts' own). */
    private fun measure(v: RemoteViews, form: WidgetForm, m: WidgetMeasures, coverShown: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val dp = TypedValue.COMPLEX_UNIT_DIP
        fun square(id: Int, side: Float) {
            v.setViewLayoutWidth(id, side, dp)
            v.setViewLayoutHeight(id, side, dp)
        }
        square(R.id.widget_cover_box, m.cover)
        v.setTextViewTextSize(R.id.widget_title, dp, m.title)
        if (form != WidgetForm.PILL) {
            v.setTextViewTextSize(R.id.widget_artist, dp, m.artist)
            v.setViewLayoutHeight(R.id.widget_transport, m.row, dp)
        }
        // Play's disc stands in the middle of its button, which is as high as the row.
        if (m.disc > 0f) {
            square(R.id.widget_play, m.row)
            square(R.id.widget_play_disc, m.disc)
        }
        square(R.id.widget_play_glyph, m.playGlyph)
        square(R.id.widget_prev_glyph, m.glyph)
        square(R.id.widget_next_glyph, m.glyph)
        // The two outside the three in the middle: each one's button and glyph, and the side of it that is the row's end.
        val outer = when (form) {
            WidgetForm.SMALL -> emptyList()
            WidgetForm.PILL -> listOf(
                Triple(R.id.widget_shuffle, R.id.widget_shuffle_glyph, RemoteViews.MARGIN_LEFT),
                Triple(R.id.widget_repeat, R.id.widget_repeat_glyph, RemoteViews.MARGIN_RIGHT),
            )
            else -> listOf(
                Triple(R.id.widget_like, R.id.widget_like_glyph, RemoteViews.MARGIN_LEFT),
                Triple(R.id.widget_queue, R.id.widget_queue_glyph, RemoteViews.MARGIN_RIGHT),
            )
        }
        for ((button, glyph, end) in outer) {
            v.setViewLayoutWidth(button, m.outer, dp)
            square(glyph, m.outerGlyph)
            v.setViewLayoutMargin(glyph, end, m.outerInset, dp)
        }
        when (form) {
            WidgetForm.SMALL -> {
                v.setViewLayoutMargin(R.id.widget_cover_box, RemoteViews.MARGIN_TOP, m.top, dp)
                v.setViewLayoutHeight(R.id.widget_title, m.titleLine, dp)
                v.setViewLayoutHeight(R.id.widget_artist, m.artistLine, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_TOP, m.gap, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_START, m.start, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_END, m.end, dp)
                // The buttons go on to the widget's sides for the finger; their glyphs keep in.
                v.setViewLayoutMargin(R.id.widget_prev_glyph, RemoteViews.MARGIN_LEFT, m.start, dp)
                v.setViewLayoutMargin(R.id.widget_next_glyph, RemoteViews.MARGIN_RIGHT, m.end, dp)
                v.setViewLayoutMargin(R.id.widget_transport, RemoteViews.MARGIN_BOTTOM, m.bottom, dp)
            }
            WidgetForm.PILL -> {
                v.setViewLayoutMargin(R.id.widget_cover_box, RemoteViews.MARGIN_START, m.start, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_START, if (coverShown) m.gap else m.end, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_END, m.end, dp)
                v.setViewLayoutHeight(R.id.widget_line, m.titleLine, dp)
                v.setViewLayoutMargin(R.id.widget_line, RemoteViews.MARGIN_TOP, m.top, dp)
                v.setViewLayoutMargin(R.id.widget_line, RemoteViews.MARGIN_START, if (coverShown) m.titleInset else 0f, dp)
                v.setViewLayoutMargin(R.id.widget_play_glyph, RemoteViews.MARGIN_TOP, m.drop(m.playGlyph), dp)
                for (id in intArrayOf(R.id.widget_prev_glyph, R.id.widget_next_glyph)) v.setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, m.drop(m.glyph), dp)
                for ((_, glyph) in outer) v.setViewLayoutMargin(glyph, RemoteViews.MARGIN_TOP, m.drop(m.outerGlyph), dp)
            }
            WidgetForm.WIDE -> {
                v.setViewLayoutMargin(R.id.widget_cover_box, RemoteViews.MARGIN_START, m.start, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_START, if (coverShown) m.gap else m.end, dp)
                v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_END, m.end, dp)
            }
            WidgetForm.LARGE -> v.setViewLayoutMargin(R.id.widget_column, RemoteViews.MARGIN_START, if (coverShown) m.gap else 0f, dp)
        }
    }

    /** The app, as its icon opens it. */
    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN_APP,
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The queue page, over the main screen. */
    private fun openQueue(context: Context): PendingIntent = PendingIntent.getActivities(
        context,
        REQUEST_OPEN_QUEUE,
        arrayOf(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            Intent(context, QueueActivity::class.java),
        ),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Sets colours on a [RemoteViews]: both of a [WidgetColours.Shade]'s values on Android 12 and later (the launcher picks by the
     * home screen's dark mode), the one for [night] before.
     */
    internal class Paint(private val v: RemoteViews, private val night: Boolean) {
        fun color(id: Int, method: String, shade: WidgetColours.Shade) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) v.setColorInt(id, method, shade.light, shade.dark)
            else v.setInt(id, method, shade.pick(night))
        }

        fun text(id: Int, shade: WidgetColours.Shade) = color(id, "setTextColor", shade)

        fun tint(id: Int, shade: WidgetColours.Shade) = color(id, "setColorFilter", shade)

        /** A tint on the view's own background, which keeps its shape (Android 12 and later; before, the layout's colour stays). */
        fun backgroundTint(id: Int, shade: WidgetColours.Shade) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            v.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(shade.light), ColorStateList.valueOf(shade.dark))
        }

        fun progress(id: Int, fill: WidgetColours.Shade, track: WidgetColours.Shade) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            v.setColorStateList(id, "setProgressTintList", ColorStateList.valueOf(fill.light), ColorStateList.valueOf(fill.dark))
            v.setColorStateList(id, "setProgressBackgroundTintList", ColorStateList.valueOf(track.light), ColorStateList.valueOf(track.dark))
        }
    }

    /** The strip's height in the full cover's layout, which is what it has before Android 12. */
    private const val LAYOUT_STRIP_DP = 64f

    /** How long a redraw waits for its cover before drawing without it. */
    private const val QUICK_ART_MS = 600L

    /** The same where the last song's cover can stand in: time for one that is on the phone already. */
    private const val READY_ART_MS = 120L

    /** How long after that the last song's cover stands in for a new one that is still on its way. */
    private const val STANDING_MS = 1_500L

    /** A slide takes 400 ms (res/anim/widget_cover_in_next.xml), and the home screen a moment to begin it. */
    private const val SETTLED_MS = 1_000L

    /** One UI Home's name for a widget's size, in the options it gives it. */
    private const val OPTION_ONE_UI_SIZE = "semWidgetSize"

    /** And the corner it gives it, in dp. */
    private const val OPTION_ONE_UI_CORNER = "semShapeRadius"

    /** A song of the queue: its cover's side in dp and its corners, as a share of it; and the big cover's side in the layout. */
    private const val ROW_COVER_DP = 36
    private const val ROW_COVER_CORNER = 0.2f
    private const val LAYOUT_COVER_DP = 120f
    private const val OPAQUE_ALPHA = 255
    private const val DISABLED_ALPHA = 97

    /** Shuffle and Repeat while they are off. */
    private const val OFF_ALPHA = 160
    private const val REQUEST_OPEN_APP = 300
    private const val REQUEST_OPEN_QUEUE = 301
}
