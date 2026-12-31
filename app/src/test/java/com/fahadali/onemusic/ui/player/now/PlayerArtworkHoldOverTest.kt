package com.fahadali.onemusic.ui.player.now

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.memory.MemoryCache
import com.fahadali.onemusic.engine.model.PLAYER_ART_MEMORY_CACHE_KEY_EXTRA
import com.fahadali.onemusic.engine.model.PLAYER_ART_PX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The full player's cover request: drawn over the last cover until it loads, under its own memory-cache identity. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PlayerArtworkHoldOverTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val previous = MemoryCache.Key("content://media/external/audio/albumart/1")

    @Test
    fun theNextCoverLoadsOverTheLastOne() {
        val art = PlayerArtwork("content://media/external/audio/albumart/2", context, previous)
        assertEquals(previous, art.request.placeholderMemoryCacheKey)
    }

    @Test
    fun thePlayersCoverHasItsOwnSizeInTheMemoryCache() {
        val art = PlayerArtwork("content://media/external/audio/albumart/2", context)
        assertEquals(PLAYER_ART_PX.toString(), art.request.memoryCacheKeyExtras[PLAYER_ART_MEMORY_CACHE_KEY_EXTRA])
        // Anything else that prepares the player's cover builds on the same request, so the player reads its decode.
        assertEquals(playerCoverRequest(context, art.url).build().memoryCacheKeyExtras, art.request.memoryCacheKeyExtras)
    }

    @Test
    fun aCoverSkippedBeforeItLoadedPassesTheLastOneOn() {
        val skipped = PlayerArtwork("content://media/external/audio/albumart/2", context, previous)
        assertEquals(previous, skipped.lastCover)
    }

    @Test
    fun theFirstCoverHasNothingToStandOn() {
        val art = PlayerArtwork("content://media/external/audio/albumart/1", context)
        assertNull(art.request.placeholderMemoryCacheKey)
        assertNull(art.lastCover)
    }
}
