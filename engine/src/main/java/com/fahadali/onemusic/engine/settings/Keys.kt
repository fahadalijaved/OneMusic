package com.fahadali.onemusic.engine.settings

import com.fahadali.onemusic.engine.direct.BitPerfectMode
import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.ArtistSort
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.FolderSort
import com.fahadali.onemusic.engine.library.GenreSort
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.library.sortWords
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters
import com.fahadali.onemusic.engine.lyrics.translate.TRANSLATION_LANGUAGES
import com.fahadali.onemusic.engine.playback.stream.StreamQuality
import com.fahadali.onemusic.engine.sound.SoundPreset
import com.fahadali.onemusic.engine.sound.SoundSettings
import com.fahadali.onemusic.engine.youtube.explore.ChartCountries

/**
 * Every setting OneMusic stores, with its default. A default is written here and nowhere else. Names are never reused for another
 * type: a stored value of the wrong type reads as the default.
 *
 * These are the user's choices: they go into Android's backup and move to a new phone. What describes this one phone (the first
 * run, what Android was asked) is in [DeviceKeys] instead.
 */
object Keys {

    /** Light, dark, or as the phone is set ([ThemeModes]). */
    val THEME_MODE = ChoiceKey("theme_mode", ThemeModes.SYSTEM, ThemeModes.ALL)

    /**
     * The main screen's tabs in the user's order (Manage tabs), as tab ids. Empty: the app's default order. A tab the list does not
     * name is new to this install and takes its default place and visibility.
     */
    val TAB_ORDER = StringListKey("tabs_order", emptyList())

    /** Ids of the tabs the user turned off in Manage tabs. */
    val HIDDEN_TABS = StringListKey("tabs_hidden", emptyList())

    /** Playback speed, 0.5x to 2x (Settings > Play speed). */
    val PLAY_SPEED = FloatKey("play_speed", 1f, 0.5f..2f)

    /** Seconds one song fades into the next; 0 is off (Settings > Crossfade between tracks). */
    val CROSSFADE_SECONDS = IntKey("crossfade_seconds", 0, 0..12)

    /** Choose the overlap from the sound of each transition, leaving the manual setting intact. */
    val AUTO_MIX = BooleanKey("auto_mix", false)

    /** Skip silent stretches, between songs and within them. */
    val SKIP_SILENCE = BooleanKey("skip_silence", false)

    /** The music goes quiet before it pauses, and comes back gently. */
    val PAUSE_FADE = BooleanKey("pause_fade", false)

    /** How long that takes, in milliseconds ([PauseFade.LENGTHS][com.fahadali.onemusic.engine.playback.PauseFade.LENGTHS]). */
    val PAUSE_FADE_MS = IntKey("pause_fade_ms", 400, 400..2000)

    /** Whether, and which way, lossless songs go to a DAC past Android's mixer ([BitPerfectMode]). */
    val DIRECT_OUTPUT = ChoiceKey("direct_output", BitPerfectMode.OFF.word, BitPerfectMode.entries.map { it.word })

    /** A song the DAC cannot take goes to it in the nearest format it can. */
    val DIRECT_CONVERT = BooleanKey("direct_convert", false)

    /** Also on a DAC whose volume the phone cannot set. */
    val DIRECT_FIXED_VOLUME = BooleanKey("direct_fixed_volume", false)

    /** A car or headset that presses play by itself as it connects starts the music. */
    val BLUETOOTH_STARTS_MUSIC = BooleanKey("bluetooth_starts_music", true)

    /** Playback controls on the lock screen. */
    val LOCK_SCREEN_CONTROLS = BooleanKey("lock_screen_controls", true)

    /** What tapping a song in a list plays ([QueueOnTap]). */
    val QUEUE_ON_TAP = ChoiceKey("queue_on_tap", QueueOnTap.PLAY_ALL, QueueOnTap.ALL)

