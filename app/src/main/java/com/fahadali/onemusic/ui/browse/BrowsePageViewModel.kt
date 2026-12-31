package com.fahadali.onemusic.ui.browse

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.cardArtworkAt
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.explore.ChartCountries
import com.fahadali.onemusic.engine.youtube.explore.ChartsPage
import com.fahadali.onemusic.engine.youtube.explore.ExploreState
import com.fahadali.onemusic.engine.youtube.explore.OnlineExplore
import com.fahadali.onemusic.engine.youtube.home.OnlineHome
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.youtube.ArtSizes
import com.fahadali.onemusic.ui.youtube.OnlineShelves
import com.fahadali.onemusic.ui.youtube.ResourceShelfText
import com.fahadali.onemusic.ui.youtube.ShelfText
import com.fahadali.onemusic.ui.youtube.YouTubeMusicViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/** The pages of cards the YouTube Music tab opens. */
enum class BrowseKind(@param:StringRes val titleRes: Int) {
    /** One home shelf's every card (Show all). */
    SHELF(0),
    EXPLORE(R.string.ytm_chip_explore),
    CHARTS(R.string.ytm_chip_charts),
    MOODS(R.string.ytm_chip_moods),

    /** One mood's or genre's shelves. */
    MOOD(0),
    NEW_RELEASES(R.string.ytm_chip_new_releases),
    MIXES(R.string.ytm_chip_mixes),

    /** What goes with one song ([BrowsePageViewModel.browseId]: its video id). */
    RELATED(R.string.menu_related),
}

/** A chart country as the menu lists it. */
data class CountryChoice(val code: String, val name: String)

/** What a page of cards shows: its rows, or why it has none. */
sealed interface BrowseUi {
    data object Loading : BrowseUi

    /**
     * The rows; on Charts, the chart's sections as [tabs] ([tab] is the one shown), the [countries] its menu offers and the name of
     * the [country] shown.
     */
    data class Ready(
        val items: List<PageItem>,
        val tabs: List<String> = emptyList(),
        val tab: Int = 0,
        val countries: List<CountryChoice> = emptyList(),
        val country: String? = null,
    ) : BrowseUi

    data object Offline : BrowseUi
    data object Failed : BrowseUi
    data object Empty : BrowseUi
}

/** The words a page of cards writes (from resources in the app, plain in tests). */
interface BrowseText : ShelfText {
    val releases: String
    val charts: String
    val moods: String
    val global: String
    fun country(name: String): String
    val stations: String
    val yours: String
}

