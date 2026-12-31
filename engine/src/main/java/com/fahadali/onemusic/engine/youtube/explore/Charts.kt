package com.fahadali.onemusic.engine.youtube.explore

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser.ChartCountry
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/**
 * The charts page for one country: its shelves (the page is carousels, read as Home's are), the country menu YouTube sent with
 * it (empty when it sent none), and the [country] the shelves are for.
 */
data class ChartsPage(
    val shelves: List<HomeShelf>,
    val countries: List<ChartCountry>,
    val country: String,
)

/** [response] to `FEmusic_charts` asked for [asked], as a [ChartsPage]. The page's own selection wins when it states one. */
fun chartsPageOf(response: JsonObject, asked: String): ChartsPage {
    val menu = InnertubeParser.parseChartsCountries(response)
    return ChartsPage(
        shelves = InnertubeParser.parseHome(response, videoLists = true),
        countries = menu.options,
        country = menu.selected ?: ChartCountries.orDefault(asked),
    )
}

/**
 * This page with the songs of its charts. YouTube Music lists the charts themselves ("Daily Top Music Videos - Global", "Top 100…")
 * as playlists on the page's first shelf of cards, the main one last: each becomes a shelf of its songs, the main one first, named
 * without the country the page is for and without "Music Videos". What [songsOf] can't get stays out; without any the shelf stays as it came.
 */
suspend fun ChartsPage.withSongs(songsOf: suspend (browseId: String) -> List<Song>): ChartsPage {
    val at = shelves.indexOfFirst { shelf -> shelf.items.isNotEmpty() && shelf.items.all { it.videoId == null && it.browseId?.startsWith("VL") == true } }
    val lists = shelves.getOrNull(at)?.items?.takeIf { it.size <= CHART_LISTS } ?: return this
    val place = countries.firstOrNull { it.code == country }?.name
    val songs = coroutineScope {
        lists.asReversed().map { list ->
            async {
                val items = songsOf(list.browseId!!).map { ShelfItem(it.title, it.artist, it.thumbnailUrl, it.videoId, null, isVideo = it.isVideo) }
                HomeShelf(list.title.withoutPlace(place), items, layout = ShelfLayout.LIST)
            }
        }.awaitAll()
    }.filter { it.items.isNotEmpty() }
    if (songs.isEmpty()) return this
    // Charts that come as rows of songs lead; artists and genres follow.
    val (rows, rest) = shelves.filterIndexed { i, _ -> i != at }.partition { shelf -> shelf.items.any { it.videoId != null } }
    return copy(shelves = rows + songs + rest)
}

/** "Daily Top Music Videos - Global" on the page for Global: "Daily Top". Three tabs of such names fit on a phone. */
private fun String.withoutPlace(place: String?): String {
    val name = if (place.isNullOrBlank()) this else removeSuffix(place).trimEnd(' ', '-', '–', '|').ifBlank { this }
    return name.removeSuffix(" Music Videos").ifBlank { name }
}

/** More cards than this on the first shelf are not the page's charts. */
private const val CHART_LISTS = 5

/**
 * The countries the charts page can be asked for, as YouTube's codes. [verify] The list follows what other clients document for
 * `FEmusic_charts`; the page's own menu replaces it on screen when it comes (owner decision: Global by default, remembered).
 */
object ChartCountries {
    /** Global: YouTube's code for no country. */
    const val GLOBAL = "ZZ"

    val ALL: List<String> = listOf(
        GLOBAL, "AR", "AU", "AT", "BE", "BO", "BR", "CA", "CL", "CO", "CR", "CZ", "DK", "DO", "EC", "EG", "SV", "EE", "FI", "FR",
        "DE", "GT", "HN", "HU", "IS", "IN", "ID", "IE", "IL", "IT", "JP", "KE", "LU", "MX", "NL", "NZ", "NI", "NG", "NO", "PA", "PY",
        "PE", "PL", "PT", "RO", "RU", "SA", "RS", "ZA", "KR", "ES", "SE", "CH", "TZ", "TR", "UG", "UA", "AE", "GB", "US", "UY", "ZW",
    )

    /** [code] when it is one of [ALL], else [GLOBAL]: an unknown or stale value never asks YouTube for a page it has not got. */
    fun orDefault(code: String?): String = code?.uppercase(Locale.ROOT)?.takeIf { it in ALL } ?: GLOBAL

    /** [code]'s name in [locale]; [global] (the app's own word) for [GLOBAL]. */
    fun nameOf(code: String, locale: Locale, global: String): String {
        if (code == GLOBAL) return global
        val name = runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(locale) }.getOrNull()
        return name?.ifBlank { null } ?: code
    }
}
