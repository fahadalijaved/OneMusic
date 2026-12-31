package com.fahadali.onemusic.screens

import android.view.View
import androidx.annotation.IdRes
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.ui.detail.OpenedPage
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.shell.MainActivity

/** The main screen with a page opened over its tabs, as whoever is not on the main screen opens one. */
object Pages {

    fun launch(page: PageAddress): ActivityScenario<MainActivity> = ActivityScenario.launch(page.intent(Screens.app()))

    /** [check] on the main screen and [page] on it. (Everything is seeded before.) */
    fun <P : OpenedPage> on(page: PageAddress, check: (MainActivity, P) -> Unit) =
        launch(page).use { scenario -> scenario.onActivity { a -> check(a, a.opened()) } }
}

/** The page that shows. */
@Suppress("UNCHECKED_CAST")
fun <P : OpenedPage> MainActivity.opened(): P = checkNotNull(pages.top) { "no page is open" } as P

/** A view of the page: the tabs under it, and the pages, have views of the same names. */
fun <V : View> OpenedPage.find(@IdRes id: Int): V = requireView().findViewById(id)
