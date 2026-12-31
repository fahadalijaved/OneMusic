package com.fahadali.onemusic.ui.common

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform

/**
 * At most one value every [periodMs], and always the latest: the first value passes at once, then whatever came meanwhile is kept
 * (only the newest) and passes when the period is up. A throttle, not a debounce: a stream that never pauses still comes through
 * twice a second at 500 ms, where a debounce would hold it back until it stopped.
 */
fun <T> Flow<T>.throttleLatest(periodMs: Long): Flow<T> = conflate().transform { value ->
    emit(value)
    delay(periodMs)
}
