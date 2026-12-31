package com.fahadali.onemusic.engine.download

import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertNotSame
import org.junit.Test

class DownloadEnqueueDispatchTest {

    @Test
    fun `download decisions never run on the main thread`() {
        assertNotSame(Dispatchers.Main, Downloads.defaultDispatcher)
    }
}