    /** A song already in the queue is not added a second time. */
    val NO_DUPLICATES_IN_QUEUE = BooleanKey("queue_no_duplicates", true)

    /**
     * Whether the queue is held in shuffled order. Written only by the playback service (shuffle is an edit to the queue, see
     * QueueShuffle), read when the service starts.
     */
    val SHUFFLE_ENABLED = BooleanKey("shuffle_enabled", false)

    /**
     * Repeat: Media3's Player.REPEAT_MODE_OFF (0), REPEAT_MODE_ONE (1) or REPEAT_MODE_ALL (2). Written by the playback service
     * whenever the player's mode changes, whoever changed it (the app, the notification, a headset, a car).
     */
    val REPEAT_MODE = IntKey("repeat_mode", 0, 0..2)

    /** A queue row swiped to the user's queue goes to the front of it (play next) instead of the end. */
    val SWIPE_TO_PLAY_NEXT = BooleanKey("swipe_to_play_next", false)

    /** The queue page shows the tracks already played above the current one. */
    val SHOW_QUEUE_HISTORY = BooleanKey("show_queue_history", false)

    /** The sleep timer fades the music out over its last half minute instead of stopping it at once. */
    val SLEEP_TIMER_FADE_OUT = BooleanKey("sleep_timer_fade_out", true)

    /** Swiping the app away from Recents stops playback. */
    val STOP_ON_TASK_REMOVED = BooleanKey("stop_on_task_removed", true)

    /** Clips under 30 seconds, sounds and recordings stay out of the library (Settings > Storage and data > Hide short audio). */
    val FILTER_SHORT_AUDIO = BooleanKey("filter_short_audio", true)

    /** Folders whose songs (and those of every folder below them) the library leaves out, as full paths. */
    val HIDDEN_FOLDERS = StringListKey("hidden_folders", emptyList())

    // The library tabs' sorts. Each sort has its natural direction (newest, longest, most first); Descending turns it round.

    val TRACKS_SORT = ChoiceKey("tracks_sort", TrackSort.NAME.word, sortWords<TrackSort>())
    val TRACKS_DESCENDING = BooleanKey("tracks_descending", false)
    val ALBUMS_SORT = ChoiceKey("albums_sort", AlbumSort.NAME.word, sortWords<AlbumSort>())
    val ALBUMS_DESCENDING = BooleanKey("albums_descending", false)

    /** The Albums tab shows a grid of covers (else a list). */
    val ALBUMS_AS_GRID = BooleanKey("albums_as_grid", true)
    val ARTISTS_SORT = ChoiceKey("artists_sort", ArtistSort.NAME.word, sortWords<ArtistSort>())
    val ARTISTS_DESCENDING = BooleanKey("artists_descending", false)

    /** The Artists tab shows a grid of pictures (else a list). */
    val ARTISTS_AS_GRID = BooleanKey("artists_as_grid", false)

    /** The albums on an artist's page: the newest first, or by name. */
    val ARTIST_ALBUMS_SORT = ChoiceKey("artist_albums_sort", AlbumSort.YEAR.word, listOf(AlbumSort.YEAR.word, AlbumSort.NAME.word))
    val FOLDERS_SORT = ChoiceKey("folders_sort", FolderSort.NAME.word, sortWords<FolderSort>())
    val FOLDERS_DESCENDING = BooleanKey("folders_descending", false)

    /** The Folders tab as a tree: the outermost folders, each opening on those inside it. */
    val FOLDERS_AS_TREE = BooleanKey("folders_as_tree", false)
    val GENRES_SORT = ChoiceKey("genres_sort", GenreSort.NAME.word, sortWords<GenreSort>())
    val GENRES_DESCENDING = BooleanKey("genres_descending", false)
    val COMPOSERS_SORT = ChoiceKey("composers_sort", GenreSort.NAME.word, sortWords<GenreSort>())
    val COMPOSERS_DESCENDING = BooleanKey("composers_descending", false)
    val FAVOURITES_SORT = ChoiceKey("favourites_sort", FavouriteSort.DATE_ADDED.word, sortWords<FavouriteSort>())

