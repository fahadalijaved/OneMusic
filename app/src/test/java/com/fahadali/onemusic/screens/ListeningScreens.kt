package com.fahadali.onemusic.screens

import android.view.View
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.soundtrack.SoundtrackFetchers
import com.fahadali.onemusic.engine.soundtrack.Soundtracks
import com.fahadali.onemusic.engine.stats.DayStats
import com.fahadali.onemusic.engine.stats.ListeningPeriod
import com.fahadali.onemusic.engine.stats.ListeningSummary
import com.fahadali.onemusic.engine.stats.NameEntry
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.share.ListeningCard
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.listening.ListeningText
import com.fahadali.onemusic.ui.listening.SoundtrackCard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals

/** Your listening, on two months of made-up listening to the made-up songs. */
object ListeningScreens {

    private const val MINUTE = 60_000L

    fun seed() {
        LibraryScreens.seedSongs()
        val today = LocalDate.now()
        runBlocking { Screens.app().graph.listening.importAll(listOf(month(YearMonth.from(today), today.dayOfMonth), month(YearMonth.from(today).minusMonths(1), 30))) }
    }

    private fun month(month: YearMonth, days: Int): StoredBucket {
        val songs = LibraryScreens.songs()
        val perDay = (1..days).associateWith { day -> ((day * 37) % 90 + if (day % 6 == 0) 0 else 12).toLong() * MINUTE }
        val date = { day: Int -> month.atDay(day).toString() }
        return StoredBucket(
            month = month.toString(),
            tracks = songs.mapIndexed { i, song ->
                val on = (1..days).filter { it % (i + 2) == 0 }
                TrackEntry(song.videoId, song.title, song.artist, song.albumName, LibraryGroups.albumKeyOf(song), song.thumbnailUrl,
                    ms = on.size * 9 * MINUTE, plays = on.size * 3, days = on.associateTo(LinkedHashMap()) { date(it) to DayStats(9 * MINUTE, 3) })
            },
            artists = songs.groupBy { it.artist }.entries.mapIndexed { i, (artist, theirs) ->
                val on = (1..days).filter { it % (i + 1) == 0 }
                NameEntry(LibraryGroups.artistKey(artist), artist, art = theirs.first().thumbnailUrl, ms = on.size * 20 * MINUTE, plays = on.size,
                    days = on.associateTo(LinkedHashMap()) { date(it) to DayStats(20 * MINUTE, 1) })
            },
            albums = songs.filter { it.albumName != null }.groupBy { it.albumName!! }.entries.mapIndexed { i, (album, its) ->
                NameEntry(LibraryGroups.albumKeyOf(its.first())!!, album, its.first().artist, its.first().thumbnailUrl, ms = (9 - i) * 30 * MINUTE, plays = 9 - i,
                    days = linkedMapOf(date(days) to DayStats((9 - i) * MINUTE, 1)))
            },
            hours = List(24) { h -> if (h in 7..23) ((h * 53) % 60 + 10L) * MINUTE * 3 else 0L },
            days = perDay,
        )
    }

    private fun page(name: String, seed: () -> Unit, down: Float = 0f, after: Long = 2_800, then: (RecyclerView) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        Pages.on<ListeningFragment>(PageAddress(PageAddress.Kind.LISTENING)) { a, page ->
            Screens.systemBars(a)
            // The headline comes letter by letter, then the cards.
            Screens.settle(after)
            if (down > 0f) {
                val list = page.find<RecyclerView>(R.id.listening_list)
                list.scrollBy(0, (list.height * down).toInt())
                Screens.settle(800)
            }
            then(page.find(R.id.listening_list))
            println("SCREENS $name: ${Screens.texts(page.requireView())}")
            Screens.shot(a, name)
        }
    }

    fun month() = page("listening", ::seed)

    fun monthEnd() = page("listening-2", ::seed, down = 0.6f)

    /** As far down as it goes: nothing stays under the player's bar. */
    fun monthBottom() = page("listening-3", ::seed, down = 9f)

