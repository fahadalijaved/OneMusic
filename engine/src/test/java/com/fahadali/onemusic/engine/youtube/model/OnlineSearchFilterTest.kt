package com.fahadali.onemusic.engine.youtube.model

import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineSearchFilterTest {

    @Test
    fun `library search filter defines correct params and requires auth`() {
        val filter = OnlineSearchFilter.LIBRARY
        assertEquals("Library", filter.label)
        assertEquals("agIYBA==", filter.params)
        assertTrue(filter.requiresAuth)
    }

    @Test
    fun `public catalog search filters do not require auth`() {
        val publicFilters = listOf(
            OnlineSearchFilter.ALL,
            OnlineSearchFilter.SONGS,
            OnlineSearchFilter.VIDEOS,
            OnlineSearchFilter.ALBUMS,
            OnlineSearchFilter.ARTISTS,
            OnlineSearchFilter.PLAYLISTS,
        )
        for (filter in publicFilters) {
            assertFalse("${filter.name} should not require auth", filter.requiresAuth)
        }
    }

    @Test
    fun `all filters have distinct non-empty labels`() {
        val labels = OnlineSearchFilter.entries.map { it.label }
        assertEquals(labels.distinct().size, labels.size)
        assertTrue(labels.all { it.isNotBlank() })
    }
}
