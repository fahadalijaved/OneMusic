package com.fahadali.onemusic.widget

import android.content.Context
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.appwidget.AppWidgetManager
import androidx.test.core.app.ApplicationProvider
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Every widget form builds and inflates in every state and look, and shows the song, its controls and its progress. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class MusicWidgetsTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private val sizes = mapOf(
        WidgetForm.SMALL to MusicWidgets.Size(170, 180),
        WidgetForm.PILL to MusicWidgets.Size(350, 80),
        WidgetForm.WIDE to MusicWidgets.Size(350, 170),
        WidgetForm.LARGE to MusicWidgets.Size(350, 340),
    )

    private fun inflate(state: NowPlaying, look: WidgetLook, size: MusicWidgets.Size, withCover: Boolean): View {
        val art = if (withCover) WidgetSamples.art(MusicWidgets.coverPx(app, size)) else null
        val views = MusicWidgets.build(app, state, look, size, art)
        val host = FrameLayout(app).apply { layoutDirection = resources.configuration.layoutDirection }
        val view = views.apply(app, host)
        host.addView(view)
        val d = app.resources.displayMetrics.density
        host.measure(
            View.MeasureSpec.makeMeasureSpec((size.widthDp * d).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((size.heightDp * d).toInt(), View.MeasureSpec.EXACTLY),
        )
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        return view
    }

    private fun View.text(id: Int) = (findViewById<TextView>(id)).text.toString()

    @Test
    fun everyFormBuildsInEveryStateAndLook() {
        val states = listOf(NowPlaying.EMPTY, WidgetSamples.playing, WidgetSamples.paused)
        val looks = listOf(
            WidgetLook(),
            WidgetLook(colourful = false),
            WidgetLook(theme = WidgetLook.Theme.DARK, opacity = 30),
            WidgetLook(theme = WidgetLook.Theme.LIGHT, showCover = false),
            WidgetLook(background = false),
            WidgetLook(theme = WidgetLook.Theme.LIGHT, background = false),
            WidgetLook(theme = WidgetLook.Theme.DARK, opacity = 100, colourful = false),
        )
        for ((form, size) in sizes) for (state in states) for (look in looks) for (cover in listOf(true, false)) {
            assertEquals(form, size.form)
            val view = inflate(state, look, size, cover)
            val title = when {
                state.idle -> app.getString(R.string.widget_idle_title)
                // The bar says both in its one line.
                form == WidgetForm.PILL && look.showCover -> "${state.title} - ${state.artist}"
                else -> state.title
            }
            assertEquals("$form $state $look", title, view.text(R.id.widget_title))
            val play = view.findViewById<View>(R.id.widget_play)
            val label = app.getString(if (state.playing) R.string.mini_player_pause else R.string.mini_player_play)
            assertEquals(label, play.contentDescription)
            assertTrue(play.hasOnClickListeners())
            // Its disc, on all but the bar.
            assertEquals("$form", form == WidgetForm.PILL, view.findViewById<View>(R.id.widget_play_disc) == null)
        }
    }

    @Test
    fun theWideFormShowsProgressFavouriteAndTheButtonsAreLabelled() {
        val view = inflate(WidgetSamples.playing, WidgetLook(), sizes.getValue(WidgetForm.WIDE), withCover = true)
        val progress = view.findViewById<ProgressBar>(R.id.widget_progress)
        assertEquals(NowPlaying.PROGRESS_MAX, progress.max)
        assertEquals(WidgetSamples.playing.progress, progress.progress)
        assertEquals(app.getString(R.string.now_playing_unfavourite), view.findViewById<View>(R.id.widget_like).contentDescription)
        for (id in intArrayOf(R.id.widget_like, R.id.widget_prev, R.id.widget_play, R.id.widget_next, R.id.widget_queue)) {
            val button = view.findViewById<View>(id)
            assertTrue("button $id has no label", !button.contentDescription.isNullOrBlank())
            assertTrue("button $id does nothing", button.hasOnClickListeners())
        }
    }

    @Test
    fun nothingPlayingKeepsTheRowFaintWithPlayToPickTheMusicUp() {
        val view = inflate(NowPlaying.EMPTY, WidgetLook(), sizes.getValue(WidgetForm.WIDE), withCover = false)
        for (id in intArrayOf(R.id.widget_like, R.id.widget_queue, R.id.widget_progress)) {
            assertEquals(View.INVISIBLE, view.findViewById<View>(id).visibility)
        }
        for (id in intArrayOf(R.id.widget_prev_glyph, R.id.widget_next_glyph)) assertTrue(view.findViewById<ImageView>(id).imageAlpha < 128)
        assertEquals(255, view.findViewById<ImageView>(R.id.widget_play_glyph).imageAlpha)
        assertEquals(app.getString(R.string.widget_idle_subtitle), view.text(R.id.widget_artist))
    }

    @Test
    fun theBarHasShuffleAndRepeatWhereFiveButtonsFit() {
        val bar = MusicWidgets.Size(344, 49, WidgetForm.ONE_UI_WIDE_SMALL)
        val state = WidgetSamples.playing.copy(shuffle = true, repeat = Player.REPEAT_MODE_ONE)
        val view = inflate(state, WidgetLook(), bar, withCover = true)
        val shuffle = view.findViewById<View>(R.id.widget_shuffle)
        val repeat = view.findViewById<View>(R.id.widget_repeat)
        assertEquals(app.getString(R.string.widget_shuffle_on), shuffle.contentDescription)
        assertEquals(app.getString(R.string.widget_repeat_one), repeat.contentDescription)
        assertTrue(shuffle.hasOnClickListeners() && repeat.hasOnClickListeners())
        assertEquals(255, view.findViewById<ImageView>(R.id.widget_shuffle_glyph).imageAlpha)
        val off = inflate(WidgetSamples.playing, WidgetLook(), bar, withCover = true)
        assertTrue(off.findViewById<ImageView>(R.id.widget_shuffle_glyph).imageAlpha < 255)
        // The song and the row under it are inside the bar.
        for (id in intArrayOf(R.id.widget_title, R.id.widget_play, R.id.widget_cover_box)) {
            val part = view.findViewById<View>(id)
            assertTrue(part.height > 0 && part.top >= 0 && part.bottom <= (part.parent as View).height)
        }
        val short = inflate(state, WidgetLook(), MusicWidgets.Size(108, 49, WidgetForm.ONE_UI_SMALL), withCover = true)
        assertEquals(View.GONE, short.findViewById<View>(R.id.widget_shuffle).visibility)
        assertEquals(View.VISIBLE, short.findViewById<View>(R.id.widget_next).visibility)
    }

    @Test
    fun oneUiHomeCutsTheWidgetSoItsCardIsSquare() {
        val square = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(344, 49, WidgetForm.ONE_UI_WIDE_SMALL), withCover = true)
        val own = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(344, 49), withCover = true)
        fun radius(v: View) = (v.findViewById<ImageView>(R.id.widget_surface).drawable as android.graphics.drawable.GradientDrawable).cornerRadius
        assertEquals(0f, radius(square))
        assertTrue(radius(own) > 0f)
    }

    @Test
    fun aShapeHasItsSharpCornersWhereItsLeafHasThem() {
        val sharp = WidgetShape.entries.associateWith { shape -> shape.corners(24f).map { it < 24f } }
        assertEquals(listOf(false, false, false, false), sharp[WidgetShape.DEFAULT])
        // Top left, top right, bottom right, bottom left.
        assertEquals(listOf(false, true, false, true), sharp[WidgetShape.BUD_FALLING])
        assertEquals(listOf(true, false, true, false), sharp[WidgetShape.BUD_RISING])
        assertEquals(listOf(true, false, false, false), sharp[WidgetShape.SPROUT_LEFT])
        assertEquals(listOf(false, true, false, false), sharp[WidgetShape.SPROUT_RIGHT])
        assertEquals(listOf(36f, 12f, 36f, 12f), WidgetShape.BUD_FALLING.corners(24f).toList())
        // On a phone without One UI's call nothing is said, and the widget is drawn all the same.
        inflate(WidgetSamples.playing, WidgetLook(shape = WidgetShape.BUD_FALLING), MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM), withCover = true)
    }

    @Test
    fun theLargeFormListsUpNextWhenTallEnough() {
        val tall = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(350, 340), withCover = true)
        assertEquals(View.VISIBLE, tall.findViewById<View>(R.id.widget_up_next).visibility)
        fun rows(v: View) = v.findViewById<android.view.ViewGroup>(R.id.widget_up_next_rows).let { g -> (0 until g.childCount).map { g.getChildAt(it) } }
        assertEquals(listOf("Night Swim", "Paper Planes"), rows(tall).map { it.text(R.id.widget_row_title) })
        assertEquals("Sora Field", rows(tall)[1].text(R.id.widget_row_artist))
        val long = WidgetSamples.playing.copy(upNext = List(NowPlaying.UP_NEXT) { NowPlaying.Line("Song $it", "Artist $it") })
        val full = inflate(long, WidgetLook(), MusicWidgets.Size(350, 400), withCover = true)
        assertEquals("as many as there is room for", 4, rows(full).size)
        val last = rows(full).last()
        val at = android.graphics.Rect(0, 0, last.width, last.height).also { (full as android.view.ViewGroup).offsetDescendantRectToMyCoords(last, it) }
        assertTrue("the last one is whole: $at of ${full.height}", at.bottom <= full.height && last.height > 0)
        assertEquals("without covers none beside the songs", View.GONE, rows(inflate(long, WidgetLook(showCover = false), MusicWidgets.Size(350, 400), false)).first().findViewById<View>(R.id.widget_row_cover).visibility)
        val short = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(350, 270), withCover = true)
        assertEquals(View.GONE, short.findViewById<View>(R.id.widget_up_next).visibility)
    }

    @Test
    fun theSmallFormDropsTheCoverWhenItIsTurnedOff() {
        val size = sizes.getValue(WidgetForm.SMALL)
        val on = inflate(WidgetSamples.playing, WidgetLook(), size, withCover = true)
        assertEquals(View.VISIBLE, on.findViewById<View>(R.id.widget_cover_box).visibility)
        val off = inflate(WidgetSamples.playing, WidgetLook(showCover = false), size, withCover = true)
        assertEquals(View.GONE, off.findViewById<View>(R.id.widget_cover_box).visibility)
    }

    @Test
    fun aFullCoverFillsTheSmallFormOnlyAndTheTitleAndButtonsStandOnItsFoot() {
        val look = WidgetLook(fullCover = true)
        val size = MusicWidgets.Size(166, 176, WidgetForm.ONE_UI_MEDIUM)
        assertTrue(MusicWidgets.full(look, size, WidgetSamples.playing))
        assertFalse("nothing playing", MusicWidgets.full(look, size, NowPlaying.EMPTY))
        assertFalse("no cover", MusicWidgets.full(look.copy(showCover = false), size, WidgetSamples.playing))
        assertFalse("another form", MusicWidgets.full(look, MusicWidgets.Size(344, 133, WidgetForm.ONE_UI_LARGE), WidgetSamples.playing))

        val box = MusicWidgets.coverPx(app, size, full = true)
        val parent = FrameLayout(app)
        val view = MusicWidgets.build(app, WidgetSamples.playing, look, size, WidgetSamples.art(box)).apply(app, parent)
        val d = app.resources.displayMetrics.density
        val (w, h) = (166 * d).toInt() to (176 * d).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val cover = view.findViewById<View>(R.id.widget_cover)
        assertEquals(w to h, cover.width to cover.height)
        assertEquals("Golden Hour Drive", view.text(R.id.widget_title))
        val foot = view.findViewById<View>(R.id.widget_column)
        assertEquals("as high as the frost in the picture", box.strip * h, foot.height.toFloat(), 2f)
        assertEquals(h, foot.bottom)
        for (id in listOf(R.id.widget_prev, R.id.widget_play, R.id.widget_next)) assertTrue(view.findViewById<View>(id).hasOnClickListeners())
    }

    @Test
    fun aFullCoverHasTheSameInkAtEverySize() {
        val stripes = android.graphics.Bitmap.createBitmap(400, 400, android.graphics.Bitmap.Config.ARGB_8888).apply {
            for (x in 0 until 400) for (y in 0 until 400) setPixel(x, y, if (x / 50 % 2 == 0) 0xFF111111.toInt() else 0xFFE8E4DA.toInt())
        }
        val inks = listOf(MusicWidgets.Size(166, 176, 8), MusicWidgets.Size(108, 133, 8), MusicWidgets.Size(108, 190, 8))
            .map { size -> WidgetSamples.art(MusicWidgets.coverPx(app, size, full = true), stripes).strip!!.ink }
        assertEquals(1, inks.distinct().size)
    }

    @Test
    fun theFootOfAFullCoverReadsOnEveryPicture() {
        val grey = { v: Int -> 0xFF000000.toInt() or (v * 0x010101) }
        val pictures = listOf(
            (0..255 step 15).map(grey), listOf(grey(0), grey(255)), List(9) { grey(255) } + grey(0), List(9) { grey(0) } + grey(255),
            listOf(0xFFFFE000.toInt(), 0xFF0000FF.toInt()), listOf(grey(119)), listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()),
        )
        // Whichever ink the whole cover asked for.
        for (white in listOf(true, false)) for (p in pictures) {
            val pixels = p.toIntArray()
            val ink = WidgetArt.tone(pixels, white)
            for (px in pixels) assertTrue("$p", com.fahadali.onemusic.ui.player.now.ArtworkTint.contrast(ink, px) >= 4.5)
        }
    }

    /** What a blur greys out comes back: the foot is as full of colour as the picture, or fuller. */
    @Test
    fun theFootKeepsTheCoversColour() {
        fun fullness(c: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(c, it) }[1]
        for (c in intArrayOf(0xFF6A5A78.toInt(), 0xFF7A6250.toInt(), 0xFF3F5A66.toInt())) {
            val px = intArrayOf(c)
            WidgetArt.tone(px, white = true)
            assertTrue(Integer.toHexString(px[0]), fullness(px[0]) > fullness(c))
        }
    }

    @Test
    fun theRootIsAFaintFrostUnderARoundedCardAndNoCardMeansNeither() {
        val size = sizes.getValue(WidgetForm.PILL)
        val frosted = inflate(WidgetSamples.playing, WidgetLook(colourful = false), size, withCover = true)
        assertEquals(android.R.id.background, frosted.id)
        val tint = (frosted.background as android.graphics.drawable.ColorDrawable).color
        assertEquals(38, tint ushr 24)
        val card = frosted.findViewById<android.widget.ImageView>(R.id.widget_surface)
        assertEquals(View.VISIBLE, card.visibility)
        assertEquals(150, card.imageAlpha)

        val none = inflate(WidgetSamples.playing, WidgetLook(background = false), size, withCover = true)
        assertEquals(0, (none.background as android.graphics.drawable.ColorDrawable).color ushr 24)
        assertEquals(View.GONE, none.findViewById<View>(R.id.widget_surface).visibility)
        // No widget has a shadow under its words.
        for (view in listOf(frosted, none)) assertEquals(0f, view.findViewById<TextView>(R.id.widget_title).shadowRadius)
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun rightToLeftTheButtonsKeepTheirOrderAndTheCoverChangesSides() {
        for (size in listOf(MusicWidgets.Size(344, 49, 4), MusicWidgets.Size(108, 133, 8), MusicWidgets.Size(344, 133, 16), MusicWidgets.Size(344, 300, 32))) {
            val view = inflate(WidgetSamples.playing, WidgetLook(), size, withCover = true)
            fun left(id: Int) = view.findViewById<View>(id).left
            assertTrue("$size", left(R.id.widget_prev) < left(R.id.widget_play) && left(R.id.widget_play) < left(R.id.widget_next))
        }
        val bar = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(344, 49, 4), withCover = true)
        assertTrue(bar.findViewById<View>(R.id.widget_cover_box).left > bar.width / 2)
    }

    @Test
    fun theBarsButtonsReachDownToItsEdge() {
        val view = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(344, 49, 4), withCover = true)
        val row = view.findViewById<View>(R.id.widget_transport)
        val d = app.resources.displayMetrics.density
        assertTrue("${row.height / d} dp", row.height / d >= 28)
        assertEquals((row.parent as View).height, row.bottom)
    }

    @Test
    fun aTitleInAnotherScriptDoesNotMoveTheButtons() {
        for (size in listOf(MusicWidgets.Size(344, 49, 4), MusicWidgets.Size(344, 133, 16))) {
            fun top(title: String) = inflate(WidgetSamples.playing.copy(title = title), WidgetLook(), size, withCover = true).findViewById<View>(R.id.widget_transport).top
            assertEquals("$size", top("Golden Hour"), top("\u0627\u0644\u0641\u0627\u0638"))
        }
    }

    @Test
    fun whileACoverLoadsTheCardKeepsTheLastSongsColour() {
        val size = MusicWidgets.Size(344, 49, 4)
        fun tint(views: android.widget.RemoteViews) = (views.apply(app, FrameLayout(app)).background as android.graphics.drawable.ColorDrawable).color
        val last = 0xFF5A2D6E.toInt()
        val waiting = tint(MusicWidgets.build(app, WidgetSamples.playing, WidgetLook(), size, null, colour = last))
        assertEquals(last and 0xFFFFFF, waiting and 0xFFFFFF)
        val none = tint(MusicWidgets.build(app, NowPlaying.EMPTY, WidgetLook(), size, null, colour = last))
        assertEquals("nothing playing: One UI's own card", WidgetColours.SURFACE_LIGHT and 0xFFFFFF, none and 0xFFFFFF)
    }

    @Test
    fun theBarsCoverIsACircleAndTheOthersAreRounded() {
        assertEquals(0.5f, MusicWidgets.coverPx(app, MusicWidgets.Size(344, 49, WidgetForm.ONE_UI_WIDE_SMALL)).corner, 0.001f)
        for (form in listOf(WidgetForm.SMALL, WidgetForm.WIDE, WidgetForm.LARGE)) {
            val box = MusicWidgets.coverPx(app, sizes.getValue(form))
            assertEquals(box.widthPx, box.heightPx)
            assertTrue("$form ${box.corner}", box.corner in 0.05f..0.3f)
        }
    }

    @Test
    fun thePlayButtonIsAlwaysAWholeCircle() {
        // Every form that has its disc, from its narrowest (a foldable's cover screen) up.
        val sizes = listOf(
            MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM), MusicWidgets.Size(344, 133, WidgetForm.ONE_UI_LARGE), MusicWidgets.Size(120, 150), MusicWidgets.Size(170, 180),
            MusicWidgets.Size(200, 150), MusicWidgets.Size(240, 160), MusicWidgets.Size(260, 150), MusicWidgets.Size(350, 170),
            MusicWidgets.Size(250, 270), MusicWidgets.Size(350, 350),
        )
        for (size in sizes) for (state in listOf(WidgetSamples.playing, NowPlaying.EMPTY)) {
            val view = inflate(state, WidgetLook(), size, withCover = true)
            val play = view.findViewById<View>(R.id.widget_play)
            assertTrue("$size: ${play.width} x ${play.height}", play.width > 0 && play.width == play.height)
            // Nothing above it cuts it: every parent up to the root holds the whole button.
            var child: View = play
            while (child !== view) {
                val parent = child.parent as View
                assertTrue("$size: play cut by its parent", child.left >= 0 && child.right <= parent.width && child.top >= 0 && child.bottom <= parent.height)
                child = parent
            }
        }
        // A narrow 4x2 drops Favourite and Queue so previous and next keep their room.
        val narrow = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(240, 160), withCover = true)
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.widget_like).visibility)
        val wide = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(350, 170), withCover = true)
        assertEquals(View.VISIBLE, wide.findViewById<View>(R.id.widget_queue).visibility)
    }

    @Test
    fun theBarsFiveButtonsAreTheSameDistanceApartUnderTheSong() {
        val view = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(344, 60, WidgetForm.ONE_UI_WIDE_SMALL), withCover = true)
        fun middle(id: Int): Float {
            var x = 0f
            var v: View = view.findViewById(id)
            x += v.width / 2f
            while (v !== view) {
                x += v.left
                v = v.parent as View
            }
            return x
        }
        val at = listOf(R.id.widget_shuffle_glyph, R.id.widget_prev_glyph, R.id.widget_play_glyph, R.id.widget_next_glyph, R.id.widget_repeat_glyph).map(::middle)
        val gaps = at.zipWithNext { a, b -> b - a }
        assertTrue("$gaps", gaps.max() - gaps.min() <= 2 * app.resources.displayMetrics.density)
    }

    @Test
    fun aOneRowBarDropsItsCover() {
        val view = inflate(WidgetSamples.playing, WidgetLook(), MusicWidgets.Size(125, 64), withCover = true)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_cover_box).visibility)
        assertEquals(WidgetSamples.playing.title, view.text(R.id.widget_title))
    }

    @Test
    fun theOneProviderIsOneOfOneUisOwnWidgetsInEverySizeWithAPreviewForEach() {
        val parser = app.resources.getXml(R.xml.widget_music)
        while (parser.next() != org.xmlpull.v1.XmlPullParser.START_TAG) Unit
        val ns = "http://schemas.android.com/apk/res-auto"
        assertEquals(0x2 or 0x4 or 0x8 or 0x10 or 0x20 or 0x40, parser.getAttributeIntValue(ns, "widgetSize", 0))
        assertEquals(0x4 or 0x8 or 0x10 or 0x20, parser.getAttributeIntValue(ns, "featuredWidget", 0))
        assertEquals(0x1, parser.getAttributeIntValue(ns, "widgetStyle", 0))
        val previews = mapOf(
            "previewLayoutSmall" to R.layout.widget_preview_2x1,
            "previewLayoutWideSmall" to R.layout.widget_preview_4x1,
            "previewLayoutMedium" to R.layout.widget_preview_2x2,
            "previewLayoutLarge" to R.layout.widget_preview_4x2,
            "previewLayoutExtraLarge" to R.layout.widget_preview_4x4,
            "previewLayoutExtraLargeLong" to R.layout.widget_preview_4x4,
        )
        for ((name, layout) in previews) assertEquals(name, layout, parser.getAttributeResourceValue(ns, name, 0))
        assertEquals(listOf(WideMusicWidget::class.java), MusicWidgets.providers)
    }

    @Test
    fun anOldTransparencyIsReadAsAnOpacityAndSavedAsOne() {
        val prefs = WidgetStore.prefs(app)
        prefs.edit().putInt("look_7_transparency", 25).putInt("look_8_transparency", 55).putInt("look_9_see_through", 40).putInt("look_10_see_through", 100).commit()
        assertEquals(WidgetLook(), WidgetStore.look(app, 7))
        assertEquals(30, WidgetStore.look(app, 8).opacity)
        assertEquals(WidgetLook(), WidgetStore.look(app, 9))
        assertEquals(WidgetLook(background = false), WidgetStore.look(app, 10))
        val chosen = WidgetStore.look(app, 10).copy(opacity = 1)
        WidgetStore.saveLook(app, 10, chosen)
        assertEquals(chosen, WidgetStore.look(app, 10))
        assertTrue(!prefs.contains("look_10_see_through"))
    }

    @Test
    fun theLaunchersSizesEachGetTheirOwnForm() {
        val options = Bundle().apply {
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(170f, 180f), SizeF(350f, 170f)))
        }
        val listed = MusicWidgets.sizes(app, options, MusicWidgets.Size(1, 1))
        assertEquals(listOf(WidgetForm.SMALL, WidgetForm.WIDE), listed.map { it.form })
        // A cover screen and an inner screen: one set of views holding both layouts.
        val views = MusicWidgets.views(app, WidgetSamples.playing, WidgetLook(), listed) { null }
        val shown = views.apply(app, FrameLayout(app))
        assertEquals(WidgetSamples.playing.title, shown.findViewById<TextView>(R.id.widget_title).text.toString())
        // One UI Home names the size too.
        options.putInt("semWidgetSize", WidgetForm.ONE_UI_LARGE)
        options.putFloat("semShapeRadius", 23.5f)
        assertEquals(23.5f, MusicWidgets.cornerDp(app, MusicWidgets.sizes(app, options, MusicWidgets.Size(1, 1)).first()))
        assertEquals(listOf(WidgetForm.WIDE, WidgetForm.WIDE), MusicWidgets.sizes(app, options, MusicWidgets.Size(1, 1)).map { it.form })
        // Nothing said yet: the provider's usual size.
        assertEquals(MusicWidgets.Size(350, 170), MusicWidgets.sizes(app, Bundle(), MusicWidgets.DEFAULT_SIZE).single())
    }

    @Test
    fun coversAreSmallAndOpaqueCoversAreHalfTheBytes() {
        val art = WidgetSamples.art(MusicWidgets.Cover(900, 900, 0f))
        assertTrue(art.bitmap.width <= WidgetArt.MAX_PX && art.bitmap.height <= WidgetArt.MAX_PX)
        assertEquals(android.graphics.Bitmap.Config.RGB_565, art.bitmap.config)
        assertTrue(art.colour != null)
        // A boxed cover has its rounded corners cut in (transparent), so it needs the alpha.
        val boxed = WidgetSamples.art(MusicWidgets.coverPx(app, sizes.getValue(WidgetForm.WIDE)))
        assertEquals(android.graphics.Bitmap.Config.ARGB_8888, boxed.bitmap.config)
        assertEquals(0, boxed.bitmap.getPixel(0, 0) ushr 24)
    }
}
