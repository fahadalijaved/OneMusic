package com.fahadali.onemusic.widget

import android.content.Context
import android.content.SharedPreferences
import java.io.Serializable
import kotlin.math.abs

/**
 * How one home-screen widget looks, chosen on its settings page: whether it has a card at all ([background]), how solid that is over the
 * blurred wallpaper ([opacity], one of [STOPS]), light, dark or following the phone ([theme]), whether the card takes the song's colour
 * ([colourful]) and whether the cover shows ([showCover]). New widgets are frosted, colourful and follow the phone.
 */
data class WidgetLook(
    val theme: Theme = Theme.SYSTEM,
    val background: Boolean = true,
    val opacity: Int = DEFAULT_OPACITY,
    val colourful: Boolean = true,
    val showCover: Boolean = true,
    /** A 2x2 is all cover, with the title and the buttons on its foot ([showCover]). */
    val fullCover: Boolean = false,
    /** The outline of a 2x2 on One UI Home. */
    val shape: WidgetShape = WidgetShape.DEFAULT,
    /** Whose cover colours a playlist widget ([colourful]). */
    val colourFrom: ColourFrom = ColourFrom.SONG,
    /** A playlist widget starts its lists shuffled. */
    val shuffle: Boolean = false,
) : Serializable {
    enum class Theme { SYSTEM, LIGHT, DARK }

    /** The song in the player, or the playlist it is from (with none playing, the first one on the widget). */
    enum class ColourFrom { SONG, LIST }

    companion object {
        /** The four steps of the opacity, in per cent, as One UI 9.5's music widget has them. */
        val STOPS = listOf(1, 30, 65, 100)

        /** Frosted: the blurred wallpaper shows through a good part of the card. */
        const val DEFAULT_OPACITY = 65

        /** [opacity] on the nearest stop. */
        fun snap(opacity: Int): Int = STOPS.minBy { abs(it - opacity) }

        /**
         * The look's card from a [transparency] in per cent, which is how widgets of earlier versions are stored: the start value of its
         * time ([usual]) becomes today's, and 100 % was no card at all.
         */
        fun ofTransparency(transparency: Int, usual: Int): WidgetLook = when {
            transparency == usual -> WidgetLook()
            transparency >= 100 -> WidgetLook(background = false)
            else -> WidgetLook(opacity = snap(100 - transparency))
        }
    }
}

/**
 * The widgets' own prefs file (not the settings store: these are this phone's widget ids, and are left out of backups): every
 * widget's [WidgetLook] and the last [NowPlaying] the playback service published, which the widgets draw while the app is not running.
 */
object WidgetStore {

    const val FILE = "onemusic_widgets"

    fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The Quick Settings button is in the panel (Android tells its service, which says so here). */
    fun hasTile(context: Context): Boolean = prefs(context).getBoolean(TILE, false)

    fun setTile(context: Context, there: Boolean) = prefs(context).edit().putBoolean(TILE, there).apply()

    private const val TILE = "tile_added"

    private fun key(id: Int, name: String) = "look_${id}_$name"

    private const val BACKGROUND = "background"
    private const val OPACITY = "opacity"

    /** The transparency earlier versions stored, under the name each gave it, and what it was when left alone. Read until the look is next saved. */
    private val TRANSPARENCIES = mapOf("see_through" to 40, "transparency" to 25)

    fun look(context: Context, id: Int): WidgetLook {
        val p = prefs(context)
        val old = TRANSPARENCIES.keys.firstOrNull { p.contains(key(id, it)) }
        val default = if (old == null) WidgetLook() else TRANSPARENCIES.getValue(old).let { usual -> WidgetLook.ofTransparency(p.getInt(key(id, old), usual), usual) }
        return WidgetLook(
            theme = p.getString(key(id, "theme"), null)
                ?.let { name -> WidgetLook.Theme.entries.firstOrNull { it.name == name } } ?: default.theme,
            background = p.getBoolean(key(id, BACKGROUND), default.background),
            opacity = WidgetLook.snap(p.getInt(key(id, OPACITY), default.opacity)),
            colourful = p.getBoolean(key(id, "colourful"), default.colourful),
            showCover = p.getBoolean(key(id, "cover"), default.showCover),
            fullCover = p.getBoolean(key(id, "full_cover"), default.fullCover),
            colourFrom = p.getString(key(id, "colour_from"), null)
                ?.let { name -> WidgetLook.ColourFrom.entries.firstOrNull { it.name == name } } ?: default.colourFrom,
            shuffle = p.getBoolean(key(id, "shuffle"), default.shuffle),
            shape = p.getString(key(id, "shape"), null)?.let { name -> WidgetShape.entries.firstOrNull { it.name == name } } ?: default.shape,
        )
    }

    fun saveLook(context: Context, id: Int, look: WidgetLook) {
        prefs(context).edit()
            .putString(key(id, "theme"), look.theme.name)
            .putBoolean(key(id, BACKGROUND), look.background)
            .putInt(key(id, OPACITY), WidgetLook.snap(look.opacity))
            .apply { TRANSPARENCIES.keys.forEach { remove(key(id, it)) } }
            .putBoolean(key(id, "colourful"), look.colourful)
            .putBoolean(key(id, "cover"), look.showCover)
            .putBoolean(key(id, "full_cover"), look.fullCover)
            .putString(key(id, "shape"), look.shape.name)
            .putString(key(id, "colour_from"), look.colourFrom.name)
            .putBoolean(key(id, "shuffle"), look.shuffle)
            .apply()
    }

    /** The widget has shown everything it has once: it is not drawn with less while the rest loads. */
    fun isDrawn(context: Context, id: Int): Boolean = prefs(context).getBoolean(key(id, "drawn"), false)

    fun setDrawn(context: Context, id: Int) {
        if (!isDrawn(context, id)) prefs(context).edit().putBoolean(key(id, "drawn"), true).apply()
    }

    /** The lists picked for a playlist widget, in their order; null: it shows what the listener comes back to by itself. */
    fun picked(context: Context, id: Int): List<PlaylistTile>? = prefs(context).getString(key(id, "lists"), null)?.let(PlaylistTile::read)?.takeIf { it.isNotEmpty() }

    /** Null or none: by itself again. A new choice starts at its first page. */
    fun setPicked(context: Context, id: Int, lists: List<PlaylistTile>?) = prefs(context).edit().apply {
        if (lists.isNullOrEmpty()) remove(key(id, "lists")) else putString(key(id, "lists"), PlaylistTile.write(lists))
        remove(key(id, "page"))
    }.apply()

    /** The playlist widget's page: how many times "More" was tapped. */
    fun page(context: Context, id: Int): Int = prefs(context).getInt(key(id, "page"), 0)

    fun nextPage(context: Context, id: Int) = prefs(context).edit().putInt(key(id, "page"), page(context, id) + 1).apply()

    fun forget(context: Context, id: Int) {
        val p = prefs(context)
        val prefix = "look_${id}_"
        p.edit().apply { p.all.keys.filter { it.startsWith(prefix) }.forEach(::remove) }.apply()
    }

    fun nowPlaying(context: Context): NowPlaying = NowPlaying.read(prefs(context))

    fun saveNowPlaying(context: Context, state: NowPlaying) = state.write(prefs(context))

    /** The app's process starts: whatever played when the last one ended (killed, updated) does not any more. Whether that was so. */
    fun nothingPlays(context: Context): Boolean {
        val last = nowPlaying(context)
        if (last.playing) saveNowPlaying(context, last.copy(playing = false))
        return last.playing
    }
}