    /** Which favourites the Favourites tab shows ([FavouriteFilters]). */
    val FAVOURITES_FILTER = ChoiceKey("favourites_filter", FavouriteFilters.ALL, FavouriteFilters.ALL_CHOICES)
    val PLAYLISTS_SORT = ChoiceKey("playlists_sort", PlaylistSort.MODIFIED.word, sortWords<PlaylistSort>())

    /** A song already in a playlist is not added to it a second time. */
    val NO_DUPLICATES_IN_PLAYLIST = BooleanKey("playlist_no_duplicates", true)

    /** Listening history is not recorded (Settings > Storage and data > Pause listening history). */
    val HISTORY_PAUSED = BooleanKey("history_paused", false)

    /** Last.fm and ListenBrainz get a song's first artist alone ("A" for "A, B"), which is how some listeners file their music. */
    val SCROBBLE_MAIN_ARTIST = BooleanKey("scrobble_main_artist", false)

    /** Searches and the results tapped are remembered for the search page's Recent searches. Apart from [HISTORY_PAUSED]. */
    val SEARCH_HISTORY_ENABLED = BooleanKey("search_history_enabled", true)

    /**
     * The signed-in YouTube Music account has Premium, so its higher-quality streams may be asked for (Settings > Accounts > YouTube
     * Music). Asked, not detected: nothing YouTube answers confirms Premium. The account itself is never stored here.
     */
    val PREMIUM_AUDIO = BooleanKey("premium_audio", false)

    /** Songs played from YouTube Music are added to the signed-in account's history there (Settings > Accounts > YouTube Music). */
    val SEND_PLAYS_TO_ACCOUNT = BooleanKey("send_plays_to_account", true)

    /** Streaming quality on Wi-Fi and other unmetered connections ([StreamQuality]: low, normal, high). */
    val STREAM_QUALITY_WIFI = ChoiceKey("stream_quality_wifi", StreamQuality.HIGH, StreamQuality.ALL)

    /** Streaming quality on mobile data and metered connections ([StreamQuality]). */
    val STREAM_QUALITY_MOBILE = ChoiceKey("stream_quality_mobile", StreamQuality.HIGH, StreamQuality.ALL)

    /** The next song is loaded ahead into the song cache on mobile data too (on Wi-Fi it always is). */
    val PREFETCH_ON_MOBILE = BooleanKey("prefetch_on_mobile", true)

    /** How big the song cache may grow ([CacheLimits]); the oldest songs leave it first. */
    val AUDIO_CACHE_LIMIT = ChoiceKey("audio_cache_limit", CacheLimits.DEFAULT, CacheLimits.ALL)

    /** The quality downloads are kept at ([DownloadQualities]): AAC at about 128 kbps (Normal), or Opus at about 160 kbps (High). */
    val DOWNLOAD_QUALITY = ChoiceKey("download_quality", DownloadQualities.NORMAL, DownloadQualities.ALL)

    /** Downloads wait for Wi-Fi (an unmetered network) unless one is started with "Download now". */
    val DOWNLOAD_WIFI_ONLY = BooleanKey("download_wifi_only", true)

    /** Where new downloads go ([DownloadLocations]): Music/OneMusic, where other apps see them, or the app's own folder. */
    val DOWNLOAD_LOCATION = ChoiceKey("download_location", DownloadLocations.MUSIC, DownloadLocations.ALL)

    /** The Downloads page's order of finished downloads ([DownloadSorts]): newest first, by name, or biggest first. */
    val DOWNLOADS_SORT = ChoiceKey("downloads_sort", DownloadSorts.DATE, DownloadSorts.ALL)

