package com.fahadali.onemusic.ui.detail

import android.app.Activity
import android.os.Bundle

/**
 * The way in by a page's old name. Shortcuts on a home screen, a widget drawn before an update and the phone's list of recent apps name
 * the page as the activity it once was; that activity is still there and leads to the page on the main screen. It draws nothing and is
 * gone at once (Theme.NoDisplay in the manifest).
 */
abstract class PageDoor(private val kind: PageAddress.Kind) : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(PageAddress(kind, intent.extras ?: Bundle()).intent(this, alone = true))
        finish()
    }
}
