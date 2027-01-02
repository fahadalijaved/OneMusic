package com.fahadali.onemusic.screens

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.widget.MusicWidgets
import com.fahadali.onemusic.widget.NowPlaying
import com.fahadali.onemusic.widget.WideMusicWidget
import com.fahadali.onemusic.widget.WidgetArt
import com.fahadali.onemusic.widget.WidgetForm
import com.fahadali.onemusic.widget.WidgetLook
import com.fahadali.onemusic.widget.WidgetSamples
import com.fahadali.onemusic.widget.WidgetSettingsActivity
import com.fahadali.onemusic.widget.WidgetShape
import com.fahadali.onemusic.widget.WidgetStore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

/**
 * The home-screen music widgets, inflated from their RemoteViews as a launcher would, on a stand-in for a blurred wallpaper (the real
 * blur only shows on the phone): every form playing with the song's colour, paused without it, with nothing playing, and the
 * settings page; with no card at all; and the picker's preview of each size, at a phone's cell sizes and a
 * foldable cover screen's. Pictures: app/build/screens/widgets-*.png.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class WidgetScreensTest {

    @Test fun colourful() = sheet("widgets-colourful", WidgetSamples.playing, WidgetLook())
    @Test fun plain() = sheet("widgets-plain", WidgetSamples.paused, WidgetLook(colourful = false, opacity = 65))
    @Test fun idle() = sheet("widgets-idle", NowPlaying.EMPTY, WidgetLook())
    /** Right to left, with a title written that way. */
    @Test @Config(qualifiers = "ar-ldrtl-" + Screens.PHONE)
    fun rtl() = sheet("widgets-rtl", WidgetSamples.playing.copy(title = "\u0627\u0644\u0641\u0627\u0638"), WidgetLook())
    @Test fun arabicTitle() = sheet("widgets-arabic", WidgetSamples.playing.copy(title = "\u0627\u0644\u0641\u0627\u0638"), WidgetLook())
    @Test fun clear() = sheet("widgets-clear", WidgetSamples.playing, WidgetLook(background = false))
    @Test fun settings() = settingsPage()
    @Test fun fullCover() = fullSheet()

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun fullCoverDark() = fullSheet()

    @Test fun fullCoverSettings() = settingsPage(full = true)
    @Test fun previews() = previewSheet()

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun previewsDark() = previewSheet()

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun colourfulDark() = sheet("widgets-colourful", WidgetSamples.playing, WidgetLook())

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun plainDark() = sheet("widgets-plain", WidgetSamples.paused, WidgetLook(colourful = false, opacity = 65))

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun idleDark() = sheet("widgets-idle", NowPlaying.EMPTY, WidgetLook())

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun clearDark() = sheet("widgets-clear", WidgetSamples.playing, WidgetLook(background = false))

    @Test @Config(qualifiers = Screens.PHONE_NIGHT)
    fun settingsDark() = settingsPage()

    private val warm = WidgetSamples.cover()
    private val cool = WidgetSamples.cover(from = 0xFF1B7F8C.toInt(), to = 0xFF0E2A5C.toInt())

    /** Every form on one picture, at the sizes One UI's grids give them, cut as One UI Home cuts them. */
    private fun sheet(name: String, state: NowPlaying, look: WidgetLook) {
        Screens.prepare()
        val ctx: Context = Screens.app()
        val d = ctx.resources.displayMetrics.density
        fun px(dp: Int) = (dp * d).roundToInt()
        val small = px(36)
        state.upNext.forEachIndexed { i, next -> next.art?.let { WidgetArt.keep(it, WidgetArt.fromBitmap(WidgetSamples.cover(from = QUEUE[i % QUEUE.size], to = 0xFF1A1440.toInt()), small, small, 0.2f), 0.2f) } }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(28), px(20), px(28))
            layoutDirection = resources.configuration.layoutDirection
        }
        fun add(size: MusicWidgets.Size, state: NowPlaying, look: WidgetLook, cover: Bitmap?, parent: LinearLayout = column, gapDp: Int = 18) {
            val art = cover?.takeUnless { state.idle }?.let { WidgetSamples.art(MusicWidgets.coverPx(ctx, size, state.upNext.size), it) }
            // Rounded as the launcher rounds a widget (drawn here in software, where outlines do not clip).
            val frame = Rounded(
                ctx,
                when (size.form) {
                    WidgetForm.PILL -> FloatArray(4) { px(size.heightDp) / 2f }
                    WidgetForm.SMALL -> look.shape.corners(24 * d)
                    else -> FloatArray(4) { ctx.resources.getDimension(R.dimen.widget_radius) }
                },
            )
            frame.addView(MusicWidgets.build(ctx, state, look, size, art, wallpaper = if (Screens.mode() == "dark") 0xFF141A2E.toInt() else 0xFF9DC3E8.toInt()).apply(ctx, frame))
            parent.addView(frame, LinearLayout.LayoutParams(px(size.widthDp), px(size.heightDp)).apply { bottomMargin = px(gapDp); marginEnd = px(gapDp) })
        }
        val rose = WidgetSamples.cover(from = 0xFFD96A78.toInt(), to = 0xFF9C3F55.toInt())
        // A foldable's cover screen (six short columns): the bar, the 2x1 bars, the 2x2s and the 4x2.
        add(MusicWidgets.Size(344, 49, WidgetForm.ONE_UI_WIDE_SMALL), state, look, rose)
        fun row() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }.also {
            column.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        row().also {
            add(MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM), state, look, rose, it, gapDp = 10)
            add(MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM), state, look.copy(shape = WidgetShape.BUD_FALLING), cool, it, gapDp = 10)
            add(MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM), state, look.copy(shape = WidgetShape.SPROUT_LEFT), warm, it, gapDp = 0)
        }
        add(MusicWidgets.Size(344, 133, WidgetForm.ONE_UI_LARGE), state.copy(title = "Tidal Lines", artist = "Marrow & Moss"), look, cool)
        // A phone's four columns.
        add(MusicWidgets.Size(350, 84, WidgetForm.ONE_UI_WIDE_SMALL), state, look, warm)
        row().also {
            add(MusicWidgets.Size(108, 49, WidgetForm.ONE_UI_SMALL), state, look, rose, it)
            add(MusicWidgets.Size(166, 76, WidgetForm.ONE_UI_SMALL), state, look, cool, it, gapDp = 0)
        }
        row().also {
            add(MusicWidgets.Size(166, 176, WidgetForm.ONE_UI_MEDIUM), state, look, warm, it)
            add(MusicWidgets.Size(166, 176, WidgetForm.ONE_UI_MEDIUM), state, look.copy(showCover = false), rose, it, gapDp = 0)
        }
        add(MusicWidgets.Size(250, 150, WidgetForm.ONE_UI_LARGE), state, look, warm)
        // Four rows high: the songs to come, as many as there is room for, and a queue that ends.
        add(MusicWidgets.Size(344, 300, WidgetForm.ONE_UI_EXTRA_LARGE), state, look, rose)
        add(MusicWidgets.Size(344, 382, WidgetForm.ONE_UI_EXTRA_LARGE), state, look, rose)
        add(MusicWidgets.Size(344, 382, WidgetForm.ONE_UI_EXTRA_LARGE), state.copy(upNext = state.upNext.take(1)), look, warm, gapDp = 0)

        val width = px(390)
        column.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        column.layout(0, 0, column.measuredWidth, column.measuredHeight)
        val bmp = Bitmap.createBitmap(column.measuredWidth, column.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        wallpaper(canvas, bmp.width, bmp.height, night = Screens.mode() == "dark")
        column.draw(canvas)
        save(bmp, name)
    }

    /** The 2x2 that is all cover, on covers of every kind, beside the usual one. */
    private fun fullSheet() {
        Screens.prepare()
        val ctx: Context = Screens.app()
        val d = ctx.resources.displayMetrics.density
        fun px(dp: Int) = (dp * d).roundToInt()
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(28), px(20), px(28)) }
        fun row() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }.also { column.addView(it, LinearLayout.LayoutParams(-2, -2)) }
        fun LinearLayout.add(size: MusicWidgets.Size, cover: Bitmap?, look: WidgetLook = WidgetLook(fullCover = true), state: NowPlaying = WidgetSamples.playing) {
            val art = cover?.let { WidgetSamples.art(MusicWidgets.coverPx(ctx, size, full = MusicWidgets.full(look, size, state)), it) }
            val frame = Rounded(ctx, look.shape.corners(24 * d))
            frame.addView(MusicWidgets.build(ctx, state, look, size, art, wallpaper = if (Screens.mode() == "dark") 0xFF141A2E.toInt() else 0xFF9DC3E8.toInt()).apply(ctx, frame))
            addView(frame, LinearLayout.LayoutParams(px(size.widthDp), px(size.heightDp)).apply { bottomMargin = px(14); marginEnd = px(10) })
        }
        val cell = MusicWidgets.Size(166, 176, WidgetForm.ONE_UI_MEDIUM)
        val fold = MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM)
        row().apply { add(cell, warm); add(cell, warm, WidgetLook()) }
        row().apply { add(cell, busy()); add(cell, flat(0xFFFFFFFF.toInt())) }
        row().apply { add(cell, flat(0xFFE8E070.toInt()), state = WidgetSamples.paused.copy(title = "A Much Longer Name Than Any Row Has Room For")); add(cell, flat(0xFF050505.toInt())) }
        row().apply { add(fold, cool); add(fold, busy(), WidgetLook(fullCover = true, shape = WidgetShape.BUD_FALLING)); add(fold, null) }
        row().apply { add(fold, warm, WidgetLook(fullCover = true, shape = WidgetShape.SPROUT_LEFT)); add(fold, warm, state = NowPlaying.EMPTY); add(MusicWidgets.Size(108, 190, WidgetForm.ONE_UI_MEDIUM), cool) }
        val width = px(390)
        column.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        column.layout(0, 0, column.measuredWidth, column.measuredHeight)
        val bmp = Bitmap.createBitmap(column.measuredWidth, column.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        wallpaper(canvas, bmp.width, bmp.height, night = Screens.mode() == "dark")
        column.draw(canvas)
        save(bmp, "widgets-full")
    }

    private fun flat(colour: Int) = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(colour); setHasAlpha(false) }

    /** A cover with sharp light and dark parts and writing down to its foot. */
    private fun busy(): Bitmap = flat(0xFFF2EEE4.toInt()).also { bmp ->
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for ((i, colour) in intArrayOf(0xFF111111.toInt(), 0xFFD0342C.toInt(), 0xFF1D4E89.toInt(), 0xFFF7B32B.toInt(), 0xFF111111.toInt()).withIndex()) c.drawRect(i * 90f, 60f + i * 30, i * 90f + 50, 400f, p.apply { color = colour })
        c.drawText("MIDNIGHT", 24f, 350f, p.apply { color = 0xFFFFFFFF.toInt(); textSize = 74f; isFakeBoldText = true })
        bmp.setHasAlpha(false)
    }

    /**
     * The picker's previews (widget_preview_*), each at the size One UI's picker shows it at (2x1, 4x1, 2x2, 4x2, 4x4).
     */
    private fun previewSheet() {
        Screens.prepare()
        val ctx: Context = Screens.app()
        val d = ctx.resources.displayMetrics.density
        fun px(dp: Int) = (dp * d).roundToInt()
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(28), px(20), px(28))
        }
        fun row() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }.also {
            column.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        fun add(layout: Int, wDp: Int, hDp: Int, parent: LinearLayout) {
            val frame = Rounded(ctx, FloatArray(4) { if (hDp < 100) px(hDp) / 2f else ctx.resources.getDimension(R.dimen.widget_radius) })
            frame.addView(android.widget.RemoteViews(ctx.packageName, layout).apply(ctx, frame))
            parent.addView(frame, LinearLayout.LayoutParams(px(wDp), px(hDp)).apply { bottomMargin = px(16); marginEnd = px(16) })
        }
        row().also { add(R.layout.widget_preview_2x1, 125, 52, it) }
        row().also { add(R.layout.widget_preview_4x1, 270, 52, it) }
        row().also { add(R.layout.widget_preview_2x2, 125, 130, it) }
        row().also { add(R.layout.widget_preview_4x2, 270, 130, it) }
        row().also { add(R.layout.widget_preview_4x4, 270, 280, it) }

        val width = px(390)
        column.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        column.layout(0, 0, column.measuredWidth, column.measuredHeight)
        val bmp = Bitmap.createBitmap(column.measuredWidth, column.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        wallpaper(canvas, bmp.width, bmp.height, night = Screens.mode() == "dark")
        column.draw(canvas)
        save(bmp, "widgets-previews")
    }

    /** A blurred wallpaper's look: soft blobs of colour, as One UI's blur leaves a photo behind the glass. */
    private fun wallpaper(c: Canvas, w: Int, h: Int, night: Boolean) {
        c.drawColor(if (night) 0xFF141A2E.toInt() else 0xFF9DC3E8.toInt())
        val blobs = if (night) {
            listOf(Triple(0.2f, 0.15f, 0xFF5B2F6E.toInt()), Triple(0.85f, 0.45f, 0xFF1F4E5F.toInt()), Triple(0.3f, 0.85f, 0xFF6B3A2A.toInt()))
        } else {
            listOf(Triple(0.2f, 0.15f, 0xFFF4B6C2.toInt()), Triple(0.85f, 0.45f, 0xFFB8E0D2.toInt()), Triple(0.3f, 0.85f, 0xFFFFD8A8.toInt()))
        }
        for ((x, y, color) in blobs) {
            val r = w * 0.8f
            c.drawCircle(x * w, y * h, r, Paint().apply { shader = RadialGradient(x * w, y * h, r, color, Color.TRANSPARENT, Shader.TileMode.CLAMP) })
        }
    }

    private fun settingsPage(full: Boolean = false) {
        Screens.prepare()
        val ctx: Context = Screens.app()
        val id = shadowOf(AppWidgetManager.getInstance(ctx)).createWidget(WideMusicWidget::class.java, R.layout.widget_music_wide)
        WidgetStore.saveNowPlaying(ctx, WidgetSamples.playing)
        val look = WidgetLook(fullCover = full)
        if (full) {
            WidgetStore.saveLook(ctx, id, look)
            AppWidgetManager.getInstance(ctx).updateAppWidgetOptions(id, android.os.Bundle().apply {
                putInt("semWidgetSize", WidgetForm.ONE_UI_MEDIUM)
                putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(android.util.SizeF(166f, 176f)))
            })
        }
        val size = MusicWidgets.sizes(ctx, AppWidgetManager.getInstance(ctx), id).first()
        val box = MusicWidgets.coverPx(ctx, size, full = MusicWidgets.full(look, size, WidgetSamples.playing))
        WidgetArt.keep(WidgetSamples.playing.artworkUrl!!, WidgetSamples.art(box, warm), box.corner, box.strip)
        val activity = Robolectric.buildActivity(WidgetSettingsActivity::class.java, WidgetSettingsActivity.intent(ctx, id)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        Screens.systemBars(activity)
        Screens.shot(activity, if (full) "widget-settings-full" else "widget-settings")
    }

    /** A frame that clips what it draws to its corners. */
    private class Rounded(context: Context, private val corners: FloatArray) : android.widget.FrameLayout(context) {
        private val path = android.graphics.Path()
        override fun dispatchDraw(canvas: Canvas) {
            path.reset()
            path.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), FloatArray(8) { corners[it / 2] }, android.graphics.Path.Direction.CW)
            canvas.save()
            canvas.clipPath(path)
            super.dispatchDraw(canvas)
            canvas.restore()
        }
    }

    private fun save(bmp: Bitmap, name: String) {
        val dir = File(Screens.out).apply { mkdirs() }
        val file = File(dir, "$name-${Screens.mode()}.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENS: wrote ${file.path}")
    }

    private companion object {
        /** The covers of the songs to come. */
        val QUEUE = intArrayOf(0xFF2E8B57.toInt(), 0xFFE0A030.toInt(), 0xFF4060C0.toInt(), 0xFFB04890.toInt(), 0xFF30A0A8.toInt(), 0xFFD05038.toInt())
    }
}