    /**
     * Smart downloads: on Wi-Fi while charging, the songs the listener plays most ([SMART_DOWNLOADS_SOURCES]) are kept downloaded
     * within [SMART_DOWNLOADS_LIMIT]. Off by default: it uses storage.
     */
    val SMART_DOWNLOADS = BooleanKey("smart_downloads", false)

    /** New release alerts: twice a day the pages of followed artists are looked at. Off by default: it asks YouTube in the background. */
    val RELEASE_ALERTS = BooleanKey("release_alerts", false)

    /** The daily brief: a card outside the app in the morning and in the evening. Off by default: it asks YouTube in the background. */
    val DAILY_BRIEF = BooleanKey("daily_brief", false)

    /** Whether the app looks for its own newer versions, once a day. */
    val UPDATE_CHECK = BooleanKey("update_check", true)

    /** Whether a newer version's file is fetched by itself on a network without a limit. It is never installed by itself. */
    val UPDATE_ON_WIFI = BooleanKey("update_on_wifi", true)

    /** The most Smart downloads may keep ([SmartLimits]). */
    val SMART_DOWNLOADS_LIMIT = ChoiceKey("smart_downloads_limit", SmartLimits.DEFAULT, SmartLimits.ALL)

    /** What Smart downloads keeps downloaded ([SmartSources]): Favourites, On repeat, and new songs of downloaded playlists. */
    val SMART_DOWNLOADS_SOURCES = StringListKey("smart_downloads_sources", SmartSources.ALL)

    /** When the queue ends on a YouTube Music song, similar songs keep playing (Settings > Playback > Autoplay). */
    val AUTOPLAY = BooleanKey("autoplay", true)

    /**
     * A YouTube Music video put in the queue from a shelf or a search plays as its song (audio) version where YouTube pairs one
     * (Settings > Playback > Play songs instead of music videos). Signed in only: the pairs need the account.
     */
    val PREFER_AUDIO_VERSIONS = BooleanKey("prefer_audio_versions", true)

    /** The YouTube Music tab shows music video shelves and cards (its menu's Suggest music videos). */
    val HOME_SHOW_VIDEOS = BooleanKey("home_show_videos", true)

    /** What is pinned to the top of the YouTube Music tab ([com.fahadali.onemusic.engine.library.Pins]). */
    val PINS = StringListKey("pins", emptyList())

    /** The country the Charts page shows ([ChartCountries] codes; Global by default). */
    val CHARTS_COUNTRY = ChoiceKey("charts_country", ChartCountries.GLOBAL, ChartCountries.ALL)

    /** The search page's filter tab, as last chosen ([SearchFilters]). */
    val SEARCH_FILTER = ChoiceKey("search_filter", SearchFilters.ALL, SearchFilters.ALL_CHOICES)

    /** The floating mini player takes the playing song's colour (Settings > Bottom bar matches the song); off, it is neutral glass. */
    val BAR_MATCHES_SONG = BooleanKey("bar_matches_song", true)
    val MINI_NOW_BAR = BooleanKey("mini_now_bar", false)

    /** A fine light runs round the mini player's edge: once for a new song, and while one is loading. */
    val MINI_LIGHT = BooleanKey("mini_light", false)

    /** A new song's cover opens up over the last one in a soft light of its own colours. */
    val SONG_LIGHT = BooleanKey("song_light", false)

    /** The cover's colours drift slowly behind Now Playing (Settings > Moving background); off, its frost holds still. */
    val MOVING_BACKGROUND = BooleanKey("moving_background", true)

    val PLAYER_ROUNDED = BooleanKey("player_rounded", false)
    val PLAYER_LARGE_COVER = BooleanKey("player_large_cover", false)

