package com.fahadali.onemusic.ui.spotify

import android.app.Presentation
import android.content.MutableContextWrapper
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * A detached WebView stops producing frames. Spotify's virtual lists then keep returning the
 * last rows the activity drew. Keep just this page attached on a private, app-only display.
 * The surface is drained without reading or storing any pixels.
 */
internal class SpotifyScanWindow private constructor(
    private val surface: ImageReader,
    private val display: VirtualDisplay,
    private val window: Presentation,
    private val holder: FrameLayout,
) : AutoCloseable {
    fun attach(browser: WebView, context: MutableContextWrapper) {
        (browser.parent as? ViewGroup)?.removeView(browser)
        context.baseContext = window.context
        holder.addView(browser, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        browser.onResume()
    }

    override fun close() {
        holder.removeAllViews()
        window.dismiss()
        display.release()
        surface.close()
    }

    companion object {
        /** Prepare before the activity gives up its page. If unavailable the visible scan can continue. */
        fun open(browser: WebView): SpotifyScanWindow {
            val app = browser.context.applicationContext
            val manager = checkNotNull(app.getSystemService(DisplayManager::class.java))
            val width = browser.width
            val height = browser.height
            check(width > 0 && height > 0) { "Waiting for the browser layout" }
            val surface = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            var display: VirtualDisplay? = null
            var window: Presentation? = null
            try {
                surface.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
                display = checkNotNull(manager.createVirtualDisplay(
                    "OneMusic Spotify scan", width, height, browser.resources.displayMetrics.densityDpi, surface.surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                ))
                window = Presentation(app, display.display, android.R.style.Theme_Material_NoActionBar_Fullscreen)
                window.window?.apply {
                    addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    setWindowAnimations(0)
                }
                val holder = FrameLayout(window.context)
                window.setContentView(holder)
                window.show()
                return SpotifyScanWindow(surface, display, window, holder)
            } catch (failure: RuntimeException) {
                window?.dismiss()
                display?.release()
                surface.close()
                throw failure
            }
        }
    }
}
