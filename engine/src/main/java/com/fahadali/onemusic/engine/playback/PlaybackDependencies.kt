package com.fahadali.onemusic.engine.playback

import android.app.PendingIntent
import android.content.Context
import androidx.annotation.DrawableRes
import com.fahadali.onemusic.engine.download.DownloadedFiles
import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.party.PartySession
import com.fahadali.onemusic.engine.playback.cache.AudioCache
import com.fahadali.onemusic.engine.playback.queue.BoundedContextPersistence
import com.fahadali.onemusic.engine.playback.queue.LastPlayed
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.stream.StreamSource
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.ListeningStore
import com.fahadali.onemusic.engine.stats.TrackEnricher
import com.fahadali.onemusic.engine.youtube.LikeSync

/**
 * What the playback service takes from the app: the process's stores and the few things only the app knows (where a tap on the
 * notification leads, the icons its buttons draw). The Application implements [Provider]; the service asks it in onCreate, so a
 * service started by a headset button in a fresh process finds the same objects the screens use.
 */
class PlaybackDependencies(
    val settings: SettingsStore,
    val runtime: RuntimeState,
    val sleepTimer: SleepTimer,
    val icons: NotificationIcons,
    /**
     * Where a tap on the notification, the lock screen's controls or the Now Bar leads: the app with its player open. One UI only
     * shows a session in the Now Bar when it has somewhere to go, so this is never left out.
     */
    val sessionActivity: (Context) -> PendingIntent,
    /**
     * Songs to offer when a headset or the system asks to resume and nothing was played before (the songs on the phone), read off
     * the main thread. At most the first [com.fahadali.onemusic.engine.playback.queue.BoundedQueuePlanner.MAX_PHYSICAL_CONTEXT] are used.
     */
    val resumptionFallback: suspend () -> List<Song> = { emptyList() },
    /** The favourites, for the Favourite button; none, no button. */
    val favourites: FavouritesStore? = null,
    /** Listening history; none, nothing is recorded. */
    val listening: ListeningStore? = null,
    /** The song cache YouTube Music tracks are read through; none, nothing is cached. */
    val audioCache: AudioCache? = null,
    /** Where `onemusic-src://` addresses get their streams; none, only files on the phone play. */
    val streamSources: List<StreamSource> = emptyList(),
    /** How much louder than the common loudness YouTube Music says a song is, in dB, once its stream has been found. */
    val loudnessDb: (songId: String) -> Double? = { null },
    /** Readies the YouTube Music side (a service started in a fresh process, before any screen did). Called once, cheaply. */
    val startOnline: () -> Unit = {},
    /** The heart on a YouTube Music track, on the account too; none, the heart is OneMusic's own. */
    val likeSync: LikeSync? = null,
    /** Fills in what listening history keeps of a track. */
    val trackEnricher: TrackEnricher? = null,
    /** The downloads: a downloaded YouTube Music song plays from its file. */
    val downloads: DownloadedFiles? = null,
    /** Where lyrics come from: the next song's are looked up while this one plays. None, no lookups ahead. */
    val lyrics: LyricsRepository? = null,
    /** The songs a spoken request ("play …") means, best first; asked off the main thread. */
    val spokenSongs: suspend (SpokenRequest) -> List<Song> = { emptyList() },
    /** What a car's screen may browse; none, nothing but the song playing. */
    val carLibrary: CarLibrary? = null,
    /** Listening together with other phones; none, the phone plays for itself. */
    val party: PartySession? = null,
    /** Playing on a TV or speaker on the same Wi-Fi; none, everything sounds here. */
    val cast: CastSession? = null,
    /** The app's own parts that follow playback (the home-screen widgets), made fresh for each service and attached after its own. */
    val appFeatures: () -> List<ServiceFeature> = { emptyList() },
) {
    /** Whether YouTube Music tracks can play: AutoPlay, the song cache's read-ahead and the account's history come with it. */
    val online: Boolean get() = streamSources.isNotEmpty()

    /** Implemented by the Application. */
    interface Provider {
        val playbackDependencies: PlaybackDependencies
    }
}

/** The drawables the playback notification uses: the status-bar glyph and its own buttons, from the app's icon set. */
class NotificationIcons(
    @param:DrawableRes val small: Int,
    @param:DrawableRes val shuffleOn: Int,
    @param:DrawableRes val shuffleOff: Int,
    @param:DrawableRes val repeatOff: Int,
    @param:DrawableRes val repeatAll: Int,
    @param:DrawableRes val repeatOne: Int,
    /** The Favourite button's hearts; 0 uses Media3's own. */
    @param:DrawableRes val favouriteOn: Int = 0,
    @param:DrawableRes val favouriteOff: Int = 0,
)

/**
 * The process-wide queue stores, readied once per process by whichever starts first (the app or the playback service): the two
 * prefs files the queue is saved to, and the shuffle switch with its only writer.
 */
object PlaybackSetup {

    @Volatile private var ready = false

    fun init(context: Context, settings: SettingsStore) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            val app = context.applicationContext
            LastPlayed.init(app)
            BoundedContextPersistence.init(app)
            QueueShuffle.setEnabled(settings[Keys.SHUFFLE_ENABLED])
            QueueShuffle.persistShuffle = { enabled -> settings[Keys.SHUFFLE_ENABLED] = enabled }
            ready = true
        }
    }
}