    /** The cover fills its side of Now Playing from edge to edge and melts into the frost; never together with [PLAYER_LARGE_COVER]. */
    val PLAYER_FULL_COVER = BooleanKey("player_full_cover", false)
    val PLAYER_ORDER = StringListKey("player_order", emptyList())
    val PLAYER_TITLE = BooleanKey("player_title", true)
    val PLAYER_INFO = BooleanKey("player_info", true)
    val PLAYER_SHORTCUTS = StringListKey("player_shortcuts", listOf("queue", "lyrics", "favourite", "output", "add"))
    val PLAYER_MENU_HIDDEN = StringListKey("player_menu_hidden", listOf("related", "details", "settings"))
    val PLAYER_ACTIONS = BooleanKey("player_actions", true)
    val PLAYER_PROGRESS = BooleanKey("player_progress", true)
    val PLAYER_PLAYBACK = BooleanKey("player_playback", true)
    val PLAYER_VOLUME = BooleanKey("player_volume", true)
    val PLAYER_FORMAT = BooleanKey("player_format", true)
    val PLAYER_STREAM = BooleanKey("player_stream", true)
    val PLAYER_FAVOURITE = BooleanKey("player_favourite", true)
    val PLAYER_MODES = BooleanKey("player_modes", true)
    val PLAYER_VIDEO = BooleanKey("player_video", true)
    val PLAYER_GESTURES = BooleanKey("player_gestures", true)

    val playerSwitches = listOf(PLAYER_FORMAT, PLAYER_STREAM, PLAYER_MODES, PLAYER_VIDEO, MOVING_BACKGROUND, PLAYER_GESTURES)
    val playerOptions = listOf(PLAYER_ROUNDED, PLAYER_LARGE_COVER, PLAYER_FULL_COVER, PLAYER_TITLE, PLAYER_INFO, PLAYER_FAVOURITE, PLAYER_ACTIONS, PLAYER_PROGRESS, PLAYER_PLAYBACK, PLAYER_VOLUME) + playerSwitches

    /** Search is a round button beside the mini player (on a narrow screen in place of its queue button), and not at the top. */
    val SEARCH_AT_BOTTOM = BooleanKey("search_at_bottom", false)

    /**
     * The lyrics sources asked, in the order they are preferred ([LyricsSource] words; Settings > Lyrics > Sources). A source not in
     * the list is off. A file's own lyrics are always read first and are not in it.
     */
    val LYRICS_SOURCES = StringListKey("lyrics_sources", LyricsSource.DEFAULT_WORDS)

    /** How far every song's lyrics are moved (ms; a positive offset shows each line later). A song's own offset adds to it. */
    val LYRICS_OFFSET_MS = IntKey("lyrics_offset_ms", 0, -5_000..5_000)

    /** The lyric lines around the one being sung are blurred, more the further they are (Settings > Lyrics; Android 12 and later). */
    val LYRICS_BLUR = BooleanKey("lyrics_blur", true)

    /** The words being sung glow in the cover's colour (Android 12 and later). */
    val LYRICS_GLOW = BooleanKey("lyrics_glow", false)
    val LYRICS_FLEX = BooleanKey("lyrics_flex", false)
    val LYRICS_SIZE = ChoiceKey("lyrics_size", LyricsSizes.MEDIUM, LyricsSizes.ALL)
    val LYRICS_CURRENT_WORD_ONLY = BooleanKey("lyrics_current_word_only", false)

    /**
     * The words being sung show live outside the app, on the lock screen, in One UI's Now Bar and in the status bar: "controls", where the
     * song's name stands on the system's media controls; "card", on a card of their own (Android 16 and later); "off"; "" while nobody
     * has chosen (on One UI the card, or the controls where it isn't allowed; off elsewhere).
     */
    val LYRICS_LIVE = ChoiceKey("lyrics_live", "", listOf("", "off", "controls", "card"))

    /** A song downloaded gets its lyrics written into its file, when a source has them (Settings > Lyrics > Save lyrics with downloads). */
    val LYRICS_IN_DOWNLOADS = BooleanKey("lyrics_in_downloads", true)

    /**
     * Lyrics show a translation under each line (Settings > Lyrics > Translation; Now Playing's More > Translate lyrics). Off by
     * default: the lines are sent to Google Translate's public endpoint, which is unofficial.
     */
    val LYRICS_TRANSLATE = BooleanKey("lyrics_translate", false)

