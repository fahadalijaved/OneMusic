package com.fahadali.onemusic.screens

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.permissions.Permissions
import com.github.takahirom.roborazzi.captureRoboImage
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/**
 * Shared steps of the Robolectric tests that start the app's screens (native graphics): what runs before the app starts, waiting for
 * a screen to settle, the system bars, and the capture of a picture.
 *
 * All pictures:  ./gradlew --no-daemon :app:testDebugUnitTest -Pscreens --tests '*screens*'
 * One class:     ... -Pscreens --tests '*screens.PhoneScreensTest'
 * Pictures: app/build/screens/<screen>[-w<width>]-<light|dark>.png.
 */
object Screens {
    val out: String get() = System.getProperty("screens.out") ?: "build/screens"

    /** A normal phone: 393 x 852 dp at xxhdpi (1179 x 2556 px), portrait. Dark: [PHONE_NIGHT]. */
    const val PHONE = "w393dp-h852dp-port-xxhdpi"
    const val PHONE_NIGHT = "w393dp-h852dp-port-night-xxhdpi"

    /** A large foldable's inner screen, unfolded and held sideways: 841 x 701 dp at 420 dpi (about 2208 x 1840 px). */
    const val UNFOLDED = "w841dp-h701dp-land-420dpi"

    /** A foldable's cover screen (folded), about 21:9. */
    const val FOLD_COVER = "w411dp-h960dp-port-420dpi"

    fun app(): Application = ApplicationProvider.getApplicationContext()

    /** A large screen: the main screen has the side menu (layout-sw600dp). */
    fun rail(a: Activity): Boolean = a.resources.configuration.smallestScreenWidthDp >= 600

    /**
     * The [page] as the app opens it on this screen: a window on a large one. Opened there as a full page, it would close and open itself
     * again in a window, and the test would hold the closed one.
     */
    fun opened(page: Intent): Intent = page
        .putExtra(SubPages.EXTRA_POP_OVER, app().resources.configuration.smallestScreenWidthDp >= SubPages.LARGE_SCREEN_DP)
        .putExtra(SubPages.EXTRA_FIRST, true)

    /** "light" or "dark", from the qualifiers the test runs with. */
    fun mode(): String = if ("night" in RuntimeEnvironment.getQualifiers().split('-')) "dark" else "light"

    /**
     * Before the activity starts: animations off (as a phone can set them), stored settings cleared. The first run is done and the
     * phone's music may be read, as on a phone in use, unless [onboarded] or [musicAccess] say otherwise.
     */
    fun prepare(onboarded: Boolean = true, musicAccess: Boolean = true) {
        warmUpNativeGraphics()
        val app = app()
        app.graph.device[DeviceKeys.ONBOARDING_DONE] = onboarded
        if (musicAccess) shadowOf(app).grantPermissions(Permissions.musicPermission)
        else shadowOf(app).denyPermissions(Permissions.musicPermission)
        // The main screen connects to the playback service. Robolectric would hand that connection a null component, which Media3
        // cannot take: the service refuses to bind instead, so the mini player stays idle (a test binds a state to it directly).
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        android.provider.Settings.Global.putFloat(app.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        android.provider.Settings.Global.putFloat(app.contentResolver, android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE, 0f)
        android.provider.Settings.Global.putFloat(app.contentResolver, android.provider.Settings.Global.WINDOW_ANIMATION_SCALE, 0f)
        runCatching { android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, 0f) }
    }