    /** Music for today made of made-up songs, without the network; [online] false: nothing comes; [wait]: how long it takes. */
    fun useSoundtracks(online: Boolean = true, wait: suspend () -> Unit = {}) {
        val app = Screens.app()
        val songs = (1..12).map { Song(videoId = "vnewsong%03d".format(it), title = "New song $it", artist = "Artist $it", thumbnailUrl = null) }
        fun <T> come(what: T): Result<T> = if (online) Result.success(what) else Result.failure(java.io.IOException("offline"))
        val played = TrackEntry("vplayed0001", "Low Tide", "Marlow Fen", ms = MINUTE, plays = 9)
        app.graph.soundtracks = Soundtracks(
            File(app.cacheDir, "soundtracks-${System.nanoTime()}.json"), app.graph.appScope,
            history = { listOf(StoredBucket(month = YearMonth.now().toString(), tracks = listOf(played))) }, favourites = { emptyList() },
            fetch = SoundtrackFetchers(
                radio = { wait(); come(songs) }, seedFor = { Result.success(it) }, artistNamed = { come(null) }, artist = { Result.failure(java.io.IOException("none")) },
                moodShelves = { come(emptyList()) }, songsOf = { come(emptyList()) },
            ),
        )
    }

    /** Opened from the daily brief: Music for today comes first. */
    fun music() = onMusic("listening-music")

    /** One of its cards is being made. */
    fun musicMaking() = onMusic("listening-music-making", then = { page -> SoundtrackCard.mark(page.find(R.id.listening_list), SoundtrackCard.LONG_MIX) })

    /** A tap plays the mix and offers to keep it. */
    fun musicPlays() = onMusic("listening-music-plays", { LibraryScreens.usePlayer(LibraryScreens.StillPlayer(emptyList(), 0, playing = false, buffering = false, positionMs = 0, durationMs = 0)) }) { page ->
        val card = page.find<RecyclerView>(R.id.listening_list).findViewWithTag<View>(SoundtrackCard.NEW_TO_YOU)
        card.performClick()
        fun said() = page.requireActivity().window.decorView.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
        Screens.settleUntil { said() != null }
        assertEquals("Playing: Songs new to you", said().text.toString())
        page.requireActivity().window.decorView.findViewById<View>(com.google.android.material.R.id.snackbar_action).performClick()
        val playlists = Screens.app().graph.playlists
        Screens.settleUntil { playlists.playlists.value.orEmpty().any { it.entries.size == 12 } }
        val kept = playlists.playlists.value.orEmpty().single { it.entries.size == 12 }
        assertTrue(kept.title, kept.title.startsWith("Songs new to you, "))
        Screens.settle(600)
    }

    private fun onMusic(name: String, before: () -> Unit = {}, then: (ListeningFragment) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        useSoundtracks()
        before()
        Pages.on<ListeningFragment>(PageAddress(PageAddress.Kind.LISTENING, bundleOf(ListeningFragment.KEY_MUSIC_FIRST to true))) { a, page ->
            Screens.systemBars(a)
            Screens.settle(2_800)
            then(page)
            println("SCREENS $name: ${Screens.texts(page.requireView())}")
            Screens.shot(a, name)
        }
    }

    /** The first of a month: there is a history, but nothing in this one yet. */
    fun newMonth() = page("listening-new-month", {
        LibraryScreens.seedSongs()
        runBlocking { Screens.app().graph.listening.importAll(listOf(month(YearMonth.now().minusMonths(1), 28))) }
    }, then = { list ->
        assertTrue("the periods and a line, both to be seen", list.childCount >= 2 && list.children.all { it.alpha == 1f })
    })

    fun nothing() = page("listening-empty", {})

    /** The headline on its way, with the band of light in it. */
    fun coming() = page("listening-coming", ::seed, after = 0)

    /** The picture shared from it. */
    fun card() {
        Screens.prepare()
        seed()
        val today = LocalDate.now()
        val app = Screens.app()
        val summary = runBlocking { ListeningSummary.of(app.graph.listening.exportAll(), ListeningPeriod.MONTH, today) }
        var picture: android.graphics.Bitmap? = null
        kotlin.concurrent.thread { runBlocking { picture = ListeningCard.draw(app, summary, ListeningText(app.resources), today) } }
        Screens.settleUntil(20_000) { picture != null }
        assertTrue(picture!!.height == 1920)
        File(Screens.out).mkdirs()
        File(Screens.out, "listening-card.png").outputStream().use { picture!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
