package com.fahadali.onemusic.brief

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.soundtrack.Mix
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.engine.soundtrack.Soundtrack
import com.fahadali.onemusic.engine.stats.DayStats
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.ListeningScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.listening.BriefHour
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.listening.ListeningText
import com.fahadali.onemusic.ui.listening.SoundtrackCard
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** When the daily brief comes, what is on it, and that it may stand on the lock screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class DailyBriefTest {

    private val app: Context get() = Screens.app()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val words get() = ListeningText(app.resources)

    /** A Wednesday. */
    private val day = LocalDate.of(2026, 6, 10)

    private fun heard(vararg days: Pair<LocalDate, Int>, title: String = "Low Tide", artist: String = "Marlow Fen") = listOf(
        StoredBucket(
            month = "2026-06",
            tracks = listOf(TrackEntry("vbrief00001", title, artist, ms = 1, plays = 1, days = days.associateTo(LinkedHashMap()) { (on, minutes) -> on.toString() to DayStats(minutes * 60_000L, 1) })),
            days = days.associate { (on, minutes) -> on.dayOfMonth to minutes * 60_000L },
        ),
    )

    private fun posted(): Notification? = manager.activeNotifications.singleOrNull { it.id == DailyBrief.ID }?.notification

    private fun Notification.line(key: String): String? = extras.getCharSequence(key)?.toString()

    private fun jobs() = scheduler.allPendingJobs.filter { it.service.className == DailyBriefJob::class.java.name }

    private fun enableBrief() {
        // Let the app's settings collector finish its initial update before inspecting the scheduler.
        app.graph.settings[Keys.DAILY_BRIEF] = true
        assertTrue("switching on schedules a brief", Screens.settleUntil { jobs().isNotEmpty() })
    }

    @Test
    fun itComesAtSevenAndAtNine() {
        fun next(hour: Int, minute: Int) = DailyBrief.nextAfter(ZonedDateTime.of(day, LocalTime.of(hour, minute), ZoneId.of("Asia/Riyadh"))).toLocalDateTime()
        assertEquals(day.atTime(7, 0), next(3, 0))
        assertEquals(day.atTime(21, 0), next(7, 0))
        assertEquals(day.atTime(21, 0), next(20, 59))
        assertEquals(day.plusDays(1).atTime(7, 0), next(21, 0))
        assertEquals(listOf(null, "MORNING", "MORNING", null, "EVENING"), listOf(6, 7, 11, 12, 23).map { DailyBrief.partAt(LocalTime.of(it, 30))?.name })
    }

    @Test
    fun oneLookWaitsWhileTheSwitchIsOn() {
        enableBrief()
        DailyBrief.follow(app, on = true)
        assertTrue("it survives a restart", jobs().single().isPersisted)
        app.graph.settings[Keys.DAILY_BRIEF] = false
        assertTrue("switching off cancels the brief", Screens.settleUntil { jobs().isEmpty() })
    }

    @Test
    fun aLookPlansTheNextOneUnderItsOtherNumber() {
        Screens.prepare()
        ListeningScreens.useSoundtracks()
        enableBrief()
        val first = jobs().single().id
        runBlocking { DailyBrief.run(app, first) }
        assertEquals("the one that runs is not replaced: that would stop it", 2, jobs().size)
        app.graph.settings[Keys.DAILY_BRIEF] = false
        scheduler.cancelAll()
        runBlocking { DailyBrief.run(app, first) }
        assertTrue("switched off meanwhile", jobs().isEmpty())
    }

    @Test
    fun inTheMorningThereIsMusicForTheDay() {
        allow()
        ListeningScreens.useSoundtracks()
        assertTrue(runBlocking { DailyBrief.show(app, DailyBrief.Part.MORNING, day.atTime(7, 5)) })
        val card = posted()!!
        assertEquals("Good morning", card.line(Notification.EXTRA_TITLE))
        assertEquals("Music for today", card.line(Notification.EXTRA_TEXT))
        assertEquals("Songs new to you, like the ones you play most.", card.line(Notification.EXTRA_BIG_TEXT))
        assertEquals(listOf("Play"), card.actions.map { it.title.toString() })
        // What Android asks of a card for the lock screen: under way, wished for, in the system's own look.
        assertTrue(card.flags and Notification.FLAG_ONGOING_EVENT != 0 && card.extras.getBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertFalse(card.extras.getBoolean(Notification.EXTRA_COLORIZED))
        assertNull(card.contentView)
        assertEquals(Notification.VISIBILITY_PUBLIC, card.visibility)
        assertEquals("until noon", (4 * 60 + 55) * 60_000L, card.timeoutAfter)
        assertTrue("a tap ends it", card.flags and Notification.FLAG_AUTO_CANCEL != 0)
        val opens = shadowOf(card.contentIntent).savedIntents.single()
        val page = PageAddress.takeFrom(opens)!!.first
        assertEquals(PageAddress.Kind.LISTENING, page.kind)
        assertTrue("with the music first", page.args.getBoolean(ListeningFragment.KEY_MUSIC_FIRST))
        val channel = manager.getNotificationChannel(DailyBrief.CHANNEL)
        assertNull("without a sound", channel.sound)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test
    fun theCardIsLitInTheColourOfTheTimeOfDay() {
        allow()
        ListeningScreens.useSoundtracks()
        val colours = listOf(7, 15).map { hour ->
            runBlocking { DailyBrief.show(app, null, day.atTime(hour, 5)) }
            posted()!!.color
        } + DailyBrief.evening(app, words, DailyBrief.today(heard(day to 72), day)!!).let { DailyBrief.notification(app, it, null, 1_000, BriefHour.EVENING).color }
        assertEquals(listOf(BriefHour.MORNING, BriefHour.AFTERNOON, BriefHour.EVENING).map { it.lead }, colours)
        for (hour in BriefHour.entries) assertTrue("white reads on $hour", ColorUtils.calculateContrast(Color.WHITE, hour.lead) >= 4.5)
    }

    @Test
    fun aMixThatCannotBeHadSaysWhy() {
        Screens.prepare()
        ListeningScreens.useSoundtracks(online = false)
        assertEquals(R.string.soundtrack_failed, runBlocking { DailyBrief.play(app, Soundtrack.NEW_TO_YOU, Mood.WAKE) })
        val none = Mix(emptyList())
        assertEquals(R.string.soundtrack_nothing_new, SoundtrackCard.sorry(Soundtrack.YOUR_ARTISTS, none))
        assertEquals(R.string.soundtrack_too_early, SoundtrackCard.sorry(Soundtrack.LONG_MIX, none))
    }

    @Test
    fun aWeekBeginsWithTheLastOne() {
        val monday = LocalDate.of(2026, 6, 15)
        val months = heard(LocalDate.of(2026, 6, 7) to 500, LocalDate.of(2026, 6, 9) to 60, LocalDate.of(2026, 6, 14) to 32, monday to 9)
        val week = DailyBrief.lastWeek(months, monday, DayOfWeek.MONDAY)
        assertNull("only on its first day", DailyBrief.lastWeek(months, monday.plusDays(1), DayOfWeek.MONDAY))
        val card = DailyBrief.morning(app, words, Soundtrack.YOUR_ARTISTS, Mood.WAKE, art = null, lastWeek = week, greet = true)
        assertEquals(
            "The newest songs from the artists you play most.\nLast week you listened for 1 h 32 min. Your most played song was Low Tide by Marlow Fen.",
            card.more.plain(),
        )
    }

    @Test
    fun inTheEveningItIsHowLongAndWithTheMostPlayed() {
        val today = DailyBrief.today(heard(day to 72, day.minusDays(1) to 300), day)!!
        val card = DailyBrief.evening(app, words, today)
        assertEquals("1 h 12 min today", card.title.plain())
        assertEquals("the time is said once", "Your most played song was Low Tide by Marlow Fen.", card.more.plain())
        val many = DailyBrief.evening(app, words, DailyBrief.today(heard(day to 72, artist = "Marlow Fen, Ada Ferreira, Milo Reyes"), day)!!)
        assertEquals("one artist is enough", "Your most played song was Low Tide by Marlow Fen.", many.more.plain())
        for (name in listOf("Earth, Wind & Fire", "Tyler, The Creator", "Simon & Garfunkel")) {
            val card = DailyBrief.evening(app, words, DailyBrief.today(heard(day to 72, artist = name), day)!!)
            assertEquals("a name of its own", "Your most played song was Low Tide by $name.", card.more.plain())
        }
        assertEquals(Soundtrack.MOOD to Mood.RELAX, card.plays to card.mood)
        assertEquals("opens on the week, which ends with today", "WEEK", card.opens.getString(ListeningFragment.KEY_PERIOD))
        assertNull("next to nothing today", DailyBrief.today(heard(day to 3, day.minusDays(1) to 300), day))
    }

    @Test
    fun anEveningWithoutMusicHasNoCardAndAMorningWithoutTheNetworkIsTriedAgain() {
        allow()
        ListeningScreens.useSoundtracks(online = false)
        assertTrue("nothing to say", runBlocking { DailyBrief.show(app, DailyBrief.Part.EVENING, LocalDateTime.of(2001, 1, 1, 21, 0)) })
        assertFalse("to be tried again", runBlocking { DailyBrief.show(app, DailyBrief.Part.MORNING, day.atTime(7, 5)) })
        assertNull(posted())
    }

    @Test
    fun switchedOffItsCardGoes() {
        allow()
        ListeningScreens.useSoundtracks()
        runBlocking { DailyBrief.show(app, null, day.atTime(15, 0)) }
        assertEquals("no good morning in the afternoon", "Music for today", posted()!!.line(Notification.EXTRA_TITLE))
        assertNotNull(posted())
        DailyBrief.follow(app, on = false)
        assertNull(posted())
    }

    @Test
    fun switchedOffWhileItIsMadeItDoesNotCome() {
        allow()
        ListeningScreens.useSoundtracks(wait = { app.graph.settings[Keys.DAILY_BRIEF] = false })
        runBlocking { DailyBrief.showFirst(app) }
        assertNull(posted())
    }

    @Test
    fun anOlderAndroidHasNoBriefEvenIfABackupSaysSo() {
        allow()
        ListeningScreens.useSoundtracks()
        // The app follows the switch by itself: first what it plans on this Android, then the older one.
        Screens.settleUntil { jobs().isNotEmpty() }
        val now = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 35)
        try {
            DailyBrief.follow(app, on = true)
            runBlocking { DailyBrief.run(app, 0x0D18) }
            assertTrue(jobs().isEmpty())
            assertNull(posted())
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", now)
        }
    }

    private fun allow() {
        Screens.prepare()
        app.graph.settings[Keys.DAILY_BRIEF] = true
        shadowOf(Screens.app()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Without the marks that keep a time on one line and a name the right way round. */
    /** Laid out as a phone may lay out a notification's text, which divides words if the card does nothing about it. */
    @Test
    fun noWordIsDividedAtALinesEnd() {
        val said = "Your most played song was Grand Finale by Ynairaly Simo. Understanding extraordinary international entertainment."
        fun divided(text: CharSequence): Boolean = (260..600 step 10).any { width ->
            val l = android.text.StaticLayout.Builder.obtain(text, 0, text.length, android.text.TextPaint().apply { textSize = 30f; textLocale = java.util.Locale.US }, width)
                .setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_FULL).setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY).build()
            (0 until l.lineCount - 1).any { text[l.getLineEnd(it) - 1].isLetter() && text[l.getLineEnd(it)].isLetter() }
        }
        assertTrue("there is something to stop", divided(said))
        assertFalse(divided(DailyBrief.whole(said, java.util.Locale.US)))
        assertTrue("Japanese keeps its language", DailyBrief.whole(said, java.util.Locale.JAPAN) is String)
    }

    private fun String.plain() = replace('\u00A0', ' ').filterNot { it in "\u200E\u200F\u2068\u2069\u202A\u202B\u202C" }
}
