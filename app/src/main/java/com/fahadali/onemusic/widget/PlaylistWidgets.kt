package com.fahadali.onemusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.shelf.LivePins
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import dev.oneuiproject.oneui.R as OneUiR
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The playlist widget: covers of what the listener comes back to ([PlaylistTile]) on the same frosted card as the music widget
 * ([WidgetColours]; its own theme and opacity, and the colour of the song or of the list). How many show follows the size it is given
 * ([PlaylistGrid]); which ones, the listener can pick ([WidgetStore.picked]).
 *
 * Every cover has a play button that says what it does: a tap plays the list, a turning ring stands there until it does, and then the button
 * is Pause. The name under it opens the list's page. When there are more lists than fit, the last place turns to the next ones. Where there
 * is room for it, a bar at the foot has the song with previous, play and next, or the way back into the music; it is there with nothing in
 * the player as well, so the first tap moves nothing.
 */
object PlaylistWidgets {

    /** What the widget shows of the player, and which list was tapped and is not playing yet. */
    data class Scene(
        val playing: NowPlaying = NowPlaying.EMPTY,
        val starting: String? = null,
        /** How many times "More" was tapped. */
        val page: Int = 0,
        /** The colour the card takes; null: One UI's own. */
        val colour: Int? = null,
        /** A tap starts a list shuffled ([WidgetLook.shuffle]). */
        val shuffle: Boolean = false,
    )

    /** The lists there are: those a widget shows [byItself], and every one of the listener's [own]. */
    data class Lists(val byItself: List<PlaylistTile>, val own: List<PlaylistTile> = emptyList()) {
        /** What a widget with these [picked] shows. */
        fun on(picked: List<PlaylistTile>?): List<PlaylistTile> = PlaylistTile.shown(picked, byItself, own)

        /** Those of [picked] that there still are; none: the widget chooses by itself. */
        fun left(picked: List<PlaylistTile>?): List<PlaylistTile> = PlaylistTile.left(picked, byItself, own)
    }

    fun ids(context: Context, manager: AppWidgetManager = AppWidgetManager.getInstance(context)): IntArray =
        manager.getAppWidgetIds(ComponentName(context, PlaylistWidget::class.java))

    fun isOne(context: Context, id: Int): Boolean =
        AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className == PlaylistWidget::class.java.name

    /** The lists as they change: a pin, a playlist made or renamed, the first favourite. */
    fun lists(context: Context): Flow<Lists> {
        val app = context.applicationContext
        val graph = app.graph
        val title = app.getString(R.string.tab_favorites)
        val lists = graph.userLists
        val pins = LivePins.of(graph.pins.all, graph.librarySource.state, lists.playlists, graph.settings.flow(Keys.FOLDERS_AS_TREE)) { "" }
        return combine(pins, lists.favourites, lists.playlists) { pinned, liked, own ->
            Lists(PlaylistTile.of(pinned, liked.orEmpty(), own.orEmpty(), title), own.orEmpty().map(PlaylistTile::of))
        }.distinctUntilChanged()
    }

    /** Every list a widget can be given, those it would show by itself first, then the account's on YouTube Music. */
    suspend fun choices(context: Context): List<PlaylistTile> {
        val graph = context.applicationContext.graph
        graph.userLists.load()
        val here = lists(context).first()
        val account = graph.onlineLibrary.state.value.playlists.map { PlaylistTile(it.browseId, it.title, it.thumbnailUrl, online = true) }
        return (here.byItself + here.own + account).distinctBy { it.key }
    }

    private val following = AtomicBoolean()

    /**
     * From the first playlist widget on, for as long as the app runs: drawn again as pins and playlists change, and with the wallpaper.
     * Without one on the home screen nothing is read.
     */
    fun follow(context: Context) {
        val app = context.applicationContext
        if (ids(app).isEmpty() || !following.compareAndSet(false, true)) return
        val wallpaper = callbackFlow {
            val unwatch = WidgetWallpaper.watch(app) { trySend(Unit) }
            awaitClose(unwatch)
        }.onStart { emit(Unit) }
        app.graph.appScope.launch {
            app.graph.userLists.load()
            combine(lists(app), wallpaper) { lists, _ -> lists }.collectLatest { update(app, lists = it) }
        }
    }

