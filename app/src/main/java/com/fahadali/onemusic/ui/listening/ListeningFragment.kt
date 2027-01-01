package com.fahadali.onemusic.ui.listening

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.resolveListened
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.engine.soundtrack.Soundtrack
import com.fahadali.onemusic.engine.stats.Heard
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.engine.stats.ListeningSummary
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.share.ListeningCard
import com.fahadali.onemusic.share.ShareFiles
import com.fahadali.onemusic.ui.browse.BrowseKind
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.ui.common.leaveTopRoom
import com.fahadali.onemusic.ui.common.lit
import com.fahadali.onemusic.ui.common.seeThroughBar
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.library.SongPages
import com.fahadali.onemusic.ui.shell.openPage
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Your listening, told as a brief: how long this week, month, year and altogether, when, and to what most, a sentence to each over a
 * see-through card ([BriefCard]) on the light of the time of day ([BriefLight]); and a picture of it to share. As it opens the headline
 * comes letter by letter ([BriefText]), then the cards rise. All of it is worked out on the phone from what the phone keeps ([com.fahadali.onemusic.engine.stats.ListeningStore]); nothing is sent anywhere.
 */
class ListeningFragment : OpenedPage(PageAddress.Kind.LISTENING) {

    override val layout: Int get() = R.layout.activity_listening

    private var list: RecyclerView by ofView()
    private var words: ListeningText by ofView()
    private var adapter: Page by ofView()
    private var months: List<StoredBucket>? = null
    private var period = ListeningPeriod.MONTH
    private var summary: ListeningSummary? = null
    private var allSongs = false
    private var share: MenuItem? = null

    /** The headline is to come letter by letter when it is next shown. */
    private var telling = false

    /** How far the cards have come in, in milliseconds; null: they are in. */
    private var rising: Float? = null
    private var riser: ValueAnimator? = null

    /** Music for today is right under the headline and not at the end: the page was opened for it. */
    private var musicFirst = false

    /** The card of it that is being made. */
    private var making: SoundtrackCard? = null
    private var maker: Job? = null