/**
 * A page of cards opened from the YouTube Music tab ([BrowseKind], IA 4.19), built off the main thread:
 *
 * - Explore (also the Explore tab): the new releases shelf, the Charts block (the country as a button with its menu, the top five
 *   ranked, Show all), the trending videos as stills, and two rows of Moods & genres tiles (Show all).
 * - Charts: one tab per section the chart returns (Top 100, Daily Top, Artists, as YouTube names them), ranked rows (genres as
 *   cards); the country is remembered ([Keys.CHARTS_COUNTRY]).
 * - Moods & genres: each section's tiles (their cover, or the colour YouTube files them under).
 * - A mood: its shelves, or one shelf's cards as a grid.
 * - New releases: a grid of every new album and single. Mixes: the named mixes as large stills, the listener's own as a grid, then a shelf per mood.
 * - Related: what YouTube Music lists with a song (songs like it, playlists, similar artists), a shelf each.
 * - Show all: one shelf's every card as a grid.
 *
 * Its kind, id, title and Charts' tab are its saved state, so it loads the same page when made again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowsePageViewModel(
    private val handle: SavedStateHandle,
    private val home: OnlineHome,
    private val explore: OnlineExplore,
    private val charts: suspend (String) -> Result<ChartsPage>,
    private val country: StateFlow<String>,
    private val setCountry: (String) -> Unit,
    network: StateFlow<NetworkState>,
    private val text: BrowseText,
    private val art: ArtSizes,
    private val play: suspend (Song, QueueSource) -> Boolean,
    /** A song tapped in a list of songs, by its place: Settings say what then plays. */
    private val playFrom: suspend (List<Song>, Int, QueueSource) -> Boolean = { songs, at, source -> play(songs[at], source) },
    private val shelfMore: suspend (String, String?) -> Result<List<ShelfItem>>,
    private val related: suspend (String) -> Result<List<HomeShelf>> = { Result.success(emptyList()) },
    mapping: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val kind: BrowseKind = handle.get<String>(KEY_KIND)?.let { runCatching { BrowseKind.valueOf(it) }.getOrNull() } ?: BrowseKind.EXPLORE
    val title: String = handle[KEY_TITLE] ?: ""

    /** The line under the title: Related names its song. */
    val subtitle: String? = handle[KEY_SUBTITLE]

    /** The page's browse id and params: a mood's, or (Show all) the shelf's own page. */
    val browseId: String? = handle[KEY_ID]
    val params: String? = handle[KEY_PARAMS]

    /** Show all: the page the shelf was on, when it was not the YouTube Music tab or Explore (a mood's, with its id and params). */
    private val from: BrowseKind? = handle.get<String>(KEY_FROM)?.let { runCatching { BrowseKind.valueOf(it) }.getOrNull() }
    private val fromId: String? = handle[KEY_FROM_ID]
    private val fromParams: String? = handle[KEY_FROM_PARAMS]

    private val attempt = MutableStateFlow(0)
    private val events = Channel<Unit>(Channel.BUFFERED)
    val playFailed: Flow<Unit> = events.receiveAsFlow()

    /** Charts' tab, kept through a restart of the page. */
    private val tab: StateFlow<Int> = handle.getStateFlow(KEY_TAB, 0)

    /** The grid's columns, as the page lays them out (Explore shows two rows of tiles). */
    private val spans = MutableStateFlow(2)

    val ui: StateFlow<BrowseUi> = attempt
        .flatMapLatest { content() }
        // Explore offline is its empty state, whatever it kept (its cards all need the network); other pages keep what they have.
        .combine(network) { ui, net ->
            if (net == NetworkState.OFFLINE && (ui !is BrowseUi.Ready || kind == BrowseKind.EXPLORE)) BrowseUi.Offline else ui
        }
        .flowOn(mapping)
        .stateIn(viewModelScope, SharingStarted.Eagerly, BrowseUi.Loading)

    fun retry() {
        attempt.value++
    }

    /** [ranked]: tapped in the chart, which then plays on from there. */
    fun play(song: Song, ranked: Boolean = false) {
        val chart = chart
        val place = if (ranked) chart.indexOfFirst { it.videoId == song.videoId } else -1
        viewModelScope.launch {
            // Related has no page of YouTube's own to go back to: its id is the song's.
            val source = QueueSource(title, PlaybackSourceType.BROWSE, browseId.takeIf { kind != BrowseKind.RELATED })
            if (!(if (place >= 0) playFrom(chart, place, source) else play(song, source))) events.send(Unit)
        }
    }

    /** The songs of the chart shown (on Explore: of the one its top five are from), in its order. */
    @Volatile
    private var chart: List<Song> = emptyList()

    fun selectTab(index: Int) {
        handle[KEY_TAB] = index
    }

    fun selectCountry(code: String) = setCountry(ChartCountries.orDefault(code))

    /** The chart country chosen (its code). */
    val countryCode: String get() = country.value

    fun setSpans(count: Int) {
        spans.value = count.coerceAtLeast(1)
    }

    private fun content(): Flow<BrowseUi> = when (kind) {
        BrowseKind.SHELF -> shelfPage()
        BrowseKind.EXPLORE -> {
            explore.load()
            val chart = country.flatMapLatest { code ->
                flow<Pair<String, Result<ChartsPage>?>> {
                    emit(code to null)
                    emit(code to charts(code))
                }
            }
            combine(explore.state, chart, spans) { state, (code, page), columns ->
                val items = explorePage(state.shelves, state.sections, page, code, columns)
                when {
                    items.isNotEmpty() -> BrowseUi.Ready(items, countries = countriesOf(page?.getOrNull()))
                    state.loading -> BrowseUi.Loading
                    state.failure != null -> BrowseUi.Failed
                    else -> BrowseUi.Empty
                }
            }
        }
        BrowseKind.NEW_RELEASES -> flow {
            emit(BrowseUi.Loading)
            val cards = shelfMore(RELEASES_PAGE, null).getOrNull()?.takeIf { it.isNotEmpty() }
            if (cards != null) emit(grid(HomeShelf(title, cards), 1)) else emitAll(fromExplore { newReleases(it.shelves) })
        }
        BrowseKind.MOODS -> fromExplore { moods(it.sections) }
        BrowseKind.MOOD -> explore.mood(browseId.orEmpty(), params).map { state ->
            when (state) {
                UiState.Loading -> BrowseUi.Loading
                is UiState.Error -> BrowseUi.Failed
                is UiState.Success -> {
                    val shelves = state.data.filter { it.items.isNotEmpty() }
                    if (shelves.size == 1) grid(shelves.single(), 1) else shelves(shelves) ?: BrowseUi.Empty
                }
            }
        }
        BrowseKind.MIXES -> explore.mixes().map { state ->
            when (state) {
                UiState.Loading -> BrowseUi.Loading
                is UiState.Error -> BrowseUi.Failed
                is UiState.Success -> mixes(state.data) ?: BrowseUi.Empty
            }
        }
        BrowseKind.RELATED -> flow {
            emit(BrowseUi.Loading)
            emit(related(browseId.orEmpty()).fold({ shelves(it) ?: BrowseUi.Empty }, { BrowseUi.Failed }))
        }
        BrowseKind.CHARTS -> country.flatMapLatest { code ->
            flow<Pair<String, Result<ChartsPage>?>> {
                emit(code to null)
                emit(code to charts(code))
            }
        }.combine(tab) { (code, result), selected ->
            when {
                result == null -> BrowseUi.Loading
                result.isFailure -> BrowseUi.Failed
                else -> chartsPage(result.getOrThrow(), selected, code) ?: BrowseUi.Empty
            }
        }
    }

    /** What [page] makes of Explore's feeds, fetched when they were not yet. */
    private fun fromExplore(page: (ExploreState) -> BrowseUi?): Flow<BrowseUi> {
        explore.load()
        return explore.state.map { state ->
            page(state) ?: when {
                state.loading -> BrowseUi.Loading
                state.failure != null -> BrowseUi.Failed
                else -> BrowseUi.Empty
            }
        }
    }

    /**
     * Show all: the page YouTube has for the shelf's every card ([browseId], fetched off the main thread); when there is none or it
     * cannot be had, the shelf's own cards, found by its title in the page it was on.
     */
    private fun shelfPage(): Flow<BrowseUi> {
        val id = browseId ?: return shelfFromItsPage()
        return flow {
            emit(BrowseUi.Loading)
            val cards = shelfMore(id, params).getOrNull()?.takeIf { it.isNotEmpty() }
            if (cards != null) emit(grid(HomeShelf(title, cards, layout = layoutOf(cards)), 1)) else emitAll(shelfFromItsPage())
        }
    }

    /** The shelf of this title on the page Show all was tapped on: a mood's or a song's Related page, or the YouTube Music tab or Explore. */
    private fun shelfFromItsPage(): Flow<BrowseUi> {
        if (from == BrowseKind.RELATED) {
            return flow {
                emit(BrowseUi.Loading)
                emit(related(fromId.orEmpty()).fold({ all -> all.firstOrNull { it.title == title }?.let { grid(it, 1) } ?: BrowseUi.Empty }, { BrowseUi.Failed }))
            }
        }
        if (from == BrowseKind.MOOD) {
            return explore.mood(fromId.orEmpty(), fromParams).map { state ->
                when (state) {
                    UiState.Loading -> BrowseUi.Loading
                    is UiState.Error -> BrowseUi.Failed
                    is UiState.Success -> state.data.firstOrNull { it.title == title }?.let { grid(it, 1) } ?: BrowseUi.Empty
                }
            }
        }
        home.start()
        return home.state.combine(explore.state) { state, explored ->
            val shelf = state.shelves.firstOrNull { it.title == title }
            val elsewhere = explored.shelves.firstOrNull { it.title == title }
            when {
                shelf != null -> grid(shelf, state.shelves.indexOf(shelf))
                elsewhere != null -> grid(elsewhere, explored.shelves.indexOf(elsewhere))
                state.loading || state.savedAt == null && state.failure == null -> BrowseUi.Loading
                state.failure != null -> BrowseUi.Failed
                else -> BrowseUi.Empty
            }
        }
    }

    /** Videos as stills; anything else as covers. */
    private fun layoutOf(cards: List<ShelfItem>) = if (cards.all { it.isVideo }) ShelfLayout.VIDEO else ShelfLayout.CARDS

    private fun shelves(shelves: List<HomeShelf>): BrowseUi? {
        val rows = OnlineShelves.rows(shelves, text, art, keyPrefix = "${kind.name}:")
        return if (rows.isEmpty()) null else BrowseUi.Ready(rows)
    }

    /** Every card of [shelf] in a grid (quick-picks rows as square cards). */
    private fun grid(shelf: HomeShelf, index: Int): BrowseUi {
        val kind = OnlineShelves.kindOf(shelf, index).let { if (it == CardKind.ROW) CardKind.SQUARE else it }
        val cards = OnlineShelves.cards(shelf.items, kind, art, text)
        return if (cards.isEmpty()) BrowseUi.Empty else BrowseUi.Ready(cards.map { PageItem.Cell(it) })
    }

    /** The new releases when their own page can't be had: the explore feed's shelf of them, as a grid. */
    private fun newReleases(shelves: List<HomeShelf>): BrowseUi? {
        val shelf = releasesOf(shelves) ?: return null
        return grid(shelf, 1)
    }

    /** The new releases shelf: the one whose Show all opens YouTube's new releases, else the one its heading names so. */
    private fun releasesOf(shelves: List<HomeShelf>) =
        shelves.firstOrNull { it.moreBrowseId == RELEASES_PAGE }
            ?: shelves.firstOrNull { shelf -> RELEASES.any { shelf.title.contains(it, ignoreCase = true) } }

    private fun videosOf(shelves: List<HomeShelf>) =
        shelves.withIndex().firstOrNull { (i, shelf) -> OnlineShelves.kindOf(shelf, i + 1) == CardKind.WIDE }?.value

    /** Explore: new releases, the Charts block, trending videos, two rows of moods; else (none of them) every shelf it has. */
    private fun explorePage(
        shelves: List<HomeShelf>,
        sections: List<MoodGenreSection>,
        chart: Result<ChartsPage>?,
        code: String,
        columns: Int,
    ): List<PageItem> {
        val items = ArrayList<PageItem>()
        val releases = releasesOf(shelves)
        releases?.let {
            // YouTube heads it "Albums & singles" on its new releases page, where that is enough.
            items += PageItem.Header(KEY_NEW_RELEASES, text.releases, showAll = true, showAllDescription = text.showAll(text.releases))
            items += PageItem.Shelf(KEY_NEW_RELEASES, CardKind.SQUARE, OnlineShelves.cards(it.items, CardKind.SQUARE, art, text))
        }
        val top = chart?.getOrNull()?.shelves?.firstOrNull { it.items.isNotEmpty() }
        if (top == null) this.chart = emptyList()
        // The block shows while the chart loads (a small spinner) and once it has rows; a chart that failed is left out.
        if (chart == null || top != null) {
            val name = ChartCountries.nameOf(code, Locale.getDefault(), text.global)
            items += PageItem.ChartsHeader(text.charts, name, text.country(name), text.showAll(text.charts))
            if (top != null) items += ranks("explore-chart", top.items, CHART_PREVIEW) else items += PageItem.More
        }
        val videos = videosOf(shelves)
        videos?.let {
            items += PageItem.Header(
                KEY_TRENDING, it.title, showAll = OnlineShelves.canShowAll(it, CardKind.WIDE), showAllDescription = text.showAll(it.title),
                moreBrowseId = it.moreBrowseId, moreParams = it.moreParams,
            )
            items += PageItem.Shelf(KEY_TRENDING, CardKind.WIDE, OnlineShelves.cards(it.items, CardKind.WIDE, art, text))
        }
        val moods = sections.flatMap { it.items }.take(columns * MOOD_PREVIEW_ROWS)
        if (moods.isNotEmpty()) {
            items += PageItem.Header(KEY_MOODS, text.moods, showAll = true, showAllDescription = text.showAll(text.moods))
            moods.forEach { items += tile(it) }
        }
        if (releases == null && videos == null && moods.isEmpty() && top == null) {
            return if (shelves.isEmpty()) emptyList() else OnlineShelves.rows(shelves, text, art, keyPrefix = "EXPLORE:")
        }
        return items
    }

    /** Charts: one tab per section; the selected one's rows ranked. */
    private fun chartsPage(page: ChartsPage, selected: Int, code: String): BrowseUi? {
        val sections = page.shelves.filter { it.items.isNotEmpty() }
        if (sections.isEmpty()) return null
        val index = selected.coerceIn(0, sections.lastIndex)
        val shown = sections[index]
        chart = emptyList()
        // Genres are playlists: cards to open, with no place in a chart.
        val lists = shown.items.all { it.videoId == null && it.browseId?.startsWith("VL") == true }
        val items = if (lists) OnlineShelves.cards(shown.items, CardKind.SQUARE, art, text).map { PageItem.Cell(it) } else ranks("chart:${shown.title}", shown.items)
        val countries = countriesOf(page)
        val name = countries.firstOrNull { it.code == code }?.name ?: ChartCountries.nameOf(code, Locale.getDefault(), text.global)
        return BrowseUi.Ready(items, tabs = sections.map { it.title }, tab = index, countries = countries, country = name)
    }

    /** The first [count] of [items] with their places; a tap on one plays on through all of them. */
    private fun ranks(key: String, items: List<ShelfItem>, count: Int = items.size): List<PageItem> {
        val cards = OnlineShelves.cards(items, CardKind.ROW, art, text)
        chart = cards.mapNotNull { (it.target as? CardTarget.Play)?.song }
        return cards.take(count).mapIndexed { i, card -> PageItem.Rank("$key:${card.key}", (i + 1).toString(), card) }
    }

    private fun countriesOf(page: ChartsPage?): List<CountryChoice> {
        val listed = page?.countries.orEmpty()
        if (listed.isNotEmpty()) return listed.map { CountryChoice(it.code, it.name) }
        return ChartCountries.ALL.map { CountryChoice(it, ChartCountries.nameOf(it, Locale.getDefault(), text.global)) }
    }

    /** Moods & genres: each section's tiles under its heading. */
    private fun moods(sections: List<MoodGenreSection>): BrowseUi? {
        val items = ArrayList<PageItem>()
        sections.forEach { section ->
            if (section.items.isEmpty()) return@forEach
            items += PageItem.Header("mood:${section.title}", section.title, showAll = false, showAllDescription = "")
            section.items.forEach { items += tile(it) }
        }
        return if (items.isEmpty()) null else BrowseUi.Ready(items)
    }

    private fun tile(mood: MoodGenre): PageItem.Tile {
        val card = ShelfCard(
            key = "mood:${mood.browseId}:${mood.params}",
            kind = CardKind.SQUARE,
            title = mood.title,
            subtitle = "",
            art = mood.thumbnailUrl.cardArtworkAt(art.card),
            target = CardTarget.Mood(mood.browseId, mood.params, mood.title),
            moreDescription = mood.title,
        )
        return PageItem.Tile(card, mood.stripeColor?.let { (it or OPAQUE).toInt() })
    }

    /** Mixes: the named mixes as large stills, the listener's own as a grid, a shelf per mood. */
    private fun mixes(mixes: com.fahadali.onemusic.engine.youtube.explore.MixSections): BrowseUi? {
        val items = ArrayList<PageItem>()
        if (mixes.stations.isNotEmpty()) {
            items += PageItem.Header("mixes:stations", text.stations, showAll = false, showAllDescription = "")
            items += PageItem.Shelf("mixes:stations", CardKind.WIDE, OnlineShelves.cards(mixes.stations, CardKind.WIDE, art, text))
        }
        if (mixes.yours.isNotEmpty()) {
            items += PageItem.Header("mixes:yours", text.yours, showAll = false, showAllDescription = "")
            OnlineShelves.cards(mixes.yours, CardKind.SQUARE, art, text).forEach { items += PageItem.Cell(it) }
        }
        mixes.moods.forEach { mood ->
            if (mood.items.isEmpty()) return@forEach
            items += PageItem.Header("mixes:${mood.key}", mood.name, showAll = false, showAllDescription = "")
            items += PageItem.Shelf("mixes:${mood.key}", CardKind.SQUARE, OnlineShelves.cards(mood.items, CardKind.SQUARE, art, text))
        }
        return if (items.isEmpty()) null else BrowseUi.Ready(items)
    }

    companion object {
        const val KEY_KIND = "browse:kind"
        const val KEY_TITLE = "browse:title"
        const val KEY_SUBTITLE = "browse:subtitle"
        const val KEY_ID = "browse:browseId"
        const val KEY_PARAMS = "browse:params"
        const val KEY_TAB = "browse:tab"
        const val KEY_FROM = "browse:from"
        const val KEY_FROM_ID = "browse:fromId"
        const val KEY_FROM_PARAMS = "browse:fromParams"

        /** Explore's blocks: their headings' Show all opens these pages. */
        const val KEY_NEW_RELEASES = "explore:releases"
        const val KEY_TRENDING = "explore:trending"
        const val KEY_MOODS = "explore:moods"

        /** YouTube Music's page of every new album and single. */
        private const val RELEASES_PAGE = "FEmusic_new_releases_albums"
        private val RELEASES = listOf("release", "new albums")
        private const val CHART_PREVIEW = 5
        private const val MOOD_PREVIEW_ROWS = 2
        private const val OPAQUE = 0xFF000000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app: Application = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!
                val graph = app.graph
                val actions = graph.playbackActions
                BrowsePageViewModel(
                    handle = createSavedStateHandle(),
                    home = graph.onlineHome,
                    explore = graph.onlineExplore,
                    charts = graph.onlineCharts,
                    country = graph.settings.flow(Keys.CHARTS_COUNTRY),
                    setCountry = { graph.settings[Keys.CHARTS_COUNTRY] = it },
                    network = graph.runtime.network,
                    text = ResourceBrowseText(app),
                    art = YouTubeMusicViewModel.artSizes(app.resources),
                    play = { song, source -> actions.playOne(song, source) },
                    playFrom = { songs, at, source -> actions.playFromList(songs, at, source) != QueueAddResult.FAILED },
                    shelfMore = { id, params -> graph.onlineShelfMore(id, params) },
                    related = { id -> graph.onlineRelated(id) },
                )
            }
        }
    }
}

class ResourceBrowseText(private val app: Application) : BrowseText, ShelfText by ResourceShelfText(app.resources) {
    override val releases: String get() = app.getString(R.string.ytm_chip_new_releases)
    override val charts: String get() = app.getString(R.string.ytm_chip_charts)
    override val moods: String get() = app.getString(R.string.ytm_chip_moods)
    override val global: String get() = app.getString(R.string.charts_global)
    override fun country(name: String): String = app.getString(R.string.charts_country_description, name)
    override val stations: String get() = app.getString(R.string.browse_mixes_stations)
    override val yours: String get() = app.getString(R.string.browse_mixes_yours)
}
