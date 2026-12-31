package com.fahadali.onemusic.ui.common

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** The one thread every list works out its differences on, in order, off the main thread. */
object ListDiffer {
    val executor: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ListDiff").apply { isDaemon = true } }
}
