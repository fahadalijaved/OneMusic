package com.fahadali.onemusic.engine.download.tag

import java.io.InputStream

/*
 * Reads the taggers' streaming paths need, written out because the InputStream methods that do them (readNBytes, skipNBytes) come
 * only with Android 13 and 14, and OneMusic runs from Android 8.
 */

/** Reads into [buffer] from [offset] until [length] bytes are in or the stream ends; how many came. */
internal fun InputStream.readAtMost(buffer: ByteArray, offset: Int, length: Int): Int {
    var total = 0
    while (total < length) {
        val read = read(buffer, offset + total, length - total)
        if (read < 0) break
        total += read
    }
    return total
}

/** Up to [count] bytes from here (fewer when the stream ends first). */
internal fun InputStream.readAtMost(count: Int): ByteArray {
    val buffer = ByteArray(count)
    val read = readAtMost(buffer, 0, count)
    return if (read == count) buffer else buffer.copyOf(read)
}

/** Skips exactly [count] bytes; fails when the stream ends first. */
internal fun InputStream.skipExactly(count: Long) {
    var left = count
    while (left > 0) {
        val skipped = skip(left)
        if (skipped > 0) {
            left -= skipped
            continue
        }
        if (read() == -1) error("the file ended ${left}B early")
        left--
    }
}