    override fun onPage(view: View, saved: Bundle?) {
        words = ListeningText(resources)
        adapter = Page()
        period = (saved ?: arguments)?.getString(KEY_PERIOD)?.let(ListeningPeriod::valueOf) ?: ListeningPeriod.MONTH
        allSongs = saved?.getBoolean(KEY_ALL) ?: false
        callIt(getString(R.string.listening_title))
        list = view.findViewById(R.id.listening_list)
        list.dissolveAtEnds(underBar = true)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        view.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft && summary != null && wide() != adapter.wide) v.post { if (this.view != null) show(animate = false) }
        }
        letThrough()
        musicFirst = arguments?.getBoolean(KEY_MUSIC_FIRST) == true
        if (saved == null && ValueAnimator.areAnimatorsEnabled()) {
            telling = true
            rising = 0f
            list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) = place(view)
                override fun onChildViewDetachedFromWindow(view: View) = Unit
            })
        }
        list.itemAnimator = null
        chrome.floatBar(list, setTopRoom = list::leaveTopRoom)
        onceBarIsSetUp {
            share = frame.toolbar.menu.add(Menu.NONE, R.id.menu_share, 0, R.string.menu_share).apply {
                setIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_share_outline)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                isVisible = summary?.empty == false
            }
            frame.toolbar.setOnMenuItemClickListener { shareCard(); true }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            months = requireContext().graph.listening.exportAll()
            show(animate = false)
        }
    }

    override fun onBottomRoom(room: Int) = list.updatePadding(bottom = room)

    override fun save(out: Bundle) {
        out.putString(KEY_PERIOD, period.name)
        out.putBoolean(KEY_ALL, allSongs)
        chrome.save(out)
    }

    override fun playAll() = playTop(0)

    override fun onDestroyView() {
        riser?.cancel()
        riser = null
        making = null
        rising = null
        super.onDestroyView()
        share = null
    }

    private fun show(animate: Boolean) {
        val months = months ?: return
        val now = ListeningSummary.of(months, period, LocalDate.now(), WeekFields.of(Locale.getDefault()).firstDayOfWeek)
        summary = now
        val nothing = months.all { it.days.values.sum() < ListeningSummary.ENOUGH_MS }
        share?.isVisible = !now.empty
        playable = now.songs.isNotEmpty()
        val wide = wide()
        val side = resources.getDimensionPixelSize(if (wide) R.dimen.listening_side_wide else R.dimen.listening_side)
        list.setPadding(side, list.paddingTop, side, list.paddingBottom)
        adapter.show(if (nothing) listOf(Row.First) + music(SoundtrackCard.AT_FIRST) else rowsOf(now, wide), wide, animate)
    }

    /** Room for two columns: unfolded, a tablet, a phone on its side. */
    private fun wide(): Boolean = requireView().width >= resources.getDimensionPixelSize(R.dimen.brief_two_columns)

    /** The light lies behind all of the page, its bar too. */
    private fun letThrough() {
        frame.background = BriefLight(requireContext())
        frame.seeThroughBar()
    }

    /** The cards come out of nothing and rise, [after] the sentence over them stands. */
    private fun rise(after: Long) {
        if (rising == null || riser != null) return
        riser = ValueAnimator.ofFloat(0f, SHOW_MS).apply {
            duration = SHOW_MS.toLong()
            startDelay = after
            interpolator = LinearInterpolator()
            addUpdateListener {
                rising = it.animatedValue as Float
                list.children.forEach(::place)
                list.invalidate()
            }
            doOnEnd {
                rising = null
                if (view != null) list.children.forEach(::place)
            }
            start()
        }
    }

    /** What is under the headline, as far as it has come in. */
    private fun place(row: View) {
        val at = rising
        // Without a headline (nothing heard in this time) nothing waits for it.
        val under = adapter.headline >= 0 && list.getChildAdapterPosition(row) > adapter.headline
        row.alpha = if (at == null || !under) 1f else at / SHOW_MS
        row.translationY = if (at == null || !under) 0f else (1f - RISE.getInterpolation((at / RISE_MS).coerceAtMost(1f))) * resources.getDimension(R.dimen.brief_rise)
    }

    /** The page from top to bottom; [wide], the cards in two columns of about the same height. */
    private fun rowsOf(s: ListeningSummary, wide: Boolean): List<Row> = buildList {
        add(Row.Periods)
        if (s.empty) {
            add(Row.Nothing)
            addAll(music())
            return@buildList
        }
        add(Row.Hero(s))
        if (musicFirst) addAll(music())
        val days = listOf(Row.Saying(words.best(s)), Row.Card(Row.Days(s)), Row.Card(Row.Figures(s)))
        val songs = if (s.songs.isEmpty()) emptyList() else {
            val action = if (s.songs.size > FEW) getString(if (allSongs) R.string.listening_show_less else R.string.listening_show_all) else null
            val top = s.songs.take(if (allSongs) MANY else FEW).mapIndexed(Row::Song)
            listOf(Row.Saying(words.topSong(s.songs.first())), Row.Card(listOf(Row.Heading(getString(R.string.listening_top_songs), action)) + top))
        }
        val artists = if (s.artists.isEmpty()) emptyList() else listOf(
            Row.Saying(words.topArtist(s.artists.first())),
            Row.Card(Row.Heading(getString(R.string.listening_top_artists)), Row.Shelf(s.artists.take(SHELF), round = true)),
        )
        val albums = if (s.albums.isEmpty()) emptyList() else listOf(
            Row.Saying(words.topAlbum(s.albums.first())),
            Row.Card(Row.Heading(getString(R.string.listening_top_albums)), Row.Shelf(s.albums.take(SHELF), round = false)),
        )
        val hours = if (s.hours.none { it > 0 }) emptyList() else listOf(
            Row.Saying(words.topHour(s, android.text.format.DateFormat.is24HourFormat(requireContext()))),
            Row.Card(Row.Heading(getString(R.string.listening_by_hour)), Row.Hours(s)),
        )
        if (wide) add(Row.Columns(days + artists + albums, songs + hours)) else addAll(days + songs + artists + albums + hours)
        if (!musicFirst) addAll(music())
        add(Row.Note)
    }

    private fun music(cards: List<SoundtrackCard> = SoundtrackCard.entries) = listOf(
        Row.Saying(getString(R.string.soundtrack_says)),
        Row.Card(Row.Heading(getString(R.string.soundtrack_title)), Row.Mixes(Mood.at(LocalTime.now().hour), cards)),
    )

    /** What the page is made of. [loose]: it lies on the page itself, in line with what is on the cards. */
    private sealed class Row(val loose: Boolean = false) {
        data object Periods : Row()
        data object Nothing : Row(loose = true)

        /** In place of the headline while nothing was ever played. */
        data object First : Row(loose = true)
        data object Note : Row(loose = true)
        class Hero(val summary: ListeningSummary) : Row(loose = true)

        /** What the next card shows, in a sentence. */
        class Saying(val words: String) : Row(loose = true)
        class Card(val rows: List<Row>) : Row() {
            constructor(vararg rows: Row) : this(rows.toList())
        }
        class Columns(val first: List<Row>, val second: List<Row>) : Row()

        /** These lie on cards. */
        class Days(val summary: ListeningSummary) : Row()
        class Figures(val summary: ListeningSummary) : Row()
        class Hours(val summary: ListeningSummary) : Row()
        class Heading(val title: String, val action: String? = null) : Row()
        class Song(val index: Int, val heard: Heard) : Row()
        class Shelf(val heard: List<Heard>, val round: Boolean) : Row()
        class Mixes(val mood: Mood, val cards: List<SoundtrackCard>) : Row()
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    private inner class Page : RecyclerView.Adapter<Holder>() {
        private var rows: List<Row> = emptyList()
        private var moving = false
        var wide = false
            private set

        fun show(rows: List<Row>, wide: Boolean, animate: Boolean) {
            this.rows = rows
            this.wide = wide
            moving = animate
            notifyDataSetChanged()
            list.post { moving = false }
        }

        /** Where the headline is. */
        val headline: Int get() = rows.indexOfFirst { it is Row.Hero }

        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = kindOf(rows[position])

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(make(parent, viewType))

        override fun onBindViewHolder(holder: Holder, position: Int) = bind(holder.itemView, rows[position])

        private fun kindOf(row: Row): Int = when (row) {
            Row.Periods -> R.layout.item_listening_periods
            is Row.Hero, Row.First -> R.layout.item_listening_hero
            is Row.Saying -> R.layout.item_listening_saying
            is Row.Card -> CARD
            is Row.Columns -> COLUMNS
            is Row.Figures -> R.layout.item_listening_figures
            is Row.Days, is Row.Hours -> R.layout.item_listening_bars
            is Row.Heading -> R.layout.item_library_section_action
            is Row.Song -> R.layout.item_listening_song
            is Row.Shelf, is Row.Mixes -> R.layout.item_listening_shelf
            Row.Nothing, Row.Note -> R.layout.item_library_caption
        }

        private fun make(parent: ViewGroup, kind: Int): View {
            val ctx = parent.context
            fun below(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = top }
            return when (kind) {
                CARD -> BriefCard(ctx).apply { layoutParams = below(resources.getDimensionPixelSize(R.dimen.brief_card_gap)) }
                COLUMNS -> LinearLayout(ctx).apply {
                    layoutParams = below(0)
                    isBaselineAligned = false
                    repeat(2) { i ->
                        addView(
                            LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (i > 0) marginStart = resources.getDimensionPixelSize(R.dimen.brief_columns_gap)
                            },
                        )
                    }
                }
                else -> LayoutInflater.from(ctx).inflate(kind, parent, false)
            }
        }

        /** [rows] one below the other in [place]. */
        private fun fill(place: LinearLayout, rows: List<Row>) {
            place.removeAllViews()
            for (row in rows) place.addView(make(place, kindOf(row)).also { bind(it, row) })
        }

        private fun bind(view: View, row: Row) {
            if (row.loose) view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                resources.getDimensionPixelSize(R.dimen.brief_loose).let { marginStart = it; marginEnd = it }
            }
            when (row) {
                Row.Periods -> bindPeriods(view)
                Row.Nothing, Row.Note -> (view as TextView).run {
                    setText(if (row == Row.Note) R.string.listening_note else R.string.listening_nothing_yet)
                    setTextColor(context.getColor(R.color.brief_fine))
                    setPaddingRelative(0, paddingTop, 0, paddingBottom)
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                }
                is Row.Hero -> bindHero(view, row.summary)
                Row.First -> {
                    view.findViewById<TextView>(R.id.listening_total).setText(R.string.listening_empty_title)
                    view.findViewById<TextView>(R.id.listening_compared).run { setText(R.string.listening_empty_text); isVisible = true }
                }
                is Row.Saying -> (view as TextView).text = row.words
                is Row.Card -> fill(view as LinearLayout, row.rows)
                is Row.Columns -> {
                    fill((view as ViewGroup).getChildAt(0) as LinearLayout, row.first)
                    fill(view.getChildAt(1) as LinearLayout, row.second)
                }
                is Row.Figures -> bindFigures(view, row.summary)
                is Row.Days -> bindDays(view as BarsView, row.summary, moving)
                is Row.Hours -> bindHours(view as BarsView, row.summary, moving)
                is Row.Heading -> bindHeading(view, row)
                is Row.Song -> bindSong(view, row)
                is Row.Shelf -> bindShelf(view, row)
                is Row.Mixes -> {
                    val room = list.width - list.paddingLeft - list.paddingRight - 2 * resources.getDimensionPixelSize(R.dimen.brief_card_inner)
                    SoundtrackCard.fill(view.findViewById(R.id.listening_shelf), row.cards, row.mood, making, room) { play(it, row.mood) }
                }
            }
        }
    }

    private fun bindPeriods(view: View) {
        val row = view.findViewById<LinearLayout>(R.id.listening_periods)
        if (row.childCount == 0) {
            for (one in ListeningPeriod.entries) {
                val chip = Chips.make(requireContext(), words.period(one)) {
                    if (period == one) return@make
                    Haptics.tick(it)
                    period = one
                    allSongs = false
                    telling = true
                    show(animate = true)
                }
                chip.tag = one
                row.addView(chip, LinearLayout.LayoutParams(0, resources.getDimensionPixelSize(R.dimen.touch_min), 1f).apply {
                    if (row.childCount > 0) marginStart = resources.getDimensionPixelSize(R.dimen.online_chip_gap)
                })
                Chips.share(chip)
            }
        }
        for (i in 0 until row.childCount) row.getChildAt(i).let { Chips.mark(it as TextView, it.tag == period) }
    }

    private fun bindHero(view: View, s: ListeningSummary) {
        val headline = view.findViewById<BriefText>(R.id.listening_total)
        val sentence = view.findViewById<BriefText>(R.id.listening_compared)
        headline.text = words.headline(s)
        sentence.text = words.compared(s)
        sentence.isVisible = sentence.text.isNotEmpty()
        if (!telling) return
        telling = false
        headline.comeIn(BriefText.Way.HEADLINE)
        if (sentence.isVisible) sentence.comeIn(BriefText.Way.SENTENCE)
        rise(after = BriefText.Way.SENTENCE.lengthOf(sentence.text))
    }

    private fun bindFigures(view: View, s: ListeningSummary) {
        fun figure(id: Int, value: Int, label: Int) {
            val box = view.findViewById<View>(id)
            box.findViewById<TextView>(R.id.figure_value).text = value.toString()
            box.findViewById<TextView>(R.id.figure_label).setText(label)
        }
        figure(R.id.listening_songs, s.songCount, R.string.listening_songs)
        figure(R.id.listening_artists, s.artistCount, R.string.listening_artists)
        figure(R.id.listening_streak, s.streak, R.string.listening_streak)
    }

    private fun bindDays(view: BarsView, s: ListeningSummary, animate: Boolean) {
        view.show(
            s.bars.map { BarsView.Bar(it.ms, words.tick(it, s.period, s.bars.size), getString(R.string.listening_bar, words.day(it), words.length(it.ms))) },
            unit = if (s.bars.first().monthLong) HOUR_MS else HALF_HOUR_MS, scale = ::scale, animate = animate,
        )
        val best = s.bars.maxBy { it.ms }
        view.contentDescription = getString(R.string.listening_bars_spoken, words.day(best), words.length(best.ms))
    }

    private fun bindHours(view: BarsView, s: ListeningSummary, animate: Boolean) {
        val full = android.text.format.DateFormat.is24HourFormat(requireContext())
        view.show(
            s.hours.mapIndexed { h, ms -> BarsView.Bar(ms, if (h % 6 == 0) words.hour(h, full) else "", getString(R.string.listening_bar, words.hour(h, full), words.length(ms))) },
            unit = HALF_HOUR_MS, scale = ::scale, animate = animate,
        )
        val best = s.hours.indices.maxBy { s.hours[it] }
        view.contentDescription = getString(R.string.listening_bars_spoken, words.hour(best, full), words.length(s.hours[best]))
    }

    /** The scale's figures: "30 min", "2 h". */
    private fun scale(ms: Long): String =
        if (ms % HOUR_MS == 0L) getString(R.string.listening_scale_hours, (ms / HOUR_MS).toInt()) else getString(R.string.listening_scale_minutes, (ms / 60_000).toInt())

    /** A card's title, in line with what is under it. */
    private fun bindHeading(view: View, row: Row.Heading) {
        val label = view.findViewById<TextView>(R.id.section_label)
        val action = view.findViewById<TextView>(R.id.section_action)
        label.setPaddingRelative(0, 0, label.paddingEnd, 0)
        label.text = row.title
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_SP)
        label.typeface = OneUiFont.of(OneUiFont.SEMI_BOLD)
        label.setTextColor(view.context.getColor(R.color.brief_text))
        val apart = resources.getDimensionPixelSize(R.dimen.space_s)
        label.updateLayoutParams<LinearLayout.LayoutParams> {
            gravity = android.view.Gravity.CENTER_VERTICAL
            bottomMargin = if (row.action == null) apart else 0
        }
        action.isVisible = row.action != null
        if (row.action == null) return
        // The word is tall enough for a finger; that much less room is over and under it.
        view.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = -apart * 2 }
        // It ends where the page does.
        action.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginEnd = -action.paddingEnd }
        action.text = row.action
        action.setOnClickListener {
            allSongs = !allSongs
            show(animate = false)
        }
    }

    private fun bindSong(view: View, row: Row.Song) {
        val heard = row.heard
        view.findViewById<TextView>(R.id.listening_rank).text = (row.index + 1).toString()
        view.findViewById<TextView>(R.id.listening_title).text = heard.name
        view.findViewById<TextView>(R.id.listening_line).text = getString(R.string.track_row_subtitle, heard.line, words.plays(heard.plays))
        picture(view.findViewById(R.id.listening_art_box), view.findViewById(R.id.listening_art), heard.art, round = false, radius = R.dimen.track_art_radius)
        view.background = ThemeColors.roundedRipple(view.context, ROW_RADIUS_DP)
        view.contentDescription = getString(R.string.listening_song_spoken, row.index + 1, heard.name, heard.line, words.plays(heard.plays))
        view.setOnClickListener { playTop(row.index) }
    }

    private fun bindShelf(view: View, row: Row.Shelf) {
        val shelf = view.findViewById<LinearLayout>(R.id.listening_shelf)
        shelf.removeAllViews()
        val inflater = LayoutInflater.from(shelf.context)
        for (heard in row.heard) {
            val card = inflater.inflate(R.layout.item_listening_card, shelf, false)
            card.findViewById<TextView>(R.id.listening_title).apply {
                text = heard.name
                gravity = if (row.round) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
            }
            card.findViewById<TextView>(R.id.listening_line).apply {
                text = words.length(heard.ms)
                gravity = if (row.round) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
            }
            picture(card.findViewById(R.id.listening_art_box), card.findViewById(R.id.listening_art), heard.art, row.round, radius = R.dimen.tile_radius)
            card.contentDescription = getString(R.string.row_description, heard.name, words.length(heard.ms))
            card.background = ThemeColors.roundedRipple(card.context, CARD_RADIUS_DP)
            card.setOnClickListener { open(heard, artist = row.round) }
            shelf.addView(card)
        }
    }

    private fun picture(box: View, art: ImageView, uri: String?, round: Boolean, radius: Int) {
        val outline = resources.getDimensionPixelSize(R.dimen.art_outline)
        if (round) Artwork.styleCircle(box, outline) else Artwork.styleBox(box, resources.getDimension(radius), outline)
        Artwork.load(art, uri)
    }

    private suspend fun songs(heard: List<Heard>): List<Song> {
        val library = requireContext().graph.librarySource.current() as? LibraryState.Ready
        return withContext(Dispatchers.Default) {
            heard.mapNotNull { one -> one.track?.let { library?.resolveListened(it.id, it.title, it.artist, it.album, it.art) } }
        }
    }

    /** The top songs play, from the [index]th. */
    private fun playTop(index: Int) {
        val s = summary ?: return
        val from = s.songs.getOrNull(index) ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val all = songs(s.songs)
            val first = songs(listOf(from)).firstOrNull()
            val at = all.indexOfFirst { it.videoId == first?.videoId }
            val source = QueueSource(getString(R.string.listening_top_songs), PlaybackSourceType.LIBRARY)
            if (at < 0 || !requireContext().graph.playbackActions.playContext(all, at, source, shuffle = false)) say(R.string.play_failed)
        }
    }

    /** A mix is made, or today's taken again, and plays; the listener may keep it. Tapped while another one is made, that one is let go. */
    private fun play(card: SoundtrackCard, mood: Mood) {
        val kind = card.soundtrack ?: return BrowsePageFragment.open(requireActivity(), BrowseKind.NEW_RELEASES, getString(BrowseKind.NEW_RELEASES.titleRes))
        if (making == card) return
        maker?.cancel()
        making = card
        SoundtrackCard.mark(list, card)
        maker = viewLifecycleOwner.lifecycleScope.launch {
            val graph = requireContext().graph
            val name = getString(card.name(mood))
            val mix = graph.soundtracks.of(kind, mood)
            val songs = mix.songs
            val plays = songs.isNotEmpty() && graph.playbackActions.playContext(songs, 0, QueueSource(name, PlaybackSourceType.EXPLORE), shuffle = false)
            making = null
            SoundtrackCard.mark(list, null)
            when {
                songs.isEmpty() -> say(
                    when {
                        mix.missed -> R.string.soundtrack_failed
                        kind == Soundtrack.YOUR_ARTISTS -> R.string.soundtrack_nothing_new
                        else -> R.string.soundtrack_too_early
                    },
                )
                !plays -> say(R.string.play_failed)
                else -> Snackbar.make(list, getString(R.string.soundtrack_playing, name), Snackbar.LENGTH_LONG)
                    .setAction(R.string.soundtrack_save) { keep(name, songs) }.aboveFloating(list).lit().show()
            }
        }
    }

    /** The mix as one of the listener's playlists, with its day: tomorrow's is another one. */
    private fun keep(name: String, songs: List<Song>) {
        val title = getString(R.string.soundtrack_saved_name, name, words.date(LocalDate.now()))
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = requireContext().graph.playlists.create(title, songs) != null
            say(if (saved) R.string.soundtrack_saved else R.string.soundtrack_save_failed)
        }
    }

    /** An artist's or album's page, found through the song of theirs heard most. */
    private fun open(heard: Heard, artist: Boolean) {
        val activity = requireActivity()
        viewLifecycleOwner.lifecycleScope.launch {
            val song = songs(listOf(heard)).firstOrNull()
            val found = song?.let(::SongPages)
            val page = if (artist) found?.takeIf { it.hasArtist }?.artist(activity) else found?.takeIf { it.hasAlbum }?.album(activity)
            when {
                page != null -> activity.openPage(page)
                // YouTube Music's page of theirs is not known from the history: their most played song instead.
                song != null -> activity.graph.playbackActions.playOne(song, QueueSource(heard.name, PlaybackSourceType.LIBRARY))
                else -> say(R.string.play_failed)
            }
        }
    }

    private fun shareCard() {
        val s = summary?.takeIf { !it.empty } ?: return
        val activity = requireActivity()
        val words = words
        viewLifecycleOwner.lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { ShareFiles.writePicture(activity, ListeningCard.draw(activity, s, words, LocalDate.now())) }.getOrNull()
            }
            if (file == null) say(R.string.listening_share_failed)
            else startActivity(ShareFiles.chooser(activity, file, ShareFiles.PICTURE_MIME, getString(R.string.menu_share)))
        }
    }

    private fun say(text: Int) = list.snack(text)

    companion object {
        /** Also an argument: the period the page opens with. */
        const val KEY_PERIOD = "listening:period"
        private const val KEY_ALL = "listening:all"

        /** An argument: Music for today comes first. */
        const val KEY_MUSIC_FIRST = "listening:music_first"

        /** The rows that are made here and not from a layout. */
        private const val CARD = 1
        private const val COLUMNS = 2

        private const val TITLE_SP = 17f
        private const val FEW = 5
        private const val MANY = 50
        private const val SHELF = 15
        private const val HOUR_MS = 3_600_000L
        private const val HALF_HOUR_MS = 1_800_000L

        /** The cards coming in: how long until they are all there, and until they are in their place. */
        private const val SHOW_MS = 950f
        private const val RISE_MS = 500f
        private val RISE = PathInterpolator(0.22f, 0.25f, 0f, 1f)

        private const val ROW_RADIUS_DP = 14f
        private const val CARD_RADIUS_DP = 16f

        fun open(activity: Activity) = activity.openPage(PageAddress(PageAddress.Kind.LISTENING))
    }
}
