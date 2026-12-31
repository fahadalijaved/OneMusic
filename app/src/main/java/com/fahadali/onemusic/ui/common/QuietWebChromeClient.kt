package com.fahadali.onemusic.ui.common

import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient

/**
 * Keeps a page's `console` output out of logcat. A message the client does not report handled is written to logcat by the WebView
 * itself, where no log redaction reaches it; every WebView in the app uses this client or one made from it.
 */
open class QuietWebChromeClient : WebChromeClient() {
    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
}
