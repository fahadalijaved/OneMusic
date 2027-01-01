package com.fahadali.onemusic.widget

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.ViewFlipper
import androidx.core.view.children
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.brief.DailyBriefReceiver
import com.fahadali.onemusic.engine.soundtrack.Mood
import com.fahadali.onemusic.engine.soundtrack.Soundtrack
import com.fahadali.onemusic.engine.stats.DayStats
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.listening.ListeningActivity
import com.fahadali.onemusic.ui.listening.ListeningBrief
import com.fahadali.onemusic.ui.listening.ListeningFragment
import com.fahadali.onemusic.ui.listening.ListeningText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The listening widget at each of its sizes, with much, little and nothing heard, and what draws it again. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListeningWidgetTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    /** A Thursday, in the afternoon. */
    private val now = LocalDateTime.of(2026, 12, 31, 15, 0)

    private fun brief(vararg days: Pair<Int, Long>, song: String = "Golden Hour Drive", artist: String = "The Late Lights"): ListeningBrief? {
        val tracks = listOf(
            TrackEntry("a", song, artist, ms = 50 * 60_000L, plays = 14, days = mutableMapOf("2026-12-30" to DayStats(50 * 60_000L, 14))),
        )
        val month = StoredBucket(month = "2026-12", tracks = tracks.takeIf { days.isNotEmpty() }.orEmpty(), days = days.associate { (day, minutes) -> day to minutes * 60_000L })
        return ListeningBrief.of(listOf(month), ListeningText(app.resources, Locale.UK), LocalDate.from(now), DayOfWeek.MONDAY)
    }

    private val week get() = brief(28 to 42, 29 to 96, 30 to 134, 31 to 18)

    private fun shown(brief: ListeningBrief?, w: Int, h: Int, cover: Boolean = true, at: LocalDateTime = now, making: Soundtrack? = null): View {
        val size = MusicWidgets.Size(w, h)
        val art = ListeningWidgets.coverPx(app, size)?.takeIf { cover }?.let { WidgetArt.fromBitmap(WidgetSamples.cover(), it, it, 0.2f).bitmap }
        val host = FrameLayout(app)
        val view = ListeningWidgets.build(app, brief, size, art, at, making = making).apply(app, host)
        host.addView(view)
        val d = app.resources.displayMetrics.density
        host.measure(View.MeasureSpec.makeMeasureSpec((w * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((h * d).toInt(), View.MeasureSpec.EXACTLY))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        return view
    }

    /** What it turns through. */
    private fun View.faces(): List<View> = findViewById<ViewFlipper>(R.id.listening_widget_faces).children.toList()

    /** Turned to its face number [at], and laid out as that one is seen. */
    private fun View.turnedTo(at: Int): View {
        val flipper = findViewById<ViewFlipper>(R.id.listening_widget_faces)
        flipper.displayedChild = at
        val (w, h) = width to height
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
        return flipper.getChildAt(at)
    }

    private fun View.turnsAfter(): Int = findViewById<ViewFlipper>(R.id.listening_widget_faces).flipInterval

    private fun View.words(id: Int) = findViewById<TextView>(id).takeIf { it.visibility == View.VISIBLE }?.text?.toString()

    private fun View.leftOf(id: Int): Int {
        var left = 0
        var p: View? = findViewById(id)
        while (p != null && p !== this) {
            left += p.left
            p = p.parent as? View
        }
        return left
    }

    private fun View.bottomOf(id: Int): Int {
        val v = findViewById<View>(id)
        var top = 0
        var p: View? = v
        while (p != null && p !== this) {
            top += p.top
            p = p.parent as? View
        }
        return top + v.height
    }

    @Test
    fun oneCellHighItSaysHowLong() {
        val view = shown(week, 164, 60)
        assertEquals("4\u00A0h 50\u00A0min", view.words(R.id.listening_widget_title))
        assertEquals("Music this week", view.words(R.id.listening_widget_line))
        assertEquals("shorter, never cut", "This week", shown(week, 80, 60).words(R.id.listening_widget_line))
        val wide = shown(week, 344, 60)
        assertEquals("a wide one has room for the sentence", "You listened for 4\u00A0h\u00A050\u00A0min\u00A0this\u00A0week.", wide.words(R.id.listening_widget_title))
        assertEquals("Most played: Golden Hour Drive by The Late Lights", wide.words(R.id.listening_widget_line))
    }

    @Test
    fun twoByTwoSaysHowLongAndWhatMostWithItsCover() {
        val view = shown(week, 160, 160)
        assertEquals("4\u00A0h 50\u00A0min", view.words(R.id.listening_widget_title))
        assertEquals("Music this week", view.words(R.id.listening_widget_line))
        assertEquals("the song's name on a line of its own", "Most played: \nGolden Hour Drive", view.words(R.id.listening_widget_most))
        assertNull("the page's name has no room", view.words(R.id.listening_widget_name))
        assertEquals("the cover stands in the icon's place", View.GONE, view.findViewById<View>(R.id.listening_widget_cover).visibility)
        assertNotNull(view.findViewById<ImageView>(R.id.listening_widget_bars).drawable)
        val narrow = shown(week, 108, 133)
        assertEquals("the time stays on one line", 1, narrow.findViewById<TextView>(R.id.listening_widget_title).layout.lineCount)
        val bars = narrow.findViewById<ImageView>(R.id.listening_widget_bars)
        assertEquals("every day's bar is there to its end", bars.drawable.intrinsicWidth, bars.width)
    }

    @Test
    fun fourByTwoSaysItInASentenceBesideTheCover() {
        val view = shown(week, 344, 133)
        assertEquals("You listened for 4\u00A0h\u00A050\u00A0min\u00A0this\u00A0week.", view.words(R.id.listening_widget_title))
        assertEquals("Most played: Golden Hour Drive by The Late Lights", view.words(R.id.listening_widget_line))
        assertEquals("Your listening", view.words(R.id.listening_widget_name))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.listening_widget_cover).visibility)
        assertEquals("no hole where a cover could not be loaded", View.GONE, shown(week, 344, 133, cover = false).findViewById<View>(R.id.listening_widget_cover).visibility)
    }

    @Test
    fun nothingRunsOutOfItAtAnySize() {
        val long = brief(28 to 4200, 30 to 5000, song = "The Longest Name a Song on This Widget Has Ever Had, Pt. 2", artist = "Somebody and the Many Others")
        for ((w, h) in listOf(108 to 133, 160 to 110, 160 to 160, 344 to 110, 344 to 133, 300 to 125, 344 to 176, 344 to 260, 545 to 210)) {
            for (told in listOf(week, long, null)) {
                val view = shown(told, w, h)
                val name = "$w x $h, ${told?.line}"
                val head = view.bottomOf(R.id.listening_widget_icon)
                val title = view.findViewById<TextView>(R.id.listening_widget_title)
                assertTrue("$name: the words are under the icon", view.bottomOf(R.id.listening_widget_title) - title.height >= head)
                assertTrue("$name: two lines at most", title.layout.lineCount <= 2)
                assertEquals("$name: the title is there to its end", 0, title.layout.getEllipsisCount(title.layout.lineCount - 1))
                val foot = view.findViewById<View>(R.id.listening_widget_box).let { it.height - it.paddingBottom }
                for (id in listOf(R.id.listening_widget_title, R.id.listening_widget_line, R.id.listening_widget_most)) if (view.words(id) != null) assertTrue("$name: over the foot", view.bottomOf(id) <= foot)
            }
        }
    }

    @Test
    fun withNothingHeardItSaysWhatWillBeHere() {
        val view = shown(null, 344, 133, cover = false)
        assertEquals(app.getString(R.string.listening_empty_title), view.words(R.id.listening_widget_title)?.replace('\u00A0', ' '))
        assertEquals(app.getString(R.string.listening_empty_text), view.words(R.id.listening_widget_line))
        assertEquals(View.GONE, view.findViewById<View>(R.id.listening_widget_bars).visibility)
        assertEquals("Your listening", shown(null, 108, 60).words(R.id.listening_widget_title))
    }

    @Test
    fun itsGroundGoesWithTheTimeOfDay() {
        assertEquals(R.drawable.widget_brief_morning_light, ListeningWidgets.ground(now.withHour(8), dark = false))
        assertEquals("a Sunday", R.drawable.widget_brief_weekend_light, ListeningWidgets.ground(now.plusDays(3).withHour(8), dark = false))
        assertEquals(R.drawable.widget_brief_afternoon_light, ListeningWidgets.ground(now, dark = false))
        assertEquals(R.drawable.widget_brief_evening_light, ListeningWidgets.ground(now.withHour(22), dark = false))
    }

    private fun card(look: WidgetLook): Pair<View, ImageView> {
        val host = FrameLayout(app)
        val view = ListeningWidgets.build(app, week, MusicWidgets.Size(344, 133), null, now, look).apply(app, host)
        return view to view.findViewById(R.id.listening_widget_ground)
    }

    @Test
    fun itIsFrostedAsTheOthersAreUnlessItsSettingsSayOtherwise() {
        val (root, card) = card(WidgetLook())
        assertTrue("One UI Home blurs behind the root's faint colour", (root.background as android.graphics.drawable.ColorDrawable).alpha in 1..60)
        assertTrue("the wallpaper shows through the card", card.imageAlpha in 100..200)
        val (_, solid) = card(WidgetLook(opacity = 100))
        assertEquals(255, solid.imageAlpha)
        val (bare, none) = card(WidgetLook(background = false))
        assertEquals(View.GONE, none.visibility)
        assertEquals(0, (bare.background as android.graphics.drawable.ColorDrawable).alpha)
        assertTrue("the plain card is no gradient of the day", card(WidgetLook(colourful = false)).second.colorFilter != null)
    }

    @Test
    fun itsWordsGoWithItsCardInLightAndDark() {
        fun words(theme: WidgetLook.Theme) = card(WidgetLook(theme = theme, opacity = 100)).first.findViewById<TextView>(R.id.listening_widget_title).currentTextColor
        assertEquals(WidgetColours.INK, words(WidgetLook.Theme.LIGHT))
        assertEquals(WidgetColours.WHITE, words(WidgetLook.Theme.DARK))
        for (hour in listOf(8, 15, 22)) {
            assertTrue(ListeningWidgets.ground(now.withHour(hour), dark = false) != ListeningWidgets.ground(now.withHour(hour), dark = true))
        }
    }

    @Test
    fun itsSettingsPageOffersThePlainCardAndTheColoursOfTheDay() {
        val id = 9
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(id, AppWidgetProviderInfo().apply { provider = ComponentName(app, ListeningWidget::class.java) })
        val page = Robolectric.buildActivity(WidgetSettingsActivity::class.java, WidgetSettingsActivity.intent(app, id)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val rows = page.supportFragmentManager.findFragmentById(R.id.settings_page) as WidgetSettingsFragment
        fun row(key: String) = rows.findPreference<Preference>(key)!!
        for (key in listOf("background", "group_type", "group_type_basic", "group_type_dynamic", "opacity", "theme", "cover")) assertTrue(key, row(key).isVisible)
        for (key in listOf("colourful", "colour_from", "lists", "group_shape")) assertFalse(key, row(key).isVisible)
        assertTrue((row("group_type_dynamic") as TwoStatePreference).isChecked)
        assertTrue(row("group_type_basic").callChangeListener(true))
        assertTrue((row("group_type_basic") as TwoStatePreference).isChecked)
        assertFalse((row("group_type_dynamic") as TwoStatePreference).isChecked)
        rows.keep()
        assertFalse(WidgetStore.look(app, id).colourful)
        ListeningWidget().onDeleted(app, intArrayOf(id))
        assertTrue("forgotten with the widget", WidgetStore.look(app, id).colourful)
    }

    @Test
    fun aTapOpensYourListening() {
        val view = shown(week, 344, 133)
        assertTrue(view.findViewById<View>(R.id.listening_widget_box).performClick())
        assertEquals(ListeningActivity::class.java.name, shadowOf(app as Application).nextStartedActivity.component?.className)
    }

    @Test
    fun itTurnsFromYourListeningToEachOfTodaysMixes() {
        for ((w, h) in listOf(160 to 160, 344 to 133)) {
            val faces = shown(week, w, h).faces()
            assertTrue("Your listening comes first", faces.first().words(R.id.listening_widget_title).plain()!!.contains("4 h 50 min"))
            assertEquals(
                "$w x $h", listOf("Songs new to you", "A long mix to sink into", "New from your artists", "Music to help you focus"),
                faces.drop(1).map { it.words(R.id.listening_mix_title).plain() },
            )
        }
        assertEquals("2x2 has no heading, so the line says what it is", "Music for today", shown(week, 160, 160).faces()[1].words(R.id.listening_mix_line))
        val wide = shown(week, 344, 133).faces()[1]
        assertEquals("Music for today", wide.words(R.id.listening_mix_head))
        assertEquals("Like the ones you play most.", wide.words(R.id.listening_mix_line).plain())
        assertEquals("Music to fall asleep to", shown(week, 344, 133, at = now.withHour(23)).faces().last().words(R.id.listening_mix_title).plain())
    }

    @Test
    fun withNothingHeardThereIsOnlyTheMixThatGoesWithTheHour() {
        assertEquals(listOf(null, "Music to help you focus"), shown(null, 344, 133, cover = false).faces().map { it.findViewById<TextView>(R.id.listening_mix_title)?.text?.toString().plain() })
    }

    @Test
    fun oneCellHighOnlyTheNamesThatFitAreOnIt() {
        val wide = shown(week, 344, 60)
        assertEquals(5, wide.faces().size)
        assertEquals("Music for today", wide.faces()[1].words(R.id.listening_widget_line))
        for (w in listOf(80, 108, 164, 220, 344)) {
            val view = shown(week, w, 60)
            for (at in 1 until view.faces().size) {
                val title = view.turnedTo(at).findViewById<TextView>(R.id.listening_widget_title)
                assertEquals("$w: ${title.text}", 0, title.layout.getEllipsisCount(0))
            }
        }
        val alone = shown(week, 80, 60)
        assertEquals("too narrow for any", 1, alone.faces().size)
        assertTrue("so it does not blink", alone.turnsAfter() > 3_600_000)
        assertTrue(wide.turnsAfter() in 5_000..15_000)
    }

    @Test
    fun noMixRunsOutOfItAtAnySize() {
        for ((w, h) in listOf(108 to 133, 160 to 110, 160 to 160, 344 to 110, 344 to 133, 300 to 125, 344 to 176, 344 to 260, 545 to 210)) for (hour in listOf(8, 15, 20, 23)) {
            val view = shown(week, w, h, at = now.withHour(hour))
            for (at in 1 until view.faces().size) {
                val face = view.turnedTo(at)
                val title = face.findViewById<TextView>(R.id.listening_mix_title)
                val line = face.findViewById<TextView>(R.id.listening_mix_line)
                val name = "$w x $h, ${title.text}"
                assertTrue("$name: two lines at most", title.layout.lineCount <= 2)
                assertEquals("$name: there to its end", 0, title.layout.getEllipsisCount(title.layout.lineCount - 1))
                assertEquals("$name: and so is its line", 0, line.layout.getEllipsisCount(line.layout.lineCount - 1))
                val head = maxOf(face.bottomOf(R.id.listening_mix_icon), if (w < 200) face.bottomOf(R.id.listening_mix_top_play) else 0)
                assertTrue("$name: the words are under the picture", face.bottomOf(R.id.listening_mix_title) - title.height >= head)
                assertTrue("$name: over the foot", face.bottomOf(R.id.listening_mix_line) <= face.height - face.paddingBottom)
                val start = if (w < 200) R.id.listening_mix_top else R.id.listening_mix_icon
                assertEquals("$name: picture or icon and words in one line", face.leftOf(start), face.leftOf(R.id.listening_mix_title))
                val side = face.findViewById<View>(R.id.listening_mix_side_play)
                if (w >= 200) assertTrue("$name: so is its picture", face.bottomOf(R.id.listening_mix_side_play) <= face.height - face.paddingBottom && side.width > 0)
            }
        }
    }

    @Test
    fun aTapOnAMixOpensThePageWithTheMusicFirstAndOnItsPicturePlaysIt() {
        val application = app as Application
        for ((w, h, picture) in listOf(Triple(344, 133, R.id.listening_mix_side_play), Triple(160, 160, R.id.listening_mix_top_play))) {
            val face = shown(week, w, h).faces()[2]
            assertTrue(face.performClick())
            val page = PageAddress.takeFrom(shadowOf(application).nextStartedActivity)!!.first
            assertEquals(PageAddress.Kind.LISTENING, page.kind)
            assertTrue(page.args.getBoolean(ListeningFragment.KEY_MUSIC_FIRST))
            val cell = face.findViewById<View>(picture)
            assertEquals("Play: A long mix to sink into", cell.contentDescription)
            assertTrue(cell.performClick())
            val sent = shadowOf(application).broadcastIntents.last()
            assertEquals(DailyBriefReceiver::class.java.name, sent.component?.className)
            assertEquals(Soundtrack.LONG_MIX.name to Mood.FOCUS.name, sent.getStringExtra(DailyBriefReceiver.KIND) to sent.getStringExtra(DailyBriefReceiver.MOOD))
        }
    }

    @Test
    fun whileAMixIsMadeItStandsStillOnIt() {
        val view = shown(week, 344, 133, making = Soundtrack.NEW_TO_YOU)
        val face = view.findViewById<FrameLayout>(R.id.listening_widget_making).children.single()
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.listening_widget_making).visibility)
        assertEquals("in the faces' place", View.INVISIBLE, view.findViewById<View>(R.id.listening_widget_faces).visibility)
        assertEquals("Songs new to you", face.words(R.id.listening_mix_title).plain())
        assertEquals(View.VISIBLE, face.findViewById<View>(R.id.listening_mix_side_making).visibility)
        val cell = face.findViewById<View>(R.id.listening_mix_side_play)
        assertTrue("a second tap goes nowhere", cell.isClickable && !cell.hasOnClickListeners())
        val narrow = shown(week, 80, 60, making = Soundtrack.LONG_MIX)
        assertEquals("its name has no room there: nothing changes", View.VISIBLE, narrow.findViewById<View>(R.id.listening_widget_faces).visibility)
    }

    @Test
    fun drawnAgainItStaysOnTheFaceThatShows() {
        val size = MusicWidgets.Size(344, 133)
        val host = FrameLayout(app)
        val view = ListeningWidgets.build(app, week, size, null, now).apply(app, host)
        host.addView(view)
        val flipper = view.findViewById<ViewFlipper>(R.id.listening_widget_faces)
        flipper.displayedChild = 2
        val before = flipper.children.toList()
        // A song ends: more was heard.
        ListeningWidgets.build(app, brief(28 to 42, 29 to 96, 30 to 134, 31 to 22), size, null, now).reapply(app, view)
        assertEquals("not back to the first", 2, flipper.displayedChild)
        assertEquals("the same views, drawn in their places", before, flipper.children.toList())
        assertEquals("You listened for 4 h 54 min this week.", before.first().words(R.id.listening_widget_title).plain())
        // A mix is made, and plays.
        ListeningWidgets.build(app, week, size, null, now, making = Soundtrack.LONG_MIX).reapply(app, view)
        assertEquals(View.INVISIBLE, flipper.visibility)
        ListeningWidgets.build(app, week, size, null, now).reapply(app, view)
        assertEquals(listOf(View.VISIBLE, 2, 5), listOf(flipper.visibility, flipper.displayedChild, flipper.childCount))
        assertEquals(0, view.findViewById<FrameLayout>(R.id.listening_widget_making).childCount)
    }

    @Test
    fun aMixsPictureIsEasyToHit() {
        val d = app.resources.displayMetrics.density
        for ((w, h) in listOf(108 to 133, 160 to 160)) {
            val cell = shown(week, w, h).turnedTo(1).findViewById<View>(R.id.listening_mix_top_play)
            assertTrue("$w x $h: ${cell.width / d} x ${cell.height / d}", cell.width >= 48 * d && cell.height >= 48 * d)
        }
    }

    @Test
    fun withTalkBackItDoesNotTurn() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).apply { setEnabled(true); setTouchExplorationEnabled(true) }
        assertTrue(shown(week, 344, 133).turnsAfter() > 3_600_000)
    }

    @Test
    fun aMixThatIsThereAtOnceShowsNoRingAndMusicDoesNotWaitForTheDrawing() = runBlocking {
        val order = ArrayList<String>()
        ListeningWidgets.whileMaking(app, Soundtrack.MOOD) { order += "made" }
        assertEquals(listOf("made"), order)
    }

    @Test
    fun itWaitsForTheNextTimeOfDayAndForgetsItWhenTheLastOneGoes() {
        val manager = AppWidgetManager.getInstance(app)
        val id = shadowOf(manager).createWidget(ListeningWidget::class.java, R.layout.widget_listening)
        runBlocking { ListeningWidgets.update(app, intArrayOf(id)) }
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        val next = alarms.scheduledAlarms.single()
        assertTrue(next.triggerAtMs > System.currentTimeMillis())
        assertTrue("within the next eight hours", next.triggerAtMs - System.currentTimeMillis() <= 8 * 3_600_000L)
        ListeningWidget().onDisabled(app)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    private fun String?.plain() = this?.replace('\u00A0', ' ')
}