    /** The list tapped last, until it plays or can't be played. */
    @Volatile
    private var starting: String? = null

    /** [key] was tapped: its ring turns until [startingOver]. */
    suspend fun setStarting(context: Context, key: String) {
        starting = key
        update(context)
    }

    /** [key] plays now, or can't; another tapped since keeps its ring. */
    suspend fun startingOver(context: Context, key: String) {
        if (starting != key) return
        starting = null
        update(context)
    }

    /** What of the player the widgets were last drawn with: the seconds passing by change nothing here. */
    @Volatile
    private var drawn: Any? = null

    /** The player changed: drawn again if that shows. */
    suspend fun playerChanged(context: Context, state: NowPlaying) {
        if (ids(context).isEmpty() || shownOf(state) == drawn) return
        update(context)
    }

    private fun shownOf(state: NowPlaying) = listOf(state.mediaId, state.title, state.artist, state.artworkUrl, state.playing, state.hasNext, state.from)

    /** Each widget's latest drawing: one that waited for a cover meanwhile leaves the widget to it. */
    private val turns = ConcurrentHashMap<Int, Int>()

    /** Draws [ids] (every playlist widget when null) with the lists, the player and the page there are now, and their covers. */
    suspend fun update(context: Context, ids: IntArray? = null, lists: Lists? = null) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val targets = ids ?: ids(app, manager)
        if (targets.isEmpty()) return
        val mine = targets.associateWith { id -> turns.merge(id, 1, Int::plus) ?: 1 }
        val there = lists ?: run {
            app.graph.userLists.load()
            lists(app).first()
        }
        for (id in targets) {
            val sizes = MusicWidgets.sizes(app, manager, id)
            val shown = there.on(WidgetStore.picked(app, id))
            val covers = ConcurrentHashMap<Pair<String, Int>, Bitmap>()
            fun scene() = Scene(WidgetStore.nowPlaying(app), starting, WidgetStore.page(app, id)).let { it.copy(colour = colourNow(app, WidgetStore.look(app, id), shown, it)) }
            // As things are when it is drawn, not when its covers were asked for.
            fun showNow() {
                if (turns[id] != mine[id]) return
                val scene = scene()
                if (ids == null) drawn = shownOf(scene.playing)
                show(app, manager, id, WidgetStore.look(app, id), sizes, shown, scene, covers)
            }
            // A new widget is drawn after a moment with what there is. One that is there already keeps its covers on the home screen until the
            // new ones are ready: it never goes grey in between.
            coroutineScope {
                launch { withTimeoutOrNull(COVERS_MS) { loadColour(app, WidgetStore.look(app, id), shown, scene()) } }
                loadCovers(app, shown, sizes, scene(), covers) { if (!WidgetStore.isDrawn(app, id)) showNow() }
            }
            showNow()
            WidgetStore.setDrawn(app, id)
        }
    }

    /** The cover [look] takes its colour from: the song's, or that of its list (with none in the player, of the first one with a picture). */
    private fun coloured(look: WidgetLook, tiles: List<PlaylistTile>, scene: Scene): PlaylistTile? = when {
        !look.colourful -> null
        look.colourFrom == WidgetLook.ColourFrom.SONG -> scene.playing.artworkUrl?.let { PlaylistTile("song", "", it) }
        else -> tiles.firstOrNull { it.isSourceOf(scene.playing) } ?: tiles.firstOrNull { it.art != null } ?: tiles.firstOrNull()
    }

    /** [coloured]'s colour, once it has been read ([loadColour]). */
    fun colourNow(context: Context, look: WidgetLook, tiles: List<PlaylistTile>, scene: Scene): Int? = coloured(look, tiles, scene)?.let { from ->
        // Favourites have no picture, but a colour of their own.
        if (from.key == PlaylistTile.FAVOURITES) HEART else WidgetArt.cached(from.art, COLOUR_PX, COLOUR_PX)?.colour
    }

    suspend fun loadColour(context: Context, look: WidgetLook, tiles: List<PlaylistTile>, scene: Scene) {
        coloured(look, tiles, scene)?.art?.let { WidgetArt.load(context, it, COLOUR_PX, COLOUR_PX, keepColour = false) }
    }

    /**
     * The covers of [tiles] at [sizes] into [covers], and the song's for the bar: those in memory at once, the others side by side. [slow] is
     * told when that takes more than a moment; one that does not come in time is left out.
     */
    suspend fun loadCovers(
        context: Context, tiles: List<PlaylistTile>, sizes: List<MusicWidgets.Size>, scene: Scene, covers: MutableMap<Pair<String, Int>, Bitmap>,
        slow: () -> Unit = {},
    ) = coroutineScope {
        class Wanted(val key: String, val url: String, val side: Int, val corner: Float)
        val wanted = sizes.flatMap { size ->
            val plan = Plan.of(size, tiles, scene)
            val side = px(context, plan.grid)
            val song = scene.playing.artworkUrl?.takeIf { plan.bar }?.let { Wanted(BAR, it, barPx(context), 0.5f) }
            plan.tiles.mapNotNull { tile -> tile.art?.let { Wanted(tile.key, it, side, corner(tile)) } } + listOfNotNull(song)
        }.distinctBy { it.key to it.side }
        val missing = wanted.filter { one ->
            val art = WidgetArt.cached(one.url, one.side, one.side, one.corner)
            if (art != null) covers[one.key to one.side] = art.bitmap
            art == null
        }
        if (missing.isEmpty()) return@coroutineScope
        val loads = missing.map { one ->
            launch { WidgetArt.load(context, one.url, one.side, one.side, one.corner, keepColour = false)?.let { covers[one.key to one.side] = it.bitmap } }
        }
        if (withTimeoutOrNull(MOMENT_MS) { loads.joinAll() } == null) {
            slow()
            withTimeoutOrNull(COVERS_MS) { loads.joinAll() }
            loads.forEach { it.cancel() }
        }
    }

    /** What goes where on a widget of one size. */
    class Plan private constructor(
        val grid: PlaylistGrid,
        /** The tiles of this page. */
        val tiles: List<PlaylistTile>,
        /** The last place turns to the next page; [last]: back to the first. */
        val more: Boolean,
        val last: Boolean,
        /** The song and its buttons at the foot. */
        val bar: Boolean,
        /** It is a single list, with its cover at one side and its name and button beside it. */
        val one: Boolean = false,
    ) {
        companion object {
            fun of(size: MusicWidgets.Size, all: List<PlaylistTile>, scene: Scene): Plan {
                val bar = all.isNotEmpty() && size.heightDp >= BAR_FROM_HEIGHT && size.widthDp >= BAR_FROM_WIDTH
                val room = size.heightDp - if (bar) BAR_ROOM else 0
                if (all.size == 1 && size.widthDp >= ONE_FROM_WIDTH) {
                    val grid = PlaylistGrid.of(size.widthDp, room, 1)
                    val cover = minOf(room - 2 * grid.side, ONE_COVER, size.widthDp * 0.42f)
                    return Plan(PlaylistGrid(1, 1, cover, named = false, grid.side, grid.gap), all, more = false, last = false, bar, one = true)
                }
                val grid = PlaylistGrid.of(size.widthDp, room, all.size)
                if (all.size <= grid.count || grid.count < 3) return Plan(grid, all.take(grid.count), more = false, last = false, bar)
                val each = grid.count - 1
                val pages = (all.size + each - 1) / each
                val page = scene.page.mod(pages)
                // The last page is full as well: it begins with some of the one before.
                return Plan(grid, all.drop(minOf(page * each, all.size - each)).take(each), more = true, last = page == pages - 1, bar)
            }
        }
    }

    private fun show(
        context: Context, manager: AppWidgetManager, id: Int, look: WidgetLook, sizes: List<MusicWidgets.Size>, tiles: List<PlaylistTile>, scene: Scene,
        covers: Map<Pair<String, Int>, Bitmap>,
    ) {
        val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sizes.size > 1) {
            RemoteViews(sizes.associate { SizeF(it.widthDp.toFloat(), it.heightDp.toFloat()) to build(context, tiles, look, it, covers, scene, id) })
        } else {
            build(context, tiles, look, sizes.first(), covers, scene, id)
        }
        runCatching { manager.updateAppWidget(id, views) }
    }

    /** A cover's side in pixels. */
    fun px(context: Context, grid: PlaylistGrid) = (grid.cover * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    private fun barPx(context: Context) = (BAR_COVER * context.resources.displayMetrics.density).roundToInt()

    private fun corner(tile: PlaylistTile) = if (tile.round) 0.5f else CORNER

    /** One layout: [tiles] in [look] at [size], with the [covers] there are (by tile and side), as [scene] has it, for the widget [id]. */
    fun build(
        context: Context, tiles: List<PlaylistTile>, look: WidgetLook, size: MusicWidgets.Size, covers: Map<Pair<String, Int>, Bitmap>,
        scene: Scene = Scene(), id: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
    ): RemoteViews {
        val plan = Plan.of(size, tiles, scene)
        val grid = plan.grid
        val scene = scene.copy(shuffle = look.shuffle)
        val colours = WidgetColours.of(look, scene.colour, WidgetWallpaper.colour(context), frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val v = RemoteViews(context.packageName, R.layout.widget_playlists)
        val paint = MusicWidgets.Paint(v, night)
        paint.color(android.R.id.background, "setBackgroundColor", colours.tint)
        v.setViewVisibility(R.id.widget_surface, if (colours.surfaceAlpha > 0) View.VISIBLE else View.GONE)
        v.setImageViewResource(R.id.widget_surface, if (size.oneUi != 0) R.drawable.widget_surface_square else R.drawable.widget_surface)
        paint.tint(R.id.widget_surface, colours.surface)
        v.setInt(R.id.widget_surface, "setImageAlpha", colours.surfaceAlpha)
        v.setOnClickPendingIntent(android.R.id.background, openApp(context))

        val dm = context.resources.displayMetrics
        fun dp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, dm).roundToInt()
        v.setViewVisibility(R.id.playlists_empty, if (tiles.isEmpty()) View.VISIBLE else View.GONE)
        paint.text(R.id.playlists_empty, colours.secondary)
        v.removeAllViews(R.id.playlists_rows)
        // Half the gap lies on either side of every tile, so the outer ones' halves come off the sides.
        // The gap under a row belongs to its names, so that a finger finds them.
        val foot = (if (plan.bar) grid.side / 2 else grid.side) - if (grid.named) grid.gap else 0f
        v.setViewPadding(R.id.playlists_rows, dp(grid.side - grid.gap / 2), dp(grid.side), dp(grid.side - grid.gap / 2), dp(foot.coerceAtLeast(0f)))
        // Fewer than fit: the rows there are stand in the middle, the tiles where a full row has them. With "More", every page has the same rows.
        val places: List<Place> = when {
            plan.one -> emptyList()
            plan.more -> plan.tiles.map(Place::List) + Place.More
            else -> plan.tiles.map(Place::List)
        }
        if (plan.one) v.addView(R.id.playlists_rows, one(context, plan.tiles.single(), grid, colours, night, covers, scene))
        places.chunked(grid.columns).forEachIndexed { r, line ->
            val row = RemoteViews(context.packageName, R.layout.widget_playlists_row)
            row.setViewPadding(R.id.playlists_row, 0, if (r == 0 || grid.named) 0 else dp(grid.gap), 0, 0)
            for (c in 0 until grid.columns) {
                val views = when (val place = line.getOrNull(c) ?: Place.None) {
                    is Place.List -> tile(context, place.tile, grid, colours, night, covers, scene)
                    Place.More -> more(context, plan, colours, night, id)
                    // Only its width counts: a row is as high as what is in it.
                    Place.None -> RemoteViews(context.packageName, R.layout.widget_playlists_tile).apply {
                        setViewVisibility(R.id.playlist_play, View.GONE)
                        setViewVisibility(R.id.playlist_name, View.GONE)
                    }
                }
                row.addView(R.id.playlists_row, views)
            }
            v.addView(R.id.playlists_rows, row)
        }
        v.setViewVisibility(R.id.playlists_bar, if (plan.bar) View.VISIBLE else View.GONE)
        if (plan.bar) {
            bar(context, v, scene.playing, colours, paint, covers[BAR to barPx(context)], wide = size.widthDp >= BAR_WIDE)
            // Its ends stand under the outer covers'.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) for (edge in listOf(RemoteViews.MARGIN_START, RemoteViews.MARGIN_END)) {
                v.setViewLayoutMargin(R.id.playlists_bar, edge, grid.side, TypedValue.COMPLEX_UNIT_DIP)
            }
        }
        return v
    }

    private sealed interface Place {
        class List(val tile: PlaylistTile) : Place
        data object More : Place
        data object None : Place
    }

    private fun tile(
        context: Context, tile: PlaylistTile, grid: PlaylistGrid, colours: WidgetColours, night: Boolean, covers: Map<Pair<String, Int>, Bitmap>, scene: Scene,
    ): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_playlists_tile)
        val paint = MusicWidgets.Paint(v, night)
        val side = px(context, grid)
        val art = covers[tile.key to side]
        if (art != null) {
            v.setImageViewBitmap(R.id.playlist_cover, art)
        } else {
            val glyph = if (tile.key == PlaylistTile.FAVOURITES) OneUiR.drawable.ic_oui_heart else R.drawable.ic_playlist_outline
            // Up and to the side a little, out of the button's way.
            v.setImageViewBitmap(R.id.playlist_cover, WidgetArt.glyph(context, glyph, side, corner(tile), if (tile.key == PlaylistTile.FAVOURITES) HEART else BLANK, shift = 0.07f))
        }
        val current = tile.isSourceOf(scene.playing)
        val playing = current && scene.playing.playing
        val starting = scene.starting == tile.key && !playing
        // On the smallest covers only the list in the player, or on its way there, has one.
        v.setViewVisibility(R.id.playlist_button, if (grid.cover >= BUTTON_FROM || current || starting) View.VISIBLE else View.GONE)
        button(v, grid.cover, tile.round)
        v.setImageViewResource(R.id.playlist_glyph, if (playing) OneUiR.drawable.ic_oui_control_pause else OneUiR.drawable.ic_oui_control_play)
        v.setViewVisibility(R.id.playlist_glyph, if (starting) View.GONE else View.VISIBLE)
        v.setViewVisibility(R.id.playlist_starting, if (starting) View.VISIBLE else View.GONE)
        v.setImageViewResource(R.id.playlist_disc, if (current) R.drawable.widget_disc_playing else R.drawable.widget_disc_play)
        v.setInt(R.id.playlist_glyph, "setColorFilter", if (current) ON_PLAYING else ON_COVER)

        v.setViewVisibility(R.id.playlist_name, if (grid.named) View.VISIBLE else View.GONE)
        // The list that plays stands out in its name too.
        val name = SpannableString(tile.title)
        if (current) name.setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        v.setTextViewText(R.id.playlist_name, name)
        paint.text(R.id.playlist_name, colours.text)
        val says = if (playing) R.string.playlists_widget_pause else R.string.playlists_widget_play
        v.setViewPadding(R.id.playlist_name, 0, dp(context, NAME_ABOVE), 0, dp(context, grid.gap))
        v.setContentDescription(R.id.playlist_play, context.getString(says, tile.title))
        v.setContentDescription(R.id.playlist_name, context.getString(R.string.playlists_widget_open, tile.title))
        v.setOnClickPendingIntent(R.id.playlist_play, playOrPause(context, tile, current, scene.shuffle))
        v.setOnClickPendingIntent(R.id.playlist_name, openList(context, tile))
        return v
    }

    /** A single list: its cover, and beside it its name, how many songs it has, and one large button. */
    private fun one(
        context: Context, tile: PlaylistTile, grid: PlaylistGrid, colours: WidgetColours, night: Boolean, covers: Map<Pair<String, Int>, Bitmap>, scene: Scene,
    ): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_playlists_one)
        val paint = MusicWidgets.Paint(v, night)
        val side = px(context, grid)
        val fallback = if (tile.key == PlaylistTile.FAVOURITES) OneUiR.drawable.ic_oui_heart to HEART else R.drawable.ic_playlist_outline to BLANK
        v.setImageViewBitmap(R.id.one_cover, covers[tile.key to side] ?: WidgetArt.glyph(context, fallback.first, side, corner(tile), fallback.second))
        // Its ends stand where the covers' and the bar's do; a low one has no air to spare round its words.
        v.setViewPadding(R.id.one_row, dp(context, grid.gap / 2), 0, dp(context, grid.gap / 2), 0)
        val air = if (grid.cover < ONE_AIRY) 0 else dp(context, 10f)
        v.setViewPadding(R.id.one_words, 0, air, 0, air)
        v.setTextViewText(R.id.one_name, tile.title)
        paint.text(R.id.one_name, colours.text)
        v.setViewVisibility(R.id.one_songs, if (tile.songs == null) View.GONE else View.VISIBLE)
        tile.songs?.let { v.setTextViewText(R.id.one_songs, context.resources.getQuantityString(R.plurals.tracks_count, it, it)) }
        paint.text(R.id.one_songs, soft(colours.text))
        val current = tile.isSourceOf(scene.playing)
        val playing = current && scene.playing.playing
        val starting = scene.starting == tile.key && !playing
        paint.tint(R.id.one_disc, colours.icon)
        paint.tint(R.id.one_glyph, colours.onIcon)
        v.setImageViewResource(R.id.one_glyph, if (playing) OneUiR.drawable.ic_oui_control_pause else OneUiR.drawable.ic_oui_control_play)
        // The ring is white: it turns in the button's place, on the dark veil of the covers' buttons.
        v.setViewVisibility(R.id.one_glyph, if (starting) View.GONE else View.VISIBLE)
        v.setViewVisibility(R.id.one_starting, if (starting) View.VISIBLE else View.GONE)
        v.setContentDescription(R.id.one_play, context.getString(if (playing) R.string.playlists_widget_pause else R.string.playlists_widget_play, tile.title))
        v.setContentDescription(R.id.one_words, context.getString(R.string.playlists_widget_open, tile.title))
        v.setOnClickPendingIntent(R.id.one_play, playOrPause(context, tile, current, scene.shuffle))
        v.setOnClickPendingIntent(R.id.one_cover, playOrPause(context, tile, current, scene.shuffle))
        v.setOnClickPendingIntent(R.id.one_words, openList(context, tile))
        return v
    }

    /** The one in the player goes on where it is; another starts from its first song, or shuffled. */
    private fun playOrPause(context: Context, tile: PlaylistTile, current: Boolean, shuffle: Boolean): PendingIntent =
        if (current) WidgetActionReceiver.pendingIntent(context, WidgetActionReceiver.ACTION_PLAY_PAUSE) else PlaylistPlayReceiver.pendingIntent(context, tile, shuffle)

    /** The button's size and place on a cover [side] dp large: inside its edge, and inside a [round] one's as well. */
    private fun button(v: RemoteViews, side: Float, round: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val dp = TypedValue.COMPLEX_UNIT_DIP
        val disc = if (side < 60f) 20f else 26f
        val glyph = if (side < 60f) 11f else 14f
        for ((id, large) in listOf(R.id.playlist_button to disc, R.id.playlist_glyph to glyph, R.id.playlist_starting to glyph + 2)) {
            v.setViewLayoutWidth(id, large, dp)
            v.setViewLayoutHeight(id, large, dp)
        }
        val edge = if (round) 0.293f * (side - disc) / 2 + 2 else if (side < 60f) 3f else 4f
        v.setViewLayoutMargin(R.id.playlist_button, RemoteViews.MARGIN_END, edge, dp)
        v.setViewLayoutMargin(R.id.playlist_button, RemoteViews.MARGIN_BOTTOM, edge, dp)
    }

    private fun dp(context: Context, value: Float): Int = (value * context.resources.displayMetrics.density).roundToInt()

    /** The text's colour a little fainter: it reads on the card with any wallpaper through it, where the card's own grey may not. */
    private fun soft(shade: WidgetColours.Shade) = WidgetColours.Shade(ColorUtils.setAlphaComponent(shade.light, SOFT), ColorUtils.setAlphaComponent(shade.dark, SOFT))

    /** The last place: the next page of lists. */
    private fun more(context: Context, plan: Plan, colours: WidgetColours, night: Boolean, id: Int): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_playlists_tile)
        val paint = MusicWidgets.Paint(v, night)
        val side = px(context, plan.grid)
        // A plain square in the text's colour, faintly, and the arrow in it: they follow light, dark and the wallpaper as the names do.
        v.setImageViewBitmap(R.id.playlist_cover, WidgetArt.glyph(context, 0, side, CORNER, ON_COVER))
        paint.tint(R.id.playlist_cover, colours.text)
        v.setInt(R.id.playlist_cover, "setImageAlpha", MORE_ALPHA)
        v.setViewVisibility(R.id.playlist_more, View.VISIBLE)
        v.setImageViewResource(R.id.playlist_more, if (plan.last) OneUiR.drawable.ic_oui_arrow_left else OneUiR.drawable.ic_oui_arrow_right)
        paint.tint(R.id.playlist_more, colours.text)
        v.setViewVisibility(R.id.playlist_button, View.GONE)
        val name = context.getString(if (plan.last) R.string.playlists_widget_first else R.string.playlists_widget_more)
        v.setViewVisibility(R.id.playlist_name, if (plan.grid.named) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.playlist_name, name)
        paint.text(R.id.playlist_name, soft(colours.text))
        v.setViewPadding(R.id.playlist_name, 0, dp(context, NAME_ABOVE), 0, dp(context, plan.grid.gap))
        v.setContentDescription(R.id.playlist_play, name)
        v.setOnClickPendingIntent(R.id.playlist_tile, PlaylistPlayReceiver.nextPage(context, id))
        return v
    }

    /** The song and its buttons at the foot. */
    private fun bar(context: Context, v: RemoteViews, song: NowPlaying, colours: WidgetColours, paint: MusicWidgets.Paint, cover: Bitmap?, wide: Boolean) {
        paint.color(R.id.playlists_bar_surface, "setColorFilter", colours.text)
        if (song.idle) {
            // Nothing in the player: the way back into the music.
            v.setTextViewText(R.id.playlists_bar_title, context.getString(R.string.widget_idle_title))
            v.setTextViewText(R.id.playlists_bar_artist, context.getString(R.string.widget_idle_subtitle))
        } else {
            v.setTextViewText(R.id.playlists_bar_title, song.title)
            v.setTextViewText(R.id.playlists_bar_artist, song.artist)
        }
        if (cover != null) v.setImageViewBitmap(R.id.playlists_bar_cover, cover)
        else v.setImageViewBitmap(R.id.playlists_bar_cover, WidgetArt.glyph(context, OneUiR.drawable.ic_oui_audio_filled, barPx(context), 0.5f, BLANK))
        v.setViewVisibility(R.id.playlists_bar_artist, if (!song.idle && song.artist.isBlank()) View.GONE else View.VISIBLE)
        paint.text(R.id.playlists_bar_title, colours.text)
        paint.text(R.id.playlists_bar_artist, soft(colours.text))
        for (glyph in listOf(R.id.playlists_bar_previous_glyph, R.id.playlists_bar_play_glyph, R.id.playlists_bar_next_glyph)) paint.tint(glyph, colours.icon)
        v.setImageViewResource(R.id.playlists_bar_play_glyph, if (song.playing) OneUiR.drawable.ic_oui_control_pause else OneUiR.drawable.ic_oui_control_play)
        v.setContentDescription(R.id.playlists_bar_play, context.getString(if (song.playing) R.string.mini_player_pause else R.string.mini_player_play))
        v.setViewVisibility(R.id.playlists_bar_previous, if (wide && !song.idle) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.playlists_bar_next, if (song.idle) View.GONE else View.VISIBLE)
        v.setOnClickPendingIntent(R.id.playlists_bar_previous, WidgetActionReceiver.pendingIntent(context, WidgetActionReceiver.ACTION_PREVIOUS))
        v.setOnClickPendingIntent(R.id.playlists_bar_play, WidgetActionReceiver.pendingIntent(context, WidgetActionReceiver.ACTION_PLAY_PAUSE))
        v.setOnClickPendingIntent(R.id.playlists_bar_next, WidgetActionReceiver.pendingIntent(context, WidgetActionReceiver.ACTION_NEXT))
        v.setOnClickPendingIntent(R.id.playlists_bar, if (song.idle) openApp(context) else openPlayer(context))
    }

    private fun main(context: Context) = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, REQUEST_OPEN, main(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Now Playing, as the notification opens it. */
    private fun openPlayer(context: Context): PendingIntent = PendingIntent.getActivity(
        context, REQUEST_PLAYER, main(context).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The page of [tile]'s list over the main screen; the address keeps each tile's intent its own. */
    private fun openList(context: Context, tile: PlaylistTile): PendingIntent {
        val address = Uri.fromParts("onemusic-list", tile.key, null)
        val screen = when {
            tile.key == PlaylistTile.FAVOURITES -> main(context).putExtra(MainActivity.EXTRA_TAB, MainTab.FAVORITES.id)
            tile.online -> OnlineDetailFragment.page(OnlineTarget.of(tile.key, tile.title, tile.art)).intent(context, alone = true)
            else -> DetailFragment.page(tile.key).intent(context, alone = true)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setData(address)
        return PendingIntent.getActivity(context, REQUEST_LIST, screen, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** The bar at the foot: from which size on, the room it takes, and its cover's side. */
    private const val BAR_FROM_HEIGHT = 176
    private const val BAR_FROM_WIDTH = 170
    private const val BAR_WIDE = 230
    private const val BAR_ROOM = 58
    private const val BAR_COVER = 36
    private const val BAR = "the bar"

    /** A single list beside its cover: from which width on, and the largest cover. */
    private const val ONE_FROM_WIDTH = 230
    private const val ONE_COVER = 148f

    /** From this cover on, the words beside it have air above and below. */
    private const val ONE_AIRY = 92f

    /** A cover read only for its colour. */
    private const val COLOUR_PX = 48

    /** A cover's corners, as a share of its side. */
    private const val CORNER = 0.16f

    /** Covers from this side on (dp) have the button on them. */
    private const val BUTTON_FROM = 44f

    /** How long a widget waits for its covers before it is drawn without, and how long those may take after that. */
    private const val MOMENT_MS = 600L
    private const val COVERS_MS = 5_000L

    /** Behind the heart, and behind a playlist without a picture. */
    private val HEART = 0xFFE5486B.toInt()
    private val BLANK = 0xFF6B7280.toInt()

    /** How strongly the text's colour fills the last place, and how strong it is as small text. */
    private const val MORE_ALPHA = 0x20
    private const val SOFT = 0xCC

    /** Between a cover and its name (dp). */
    private const val NAME_ABOVE = 4f

    /** The glyph on the button: on a dark veil over any cover, and on the white disc of the list that plays. */
    private val ON_COVER = 0xFFFFFFFF.toInt()
    private val ON_PLAYING = 0xFF010102.toInt()
    private const val REQUEST_OPEN = 320
    private const val REQUEST_LIST = 321
    private const val REQUEST_PLAYER = 322
}
