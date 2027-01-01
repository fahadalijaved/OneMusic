package com.fahadali.onemusic.ui.common

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding

/** Space occupied by system UI, including a taskbar, window caption or display cutout. */
internal val WindowInsetsCompat.pageBars
    get() = getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())

/** [PageFrameLayout] already lifts its content by the keyboard height. */
internal val WindowInsetsCompat.pageBottom
    get() = (pageBars.bottom - getInsets(WindowInsetsCompat.Type.ime()).bottom).coerceAtLeast(0)

/** Keep the end of a scrolling page reachable, preserving its original spacing and any floating toolbar padding. */
internal fun View.leaveBottomRoom(extra: Int = 0, host: View = this) {
    val base = paddingBottom + extra
    ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets ->
        updatePadding(bottom = base + insets.pageBottom)
        insets
    }
    host.doOnAttach { ViewCompat.requestApplyInsets(it) }
}
