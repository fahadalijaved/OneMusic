package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.library.FavouritesStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The Favourite button's side in the playback service: whenever the favourites change (from the app, the notification, a restore)
 * or another track becomes current, the session's buttons are published again so the heart shows the current song's state.
 */
class FavouritesFeature(private val favourites: FavouritesStore) : ServiceFeature {

    private val jobs = mutableListOf<Job>()

    override fun onAttach(host: ServiceHost) {
        jobs += host.scope.launch { favourites.ids.drop(1).collect { host.refreshButtons() } }
        jobs += host.scope.launch {
            host.events.collect { event -> if (event is PlaybackEvent.TrackChanged) host.refreshButtons() }
        }
        // The file is read in the background; the first publish after it has the right heart.
        jobs += host.scope.launch {
            favourites.load()
            host.refreshButtons()
        }
    }

    override fun onDetach() {
        jobs.forEach { it.cancel() }
        jobs.clear()
    }
}
