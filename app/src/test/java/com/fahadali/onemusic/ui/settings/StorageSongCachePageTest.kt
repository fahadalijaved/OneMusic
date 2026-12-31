package com.fahadali.onemusic.ui.settings

import android.content.DialogInterface
import android.text.format.Formatter
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.CacheLimits
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * Settings > Storage and data's Song cache group: the size limit (a single choice over every limit), the used size, and Clear song
 * cache (confirmed; greyed out with "Clearing…" while it runs; greyed out with nothing to clear).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class StorageSongCachePageTest {

    private fun page(cache: FakeSongCache, block: (PreferenceFragmentCompat) -> Unit) {
        Screens.prepare()
        Screens.app().graph.songCacheWork = cache.work()
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.STORAGE)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                block(a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat)
            }
        }
    }

    private fun PreferenceFragmentCompat.row(key: String): Preference = findPreference(key)!!

    private fun used(f: PreferenceFragmentCompat, bytes: Long, of: Int = R.string.storage_cache_limit_1g) =
        f.getString(R.string.storage_cache_used_of, Formatter.formatShortFileSize(f.requireContext(), bytes), f.getString(of))

    @Test
    fun theUsedSizeShowsWhenThePageOpens() = page(FakeSongCache(640_000_000)) { f ->
        assertEquals(used(f, 640_000_000), f.row("cache_limit").summary.toString())
        assertTrue(f.row("cache_clear").isEnabled)
    }

    @Test
    fun anEmptyCacheHasNothingToClear() = page(FakeSongCache(0)) { f ->
        assertFalse(f.row("cache_clear").isEnabled)
    }

    @Test
    fun clearIsConfirmedAndGreyedOutWhileItRuns() {
        val cache = FakeSongCache(300_000_000).apply { gate = CompletableDeferred() }
        page(cache) { f ->
            val clear = f.row("cache_clear")
            clear.performClick()
            Screens.settle(100)
            assertEquals("nothing before the answer", 0, cache.clears)
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            Screens.settle(200)
            assertEquals(1, cache.clears)
            assertFalse(clear.isEnabled)
            assertEquals(f.getString(R.string.storage_cache_clearing), clear.summary.toString())

            cache.gate.complete(Unit)
            Screens.settle(300)
            assertNull(clear.summary)
            assertFalse("nothing left to clear", clear.isEnabled)
            assertEquals(used(f, 0), f.row("cache_limit").summary.toString())
        }
    }

    @Test
    fun theLimitIsASingleChoiceOfEverySize() = page(FakeSongCache(10)) { f ->
        val row = f.row("cache_limit") as ChoicePreference
        assertEquals(CacheLimits.ALL, row.entryValues.map { it.toString() })
        assertEquals(CacheLimits.ALL.size, row.entries.size)
        row.callChangeListener("5g")
        Screens.settle(200)
        assertEquals("5g", Screens.app().graph.settings[Keys.AUDIO_CACHE_LIMIT])
        assertEquals(used(f, 10, R.string.storage_cache_limit_5g), f.row("cache_limit").summary.toString())
    }

    @Test
    fun everyLimitHasItsOwnName() {
        val names = CacheLimits.ALL.map(StorageFragment::cacheLimitLabel)
        assertEquals(names.size, names.toSet().size)
    }
}
