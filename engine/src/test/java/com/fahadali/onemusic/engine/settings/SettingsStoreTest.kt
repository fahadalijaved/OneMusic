package com.fahadali.onemusic.engine.settings

import com.fahadali.onemusic.engine.sound.Bands
import com.fahadali.onemusic.engine.sound.SoundPreset
import com.fahadali.onemusic.engine.sound.SoundSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreTest {

    private val flag = BooleanKey("test_flag", false)
    private val volume = IntKey("test_volume", 50, 0..100)
    private val speed = FloatKey("test_speed", 1f, 0.5f..2f)
    private val mode = ChoiceKey("test_mode", "b", listOf("a", "b", "c"))
    private val order = StringListKey("test_order", listOf("x", "y"))

    @Test
    fun unsetKeysReadTheirDefaults() {
        val store = SettingsStore(MemoryPrefs())
        assertEquals(false, store[flag])
        assertEquals(50, store[volume])
        assertEquals(1f, store[speed])
        assertEquals("b", store[mode])
        assertEquals(listOf("x", "y"), store[order])
    }

    @Test
    fun setStoresPublishesAndSurvivesReopening() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        val flow = store.flow(volume)
        store[volume] = 70
        assertEquals(70, flow.value)
        assertEquals(70, store[volume])
        assertEquals(70, SettingsStore(prefs)[volume])
    }

    @Test
    fun valuesAreClampedBeforeTheyAreStored() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        store[volume] = 400
        assertEquals(100, store[volume])
        assertEquals(100, prefs.values["test_volume"])
        store[speed] = Float.NaN
        assertEquals(1f, store[speed])
        store[speed] = 0.1f
        assertEquals(0.5f, store[speed])
        store[mode] = "zzz"
        assertEquals("b", store[mode])
        store[order] = listOf("a", "b", "a")
        assertEquals(listOf("a", "b"), store[order])
    }

    /** Most bands of a curve are the same: dropped as duplicates, the listener's own curve was never heard. */
    @Test
    fun theEqualizersCurveKeepsEveryBand() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        val curve = listOf(0f, 10f, 10f, -10f, -10f, 10f, 0f, 0f, 10f, 0f)
        store[Keys.SOUND_ON] = true
        store[Keys.SOUND_PRESET] = SoundPreset.CUSTOM.word
        store[Keys.SOUND_BANDS] = Bands.encode(curve)
        assertEquals(curve, SoundSettings.read(store).soundingBands)
        assertEquals("the app started again", curve, SoundSettings.read(SettingsStore(prefs)).soundingBands)
        val restored = SettingsStore(MemoryPrefs()).apply { import(store.export()) }
        assertEquals("from a backup", curve, SoundSettings.read(restored).soundingBands)
    }

    @Test
    fun storedValuesOutOfRangeOrOfTheWrongTypeReadAsValidValues() {
        val prefs = MemoryPrefs(mapOf("test_volume" to -5, "test_flag" to "yes", "test_mode" to "q"))
        val store = SettingsStore(prefs)
        assertEquals(0, store[volume])
        assertEquals(false, store[flag])
        assertEquals("b", store[mode])
    }

    @Test
    fun resetForgetsTheValue() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        store[flag] = true
        assertTrue(store.flow(flag).value)
        store.reset(flag)
        assertFalse(store[flag])
        assertFalse("test_flag" in prefs.values)
    }

    @Test
    fun oneFlowPerKey() {
        val store = SettingsStore(MemoryPrefs())
        store[order] = listOf("z")
        assertSame(store.flow(order).value, store.flow(order).value)
        assertEquals(listOf("z"), store.flow(order).value)
    }

    @Test
    fun aNewFileGetsTheCurrentSchemaVersion() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals(SettingsStore.SCHEMA_VERSION, store.schemaVersion)
        assertEquals(SettingsStore.SCHEMA_VERSION, prefs.values[SettingsStore.SCHEMA_KEY])
    }

    @Test
    fun aNewerSchemaIsLeftAlone() {
        val newer = SettingsStore.SCHEMA_VERSION + 3
        val prefs = MemoryPrefs(mapOf(SettingsStore.SCHEMA_KEY to newer))
        assertEquals(newer, SettingsStore(prefs).schemaVersion)
    }

    @Test
    fun keyNamesAreUniqueAndDefaultsValid() {
        val names = Keys.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertFalse(SettingsStore.SCHEMA_KEY in names)
        val store = SettingsStore(MemoryPrefs())
        for (key in Keys.all) {
            @Suppress("UNCHECKED_CAST")
            val k = key as Key<Any>
            assertEquals(k.name, k.default, store[k])
        }
        assertEquals(ThemeModes.SYSTEM, store[Keys.THEME_MODE])
    }

    @Test
    fun deviceKeysAreUniqueAndApartFromTheSettings() {
        val names = DeviceKeys.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertFalse(SettingsStore.SCHEMA_KEY in names)
        assertEquals("a name in both files would be ambiguous", emptySet<String>(), names.toSet() intersect Keys.all.map { it.name }.toSet())
        val store = SettingsStore(MemoryPrefs())
        for (key in DeviceKeys.all) {
            @Suppress("UNCHECKED_CAST")
            val k = key as Key<Any>
            assertEquals(k.name, k.default, store[k])
        }
        store[DeviceKeys.MUSIC_ACCESS.quietRefusals] = 9
        assertEquals(PermissionRefusals.MAX_QUIET, store[DeviceKeys.MUSIC_ACCESS.quietRefusals])
    }

    @Test
    fun playbackValuesStayInTheirRanges() {
        val store = SettingsStore(MemoryPrefs())
        assertEquals(1f, store[Keys.PLAY_SPEED])
        assertEquals(0, store[Keys.CROSSFADE_SECONDS])
        assertEquals(QueueOnTap.PLAY_ALL, store[Keys.QUEUE_ON_TAP])
        store[Keys.PLAY_SPEED] = 3f
        store[Keys.CROSSFADE_SECONDS] = -1
        store[Keys.QUEUE_ON_TAP] = "shuffle"
        assertEquals(2f, store[Keys.PLAY_SPEED])
        assertEquals(0, store[Keys.CROSSFADE_SECONDS])
        assertEquals(QueueOnTap.PLAY_ALL, store[Keys.QUEUE_ON_TAP])
    }

    @Test
    fun queueAndPlayerKeysHaveTheOldDefaultsAndStayInRange() {
        val store = SettingsStore(MemoryPrefs())
        assertFalse(store[Keys.SHUFFLE_ENABLED])
        assertEquals(0, store[Keys.REPEAT_MODE])
        assertFalse(store[Keys.SWIPE_TO_PLAY_NEXT])
        assertFalse(store[Keys.SHOW_QUEUE_HISTORY])
        assertTrue(store[Keys.SLEEP_TIMER_FADE_OUT])
        assertTrue(store[Keys.STOP_ON_TASK_REMOVED])
        store[Keys.REPEAT_MODE] = 7
        assertEquals(2, store[Keys.REPEAT_MODE])
        store[Keys.REPEAT_MODE] = -1
        assertEquals(0, store[Keys.REPEAT_MODE])
    }

    @Test
    fun theLibrarySettingsStartAsTheTabsOpen() {
        val store = SettingsStore(MemoryPrefs())
        assertEquals("name", store[Keys.TRACKS_SORT])
        assertEquals(listOf("name", "artist", "album", "date_added", "duration"), Keys.TRACKS_SORT.choices)
        assertEquals("modified", store[Keys.PLAYLISTS_SORT])
        assertEquals("date_added", store[Keys.FAVOURITES_SORT])
        assertEquals(FavouriteFilters.ALL, store[Keys.FAVOURITES_FILTER])
        assertEquals(true, store[Keys.ALBUMS_AS_GRID])
        assertEquals(false, store[Keys.ARTISTS_AS_GRID])
        assertEquals(true, store[Keys.FILTER_SHORT_AUDIO])
        assertEquals(true, store[Keys.NO_DUPLICATES_IN_PLAYLIST])
        assertEquals(false, store[Keys.HISTORY_PAUSED])
        assertEquals(true, store[Keys.SEARCH_HISTORY_ENABLED])
        assertEquals(emptyList<String>(), store[Keys.HIDDEN_FOLDERS])
        // A sort this version does not know reads as the default.
        val stored = SettingsStore(MemoryPrefs(mapOf("tracks_sort" to "colour")))
        assertEquals("name", stored[Keys.TRACKS_SORT])
    }

    @Test
    fun theYouTubeAccountChoicesStartAsTheOwnerChose() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertFalse("Premium is asked, not assumed", store[Keys.PREMIUM_AUDIO])
        assertTrue("plays go to the account's history unless turned off", store[Keys.SEND_PLAYS_TO_ACCOUNT])
        assertTrue(Keys.PREMIUM_AUDIO in Keys.all)
        assertTrue(Keys.SEND_PLAYS_TO_ACCOUNT in Keys.all)
        store[Keys.PREMIUM_AUDIO] = true
        store[Keys.SEND_PLAYS_TO_ACCOUNT] = false
        assertTrue(SettingsStore(prefs)[Keys.PREMIUM_AUDIO])
        assertFalse(SettingsStore(prefs)[Keys.SEND_PLAYS_TO_ACCOUNT])
        assertEquals("premium_audio", Keys.PREMIUM_AUDIO.name)
        assertEquals("send_plays_to_account", Keys.SEND_PLAYS_TO_ACCOUNT.name)
    }

    @Test
    fun theStreamingChoicesStartAsTheOwnerChose() {
        val store = SettingsStore(MemoryPrefs())
        assertEquals("high", store[Keys.STREAM_QUALITY_WIFI])
        assertEquals("high", store[Keys.STREAM_QUALITY_MOBILE])
        assertEquals("1g", store[Keys.AUDIO_CACHE_LIMIT])
        assertTrue(store[Keys.PREFETCH_ON_MOBILE])
        assertTrue(store[Keys.AUTOPLAY])
        for (key in listOf(Keys.STREAM_QUALITY_WIFI, Keys.STREAM_QUALITY_MOBILE, Keys.AUDIO_CACHE_LIMIT, Keys.PREFETCH_ON_MOBILE, Keys.AUTOPLAY)) {
            assertTrue(key.name, key in Keys.all)
        }
    }

    @Test
    fun theDownloadChoicesStartAsTheOwnerChose() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals("normal", store[Keys.DOWNLOAD_QUALITY])
        assertTrue("downloads wait for Wi-Fi unless told otherwise", store[Keys.DOWNLOAD_WIFI_ONLY])
        assertEquals("music", store[Keys.DOWNLOAD_LOCATION])
        for (key in listOf(Keys.DOWNLOAD_QUALITY, Keys.DOWNLOAD_WIFI_ONLY, Keys.DOWNLOAD_LOCATION)) {
            assertTrue(key.name, key in Keys.all)
        }
        assertEquals("download_quality", Keys.DOWNLOAD_QUALITY.name)
        assertEquals("download_wifi_only", Keys.DOWNLOAD_WIFI_ONLY.name)
        assertEquals("download_location", Keys.DOWNLOAD_LOCATION.name)
        store[Keys.DOWNLOAD_QUALITY] = "high"
        store[Keys.DOWNLOAD_LOCATION] = "app"
        assertEquals("high", SettingsStore(prefs)[Keys.DOWNLOAD_QUALITY])
        assertEquals("app", SettingsStore(prefs)[Keys.DOWNLOAD_LOCATION])
        store[Keys.DOWNLOAD_QUALITY] = "lossless"
        assertEquals("a value not offered reads as the default", "normal", SettingsStore(prefs)[Keys.DOWNLOAD_QUALITY])
    }

    @Test
    fun theDownloadsPageSortStartsNewestFirst() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals("date", store[Keys.DOWNLOADS_SORT])
        assertEquals("downloads_sort", Keys.DOWNLOADS_SORT.name)
        assertTrue(Keys.DOWNLOADS_SORT in Keys.all)
        store[Keys.DOWNLOADS_SORT] = "size"
        assertEquals("size", SettingsStore(prefs)[Keys.DOWNLOADS_SORT])
        store[Keys.DOWNLOADS_SORT] = "artist"
        assertEquals("a sort not offered reads as the default", "date", SettingsStore(prefs)[Keys.DOWNLOADS_SORT])
    }

    @Test
    fun theDownloadNotificationAskIsKeptPerDevice() {
        val store = SettingsStore(MemoryPrefs())
        assertFalse(store[DeviceKeys.DOWNLOAD_NOTIF_ASKED])
        assertEquals("download_notif_asked", DeviceKeys.DOWNLOAD_NOTIF_ASKED.name)
        assertTrue(DeviceKeys.DOWNLOAD_NOTIF_ASKED in DeviceKeys.all)
        assertFalse(DeviceKeys.DOWNLOAD_NOTIF_ASKED in Keys.all)
    }

    @Test
    fun offlineModeIsKeptPerDeviceAndStartsOff() {
        val store = SettingsStore(MemoryPrefs())
        assertFalse(store[DeviceKeys.OFFLINE_MODE])
        assertEquals("offline_mode", DeviceKeys.OFFLINE_MODE.name)
        assertTrue(DeviceKeys.OFFLINE_MODE in DeviceKeys.all)
        assertFalse("not backed up with the settings", DeviceKeys.OFFLINE_MODE in Keys.all)
    }

    @Test
    fun smartDownloadsStartOffWithTwoGigabytesAndEverySource() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertFalse(store[Keys.SMART_DOWNLOADS])
        assertEquals("smart_downloads", Keys.SMART_DOWNLOADS.name)
        assertEquals("2g", store[Keys.SMART_DOWNLOADS_LIMIT])
        assertEquals("smart_downloads_limit", Keys.SMART_DOWNLOADS_LIMIT.name)
        assertEquals(listOf("favorites", "on_repeat", "followed"), store[Keys.SMART_DOWNLOADS_SOURCES])
        assertEquals("smart_downloads_sources", Keys.SMART_DOWNLOADS_SOURCES.name)
        assertTrue(listOf(Keys.SMART_DOWNLOADS, Keys.SMART_DOWNLOADS_LIMIT, Keys.SMART_DOWNLOADS_SOURCES).all { it in Keys.all })
        store[Keys.SMART_DOWNLOADS_LIMIT] = "3g"
        assertEquals("a cap not offered reads as the default", "2g", SettingsStore(prefs)[Keys.SMART_DOWNLOADS_LIMIT])
        assertEquals(500L * 1024 * 1024, SmartLimits.bytes("500m"))
        assertEquals(10L * 1024 * 1024 * 1024, SmartLimits.bytes("10g"))
        assertEquals(2048L * 1024 * 1024, SmartLimits.bytes("nonsense"))
    }

    @Test
    fun smartDownloadsLastRunIsKeptPerDevice() {
        val store = SettingsStore(MemoryPrefs())
        assertEquals(0L, store[DeviceKeys.SMART_LAST_RUN])
        assertEquals("smart_last_run", DeviceKeys.SMART_LAST_RUN.name)
        assertTrue(DeviceKeys.SMART_LAST_RUN in DeviceKeys.all)
        assertFalse(DeviceKeys.SMART_LAST_RUN in Keys.all)
        store[DeviceKeys.SMART_LAST_RUN] = 1_800_000_000_000L
        assertEquals(1_800_000_000_000L, store[DeviceKeys.SMART_LAST_RUN])
        store[DeviceKeys.SMART_LAST_RUN] = -5L
        assertEquals(0L, store[DeviceKeys.SMART_LAST_RUN])
        assertEquals(PrefValue(PrefValue.LONG, "7"), DeviceKeys.SMART_LAST_RUN.toPref(7L))
        assertEquals(7L, DeviceKeys.SMART_LAST_RUN.fromPref(PrefValue(PrefValue.LONG, "7")))
    }

    @Test
    fun cacheLimitsReadAsBytes() {
        assertEquals(256L * 1024 * 1024, CacheLimits.bytes("256m"))
        assertEquals(1024L * 1024 * 1024, CacheLimits.bytes("1g"))
        assertEquals(10L * 1024 * 1024 * 1024, CacheLimits.bytes("10g"))
        assertEquals(Long.MAX_VALUE, CacheLimits.bytes("unlimited"))
        assertEquals("an unknown value is the default", CacheLimits.bytes(CacheLimits.DEFAULT), CacheLimits.bytes("7q"))
        assertTrue(CacheLimits.DEFAULT in CacheLimits.ALL)
    }

    @Test
    fun theOnlinePagesChoicesStartAsTheOwnerChose() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertTrue(store[Keys.PREFER_AUDIO_VERSIONS])
        assertTrue(store[Keys.HOME_SHOW_VIDEOS])
        assertEquals("ZZ", store[Keys.CHARTS_COUNTRY])
        assertEquals("all", store[Keys.SEARCH_FILTER])
        assertEquals("prefer_audio_versions", Keys.PREFER_AUDIO_VERSIONS.name)
        assertEquals("home_show_videos", Keys.HOME_SHOW_VIDEOS.name)
        assertEquals("charts_country", Keys.CHARTS_COUNTRY.name)
        assertEquals("search_filter", Keys.SEARCH_FILTER.name)
        for (key in listOf(Keys.PREFER_AUDIO_VERSIONS, Keys.HOME_SHOW_VIDEOS, Keys.CHARTS_COUNTRY, Keys.SEARCH_FILTER)) {
            assertTrue(key.name, key in Keys.all)
        }
        store[Keys.CHARTS_COUNTRY] = "US"
        store[Keys.SEARCH_FILTER] = "albums"
        assertEquals("US", SettingsStore(prefs)[Keys.CHARTS_COUNTRY])
        assertEquals("albums", SettingsStore(prefs)[Keys.SEARCH_FILTER])
        // A country the list does not have is the default.
        store[Keys.CHARTS_COUNTRY] = "QQ"
        assertEquals("ZZ", store[Keys.CHARTS_COUNTRY])
    }

    @Test
    fun lyricsAskYouTubeMusicThenLrclibWithNoOffset() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals(listOf("youtube_music", "lrclib"), store[Keys.LYRICS_SOURCES])
        assertEquals("lyrics_sources", Keys.LYRICS_SOURCES.name)
        assertEquals(0, store[Keys.LYRICS_OFFSET_MS])
        assertEquals("lyrics_offset_ms", Keys.LYRICS_OFFSET_MS.name)
        assertTrue(Keys.LYRICS_SOURCES in Keys.all)
        assertTrue(Keys.LYRICS_OFFSET_MS in Keys.all)
        store[Keys.LYRICS_SOURCES] = listOf("lrc_red", "youtube_music")
        assertEquals(listOf("lrc_red", "youtube_music"), SettingsStore(prefs)[Keys.LYRICS_SOURCES])
        store[Keys.LYRICS_SOURCES] = emptyList()
        assertEquals("every source off is a choice, not a reset", emptyList<String>(), SettingsStore(prefs)[Keys.LYRICS_SOURCES])
        store[Keys.LYRICS_OFFSET_MS] = 9_000
        assertEquals(5_000, store[Keys.LYRICS_OFFSET_MS])
        store[Keys.LYRICS_OFFSET_MS] = -250
        assertEquals(-250, SettingsStore(prefs)[Keys.LYRICS_OFFSET_MS])
    }

    @Test
    fun lyricLinesAroundTheOneSungAreBlurredUntilTurnedOff() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals(true, store[Keys.LYRICS_BLUR])
        assertEquals("lyrics_blur", Keys.LYRICS_BLUR.name)
        assertTrue(Keys.LYRICS_BLUR in Keys.all)
        store[Keys.LYRICS_BLUR] = false
        assertEquals(false, SettingsStore(prefs)[Keys.LYRICS_BLUR])
    }

    @Test
    fun lyricsTranslationIsOffUntilAskedForAndFollowsTheAppLanguage() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals("the endpoint is unofficial: off by default", false, store[Keys.LYRICS_TRANSLATE])
        assertEquals("lyrics_translate", Keys.LYRICS_TRANSLATE.name)
        assertEquals("", store[Keys.LYRICS_TRANSLATION_LANGUAGE])
        assertEquals("lyrics_translation_language", Keys.LYRICS_TRANSLATION_LANGUAGE.name)
        assertEquals(false, store[Keys.LYRICS_ROMANIZE])
        assertEquals("lyrics_romanize", Keys.LYRICS_ROMANIZE.name)
        assertTrue(Keys.LYRICS_TRANSLATE in Keys.all)
        assertTrue(Keys.LYRICS_TRANSLATION_LANGUAGE in Keys.all)
        assertTrue(Keys.LYRICS_ROMANIZE in Keys.all)
        store[Keys.LYRICS_TRANSLATE] = true
        store[Keys.LYRICS_TRANSLATION_LANGUAGE] = "zh-TW"
        store[Keys.LYRICS_ROMANIZE] = true
        val again = SettingsStore(prefs)
        assertEquals(true, again[Keys.LYRICS_TRANSLATE])
        assertEquals("zh-TW", again[Keys.LYRICS_TRANSLATION_LANGUAGE])
        assertEquals(true, again[Keys.LYRICS_ROMANIZE])
        store[Keys.LYRICS_TRANSLATION_LANGUAGE] = "klingon"
        assertEquals("an unknown language reads as the app's", "", SettingsStore(prefs)[Keys.LYRICS_TRANSLATION_LANGUAGE])
    }

    @Test
    fun lyricsCardsAreCoverStyleWithTheLogoUntilChanged() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals(LyricsCardStyles.COVER, store[Keys.LYRICS_CARD_STYLE])
        assertEquals("lyrics_card_style", Keys.LYRICS_CARD_STYLE.name)
        assertEquals(listOf("cover", "story", "clear"), LyricsCardStyles.ALL)
        assertEquals(true, store[Keys.LYRICS_CARD_LOGO])
        assertEquals("lyrics_card_logo", Keys.LYRICS_CARD_LOGO.name)
        assertTrue(Keys.LYRICS_CARD_STYLE in Keys.all)
        assertTrue(Keys.LYRICS_CARD_LOGO in Keys.all)
        store[Keys.LYRICS_CARD_STYLE] = LyricsCardStyles.STORY
        store[Keys.LYRICS_CARD_LOGO] = false
        assertEquals(LyricsCardStyles.STORY, SettingsStore(prefs)[Keys.LYRICS_CARD_STYLE])
        assertEquals(false, SettingsStore(prefs)[Keys.LYRICS_CARD_LOGO])
    }

    @Test
    fun downloadsSaveTheirLyricsUntilTurnedOff() {
        val prefs = MemoryPrefs()
        val store = SettingsStore(prefs)
        assertEquals(true, store[Keys.LYRICS_IN_DOWNLOADS])
        assertEquals("lyrics_in_downloads", Keys.LYRICS_IN_DOWNLOADS.name)
        assertTrue(Keys.LYRICS_IN_DOWNLOADS in Keys.all)
        store[Keys.LYRICS_IN_DOWNLOADS] = false
        assertEquals(false, SettingsStore(prefs)[Keys.LYRICS_IN_DOWNLOADS])
    }
}