    /** The language lyrics are translated into, as a [TRANSLATION_LANGUAGES] code; "" is the app's own. */
    val LYRICS_TRANSLATION_LANGUAGE = ChoiceKey(
        "lyrics_translation_language",
        "",
        listOf("") + TRANSLATION_LANGUAGES.map { it.code },
    )

    /** The letters Hindi and Punjabi lyrics are shown in ([HindiLetters]): their own, Urdu's or Latin ones. */
    val LYRICS_HINDI = ChoiceKey("lyrics_hindi", HindiLetters.Letters.AS_THEY_ARE.word, HindiLetters.Letters.entries.map { it.word })

    /** Lyrics in another script show how they are pronounced, in Latin letters, under each line (also through Google Translate). */
    val LYRICS_ROMANIZE = BooleanKey("lyrics_romanize", false)

    /** The look a lyrics card is shared in ([LyricsCardStyles]), as last picked in the share sheet. */
    val LYRICS_CARD_STYLE = ChoiceKey("lyrics_card_style", LyricsCardStyles.COVER, LyricsCardStyles.ALL)

    /** A shared lyrics card carries the OneMusic name (the share sheet's switch). */
    val LYRICS_CARD_LOGO = BooleanKey("lyrics_card_logo", true)

    /** Sound: the equalizer, bass, treble and width are on. */
    val SOUND_ON = BooleanKey("sound_on", false)

    /** The equalizer's curve ([com.fahadali.onemusic.engine.sound.SoundPreset]), and the listener's own for "custom". */
    val SOUND_PRESET = ChoiceKey("sound_preset", SoundPreset.FLAT.word, SoundPreset.WORDS)
    val SOUND_BANDS = StringListKey("sound_bands", emptyList(), repeats = true)
    val SOUND_BASS = IntKey("sound_bass", 0, 0..SoundSettings.STEPS)
    val SOUND_TREBLE = IntKey("sound_treble", 0, 0..SoundSettings.STEPS)
    val SOUND_WIDTH = IntKey("sound_width", 0, 0..SoundSettings.STEPS)

    /** Pages of songs shown in an order other than their own, the last set first: "page|sort" or "page|sort|reversed". */
    val PAGE_SORTS = StringListKey("page_sorts", emptyList())

    /** The player shows a song's whole length at the end of its bar, not the time left (a tap on it changes that). */
    val TIME_WHOLE_LENGTH = BooleanKey("time_whole_length", true)

    /** Every song about as loud as the next. */
    val EVEN_VOLUME = BooleanKey("even_volume", false)

    /** Higher or lower, in semitones, at the same speed. */
    val PITCH = IntKey("pitch", 0, -6..6)

    /** Listening together: the name the others see, and the server the phones meet on, as it was typed. */
    val PARTY_NAME = TextKey("party_name", 24)
    val PARTY_SERVER = TextKey("party_server", 200)