    /**
     * Robolectric's native graphics must be loaded on the test thread first: loaded first on a background thread its JNI setup cannot
     * find the java.nio classes and the JVM aborts.
     */
    private fun warmUpNativeGraphics() {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(0) }.recycle()
        android.graphics.BitmapFactory.decodeByteArray(ByteArray(0), 0, 0)
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
            copyPixelsToBuffer(java.nio.ByteBuffer.allocate(16))
            copyPixelsFromBuffer(java.nio.ByteBuffer.allocate(16))
            copyPixelsToBuffer(java.nio.IntBuffer.allocate(4))
            recycle()
        }
    }

    private const val WATCHDOG_GEN = "onemusic.screens.watchdog"

    /** After [seconds], writes the main thread's stack to <out>/hang-<name>.txt, so a test that hangs says where. */
    fun watchdog(name: String, seconds: Long = 240) {
        val gen = synchronized(System.getProperties()) {
            ((System.getProperty(WATCHDOG_GEN)?.toLongOrNull() ?: 0L) + 1).also { System.setProperty(WATCHDOG_GEN, it.toString()) }
        }
        Thread {
            Thread.sleep(seconds * 1000)
            if (System.getProperty(WATCHDOG_GEN) != gen.toString()) return@Thread
            File(out).mkdirs()
            val main = StringBuilder()
            repeat(10) { n ->
                Thread.getAllStackTraces().entries.firstOrNull { it.key.name.contains("Main Thread") || it.key.name == "main" }?.let { (t, st) ->
                    main.append("=== snapshot $n \"${t.name}\" ${t.state}\n")
                    st.forEach { main.append("    at ").append(it).append('\n') }
                }
                Thread.sleep(500)
            }
            File(out, "hang-$name.txt").writeText(main.toString())
        }.apply { isDaemon = true }.start()
    }

    /** Lets real time pass while the main looper runs one 16 ms frame per step. */
    fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(16)
        }
    }

    /**
     * The phone's system bars, which Robolectric's window does not have: a [statusDp] status bar and a [navDp] gesture bar, given to the
     * window's content as real insets (as the system gives them to an edge-to-edge app), then a layout pass. The bars are not drawn:
     * their area shows the page under them.
     */
    fun systemBars(a: Activity, statusDp: Int = 36, navDp: Int = 20) {
        val d = a.resources.displayMetrics.density
        val top = (statusDp * d).toInt()
        val bottom = (navDp * d).toInt()
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, top, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bottom))
            .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, top, 0, bottom))
            .setVisible(WindowInsetsCompat.Type.statusBars(), true)
            .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
            .build()
        val root = a.window.decorView
        val content = root.findViewById<ViewGroup>(android.R.id.content)
        // Kept: when the app asks for insets again later, Robolectric's window would hand out its own, which have no bars.
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, _ -> ViewCompat.onApplyWindowInsets(v, insets) }
        ViewCompat.dispatchApplyWindowInsets(content, insets)
        if (root.width > 0 && root.height > 0) {
            root.requestLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY),
            )
            root.layout(root.left, root.top, root.right, root.bottom)
            root.viewTreeObserver.dispatchOnPreDraw()
        }
        settle(300)
    }

    /** Runs [n] frames of app time (16 ms each) on the main looper, without real time passing. */
    fun stepFrames(n: Int) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    /** [settle] until [done] is true (checked on the main thread), at most [timeoutMs]. */
    fun settleUntil(timeoutMs: Long = 10_000, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (done()) return true
            settle(50)
        }
        return done()
    }

    /** Every text on screen under [root], for the test output and for checks. */
    fun texts(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            if (!v.isShown) return
            if (v is android.widget.TextView && !v.text.isNullOrBlank()) out += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    /** Every window root of the process (the activity's, a dialog's, a popup's). */
    fun windowRoots(): List<View> {
        val wmg = Class.forName("android.view.WindowManagerGlobal")
        val global = wmg.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = wmg.getMethod("getViewRootNames").invoke(global) as Array<String>
        return names.mapNotNull { wmg.getMethod("getRootView", String::class.java).invoke(global, it) as? View }
    }

    /**
     * The picture of the screen: the activity's window and every window of the process over it. Frames are stepped until two renders
     * in a row agree (at most about 0.6 s of app time). Fails if there is something to tap that TalkBack has no name for. Saved as <out>/<name>[-w<width>]-<light|dark>.png; returns the file.
     */
    fun shot(activity: Activity, name: String): File {
        repeat(MIN_CAPTURE_FRAMES) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        val nameless = windowRoots().filter { it.isShown }.flatMap(Spoken::nameless)
        check(nameless.isEmpty()) { "$name: TalkBack has no name for $nameless" }
        var last: Bitmap? = null
        for (i in 0 until 40) {
            val now = renderWindows(activity)
            val prev = last
            if (i >= 2 && prev != null && prev.sameAs(now)) {
                prev.recycle()
                last = now
                break
            }
            prev?.recycle()
            last = now
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        val bmp = last!!
        File(out).mkdirs()
        val config = activity.resources.configuration
        val size = if (config.smallestScreenWidthDp >= 600 || config.screenWidthDp >= 420) "-w${config.screenWidthDp}" else ""
        val file = File(out, "$name$size-${mode()}.png")
        // Roborazzi saves it (record mode, the default of -Pscreens); with roborazzi.test.compare / verify it compares it with the
        // picture already at that path instead. Without any Roborazzi mode the picture is written directly.
        val roborazzi = listOf("roborazzi.test.record", "roborazzi.test.compare", "roborazzi.test.verify").any { System.getProperty(it) == "true" }
        if (roborazzi) bmp.captureRoboImage(file)
        else file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        println("SCREENS: wrote ${file.path}")
        return file
    }

    /** Frames of app time [shot] lets pass first (1.6 s): a list's scroll bar fades, a window that has just opened finishes drawing. */
    private const val MIN_CAPTURE_FRAMES = 100

    /**
     * Robolectric's hardware renderer (the real HWUI pipeline of its native graphics): unlike View.draw on a software canvas it draws
     * elevation shadows, outline clips and render effects (the floating pill's blur). Null when it is not available.
     */
    private val hardwareShot: java.lang.reflect.Method? by lazy {
        runCatching {
            Class.forName("org.robolectric.shadows.HardwareRenderingScreenshot")
                .getDeclaredMethod("takeScreenshot", View::class.java, Bitmap::class.java).apply { isAccessible = true }
        }.onFailure { println("SCREENS: no hardware rendering: $it") }.getOrNull()
    }

    private fun drawRoot(v: View, canvas: Canvas) {
        val m = hardwareShot
        if (m != null) {
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            val ok = runCatching { m.invoke(null, v, b) }
                .onFailure { println("SCREENS: hardware rendering failed, software instead: ${it.cause ?: it}") }.isSuccess
            if (ok) {
                canvas.drawBitmap(b, 0f, 0f, null)
                b.recycle()
                return
            }
            b.recycle()
        }
        v.draw(canvas)
    }

    private fun renderWindows(activity: Activity): Bitmap {
        val main = activity.window.decorView
        val bmp = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawRoot(main, canvas)
        for (v in windowRoots()) {
            if (v === main || v.width == 0 || v.height == 0 || !v.isAttachedToWindow || !v.isShown) continue
            val lp = v.layoutParams as? WindowManager.LayoutParams
            if (lp != null && lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
                canvas.drawColor(android.graphics.Color.argb((lp.dimAmount * 255).toInt(), 0, 0, 0))
            }
            val at = IntArray(2).also { v.getLocationOnScreen(it) }
            // Robolectric puts every window at the top left; a dialog sits where its gravity says.
            if (lp != null && at[0] == 0 && at[1] == 0) {
                val vertical = lp.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK
                at[0] = (main.width - v.width) / 2
                at[1] = when (vertical) {
                    android.view.Gravity.BOTTOM -> main.height - v.height - lp.y
                    android.view.Gravity.TOP -> lp.y
                    else -> (main.height - v.height) / 2
                }
                if (v.width >= main.width) at[0] = 0
            }
            canvas.save()
            canvas.translate(at[0].toFloat(), at[1].toFloat())
            drawRoot(v, canvas)
            canvas.restore()
        }
        return bmp
    }
}
