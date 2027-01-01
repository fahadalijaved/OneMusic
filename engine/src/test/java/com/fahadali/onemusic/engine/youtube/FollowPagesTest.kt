package com.fahadali.onemusic.engine.youtube

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** A list that comes in parts is read to its end, and no feed can keep the reading going for ever. */
class FollowPagesTest {
    private val read = mutableListOf<Int>()

    /** Parts 0, 1, 2 …, each pointing at the next by its number, up to [last]. */
    private suspend fun follow(last: Int, most: Int, load: suspend (String) -> Int = { it.toInt() }, next: (Int) -> String? = { n -> "${n + 1}".takeIf { n < last } }) =
        OnlineMusic.followPages(0, most, load) { read += it; next(it) }

    @Test
    fun everyPartIsReadOnceAndInOrder() = runTest {
        follow(last = 36, most = 100)
        assertEquals((0..36).toList(), read)
    }

    @Test
    fun itStopsAtTheMostItMayRead() = runTest {
        follow(last = 36, most = 10)
        assertEquals((0..9).toList(), read)
    }

    @Test
    fun thatThereIsMoreIsSaidOnlyWhenItIsCut() = runTest {
        var cut = 0
        for ((last, most) in listOf(9 to 10, 8 to 10, 36 to 100)) OnlineMusic.followPages(0, most, { it.toInt() }, { cut++ }) { n -> "${n + 1}".takeIf { n < last } }
        assertEquals("whole lists", 0, cut)
        OnlineMusic.followPages(0, 10, { it.toInt() }, { cut++ }) { n -> "${n + 1}".takeIf { n < 10 } }
        assertEquals(1, cut)
    }

    @Test
    fun aPartThatPointsBackEndsTheList() = runTest {
        follow(last = 36, most = 100) { n -> if (n == 3) "1" else "${n + 1}" }
        assertEquals(listOf(0, 1, 2, 3), read)
    }

    @Test
    fun aPartThatDoesNotComeKeepsTheOnesBefore() = runTest {
        follow(last = 36, most = 100, load = { if (it == "4") throw IOException() else it.toInt() })
        assertEquals(listOf(0, 1, 2, 3), read)
    }

    @Test
    fun beingCalledOffIsNotTheEndOfTheList() {
        assertThrows(CancellationException::class.java) { runTest { follow(last = 36, most = 100, load = { throw CancellationException() }) } }
    }
}