    /** All keys, for checks over the whole set. */
    val all: List<Key<*>> = listOf(
        THEME_MODE, TAB_ORDER, HIDDEN_TABS,
        PLAY_SPEED, CROSSFADE_SECONDS, AUTO_MIX, SKIP_SILENCE, PAUSE_FADE, PAUSE_FADE_MS, DIRECT_OUTPUT, DIRECT_CONVERT, DIRECT_FIXED_VOLUME, BLUETOOTH_STARTS_MUSIC, LOCK_SCREEN_CONTROLS, QUEUE_ON_TAP, NO_DUPLICATES_IN_QUEUE,
        SHUFFLE_ENABLED, REPEAT_MODE, SWIPE_TO_PLAY_NEXT, SHOW_QUEUE_HISTORY, SLEEP_TIMER_FADE_OUT, STOP_ON_TASK_REMOVED,
        FILTER_SHORT_AUDIO, HIDDEN_FOLDERS,
        TRACKS_SORT, TRACKS_DESCENDING, ALBUMS_SORT, ALBUMS_DESCENDING, ALBUMS_AS_GRID, ARTISTS_SORT, ARTISTS_DESCENDING,
        ARTISTS_AS_GRID, ARTIST_ALBUMS_SORT, FOLDERS_SORT, FOLDERS_DESCENDING, FOLDERS_AS_TREE, GENRES_SORT, GENRES_DESCENDING, COMPOSERS_SORT, COMPOSERS_DESCENDING, FAVOURITES_SORT, FAVOURITES_FILTER, PLAYLISTS_SORT,
        NO_DUPLICATES_IN_PLAYLIST, HISTORY_PAUSED, SCROBBLE_MAIN_ARTIST, SEARCH_HISTORY_ENABLED,
        PREMIUM_AUDIO, SEND_PLAYS_TO_ACCOUNT,
        STREAM_QUALITY_WIFI, STREAM_QUALITY_MOBILE, PREFETCH_ON_MOBILE, AUDIO_CACHE_LIMIT, AUTOPLAY,
        PREFER_AUDIO_VERSIONS, HOME_SHOW_VIDEOS, PINS, CHARTS_COUNTRY, SEARCH_FILTER,
        DOWNLOAD_QUALITY, DOWNLOAD_WIFI_ONLY, DOWNLOAD_LOCATION, DOWNLOADS_SORT,
        SMART_DOWNLOADS, SMART_DOWNLOADS_LIMIT, SMART_DOWNLOADS_SOURCES, RELEASE_ALERTS, DAILY_BRIEF, UPDATE_CHECK, UPDATE_ON_WIFI,
        BAR_MATCHES_SONG, MINI_NOW_BAR, MINI_LIGHT, SONG_LIGHT, PLAYER_ORDER, PLAYER_SHORTCUTS, PLAYER_MENU_HIDDEN, *playerOptions.toTypedArray(), SEARCH_AT_BOTTOM,
        LYRICS_SOURCES, LYRICS_OFFSET_MS, LYRICS_BLUR, LYRICS_GLOW, LYRICS_FLEX, LYRICS_CURRENT_WORD_ONLY, LYRICS_LIVE, LYRICS_IN_DOWNLOADS,
        LYRICS_TRANSLATE, LYRICS_TRANSLATION_LANGUAGE, LYRICS_HINDI, LYRICS_ROMANIZE, LYRICS_CARD_STYLE, LYRICS_CARD_LOGO,
        SOUND_ON, SOUND_PRESET, SOUND_BANDS, SOUND_BASS, SOUND_TREBLE, SOUND_WIDTH, EVEN_VOLUME, PITCH, TIME_WHOLE_LENGTH, PAGE_SORTS,
        PARTY_NAME, PARTY_SERVER,
    )
}

/** The values of [Keys.LYRICS_CARD_STYLE]. */
object LyricsCardStyles {
    /** The verse on the song's blurred cover, the card as tall as its lines. */
    const val COVER = "cover"

    /** 1080 x 1920 for a story: the verse in a frosted panel in the middle. */
    const val STORY = "story"

    /** The verse alone on a transparent picture, to lay over something else. */
    const val CLEAR = "clear"

    val ALL = listOf(COVER, STORY, CLEAR)
}

/** The values of [Keys.QUEUE_ON_TAP]. */
object QueueOnTap {
    /** The whole list plays, from the song tapped. */
    const val PLAY_ALL = "play_all"

    /** Only the song tapped plays. */
    const val PLAY_ONE = "play_one"

    /** The song tapped is added to the end of the queue. */
    const val ADD_TO_QUEUE = "add_to_queue"

    val ALL = listOf(PLAY_ALL, PLAY_ONE, ADD_TO_QUEUE)
}

/** The values of [Keys.FAVOURITES_FILTER]. */
object FavouriteFilters {
    const val ALL = "all"

    /** Songs on this phone only. */
    const val PHONE = "phone"

    /** YouTube Music likes only (offered once YouTube Music is signed in to). */
    const val YOUTUBE = "youtube"

    val ALL_CHOICES = listOf(ALL, PHONE, YOUTUBE)
}

/** The values of [Keys.SEARCH_FILTER]: the search page's filter tabs. */
object SearchFilters {
    const val ALL = "all"
    const val PHONE = "phone"
    const val SONGS = "songs"
    const val VIDEOS = "videos"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val PLAYLISTS = "playlists"
    const val FOLDERS = "folders"

    /** The signed-in account's library (offered signed in only). */
    const val LIBRARY = "library"

    val ALL_CHOICES = listOf(ALL, PHONE, SONGS, VIDEOS, ALBUMS, ARTISTS, PLAYLISTS, FOLDERS, LIBRARY)
}

/** The values of [Keys.DOWNLOAD_QUALITY]. */
object DownloadQualities {
    const val NORMAL = "normal"
    const val HIGH = "high"
    val ALL = listOf(NORMAL, HIGH)
}

/** The values of [Keys.DOWNLOADS_SORT]. */
object DownloadSorts {
    /** Newest download first. */
    const val DATE = "date"
    const val NAME = "name"

    /** Biggest first. */
    const val SIZE = "size"
    val ALL = listOf(DATE, NAME, SIZE)
}

/** The values of [Keys.DOWNLOAD_LOCATION]. */
object DownloadLocations {
    /** Music/OneMusic, through the media store: other music apps and the file manager see the files. */
    const val MUSIC = "music"

    /** The app's own folder: no other app sees the files, and uninstalling removes them. */
    const val APP = "app"
    val ALL = listOf(MUSIC, APP)
}

/** The values of [Keys.SMART_DOWNLOADS_SOURCES]. */
object SmartSources {
    /** The Favourites tab's YouTube Music songs. */
    const val FAVORITES = "favorites"

    /** The 50 songs played most in the last 30 days. */
    const val ON_REPEAT = "on_repeat"

    /** New songs of the playlists (and Favourites) downloaded whole. */
    const val FOLLOWED = "followed"

    val ALL = listOf(FAVORITES, ON_REPEAT, FOLLOWED)
}

/** The values of [Keys.SMART_DOWNLOADS_LIMIT] and the sizes they stand for. */
object SmartLimits {
    const val DEFAULT = "2g"
    val ALL = listOf("500m", "1g", "2g", "5g", "10g")

    private const val MB = 1024L * 1024

    /** The size [value] allows, in bytes; a value not in [ALL] reads as [DEFAULT]. */
    fun bytes(value: String): Long = when (value) {
        "500m" -> 500 * MB
        "1g" -> 1024 * MB
        "5g" -> 5 * 1024 * MB
        "10g" -> 10 * 1024 * MB
        else -> 2048 * MB
    }
}

/** The values of [Keys.AUDIO_CACHE_LIMIT] and the sizes they stand for. */
object CacheLimits {
    const val DEFAULT = "1g"
    val ALL = listOf("256m", "512m", "1g", "2g", "5g", "10g", "unlimited")

    private const val MB = 1024L * 1024

    /** The size [value] allows, in bytes ([Long.MAX_VALUE]: unlimited); a value not in [ALL] reads as [DEFAULT]. */
    fun bytes(value: String): Long = when (value) {
        "256m" -> 256 * MB
        "512m" -> 512 * MB
        "2g" -> 2048 * MB
        "5g" -> 5 * 1024 * MB
        "10g" -> 10 * 1024 * MB
        "unlimited" -> Long.MAX_VALUE
        else -> 1024 * MB
    }
}

/** The values of [Keys.THEME_MODE]. */
object ThemeModes {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"
    val ALL = listOf(SYSTEM, LIGHT, DARK)
}
