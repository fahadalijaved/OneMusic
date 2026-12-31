package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.LocalLibrary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onStart

/** Where the library pages' songs, albums, artists and folders come from: the phone's library ([of]), or a fixed one in tests. */
interface LibrarySource {
    /** The library as it is read and followed. Collecting it starts the reading. */
    val state: Flow<LibraryState>

    /** The library once it has been read (never [LibraryState.Loading]); read again first if the permission was given since. */
    suspend fun current(): LibraryState

    /** Reads the phone's music again (the permission has just been given). */
    fun refresh()

    companion object {
        fun of(library: LocalLibrary): LibrarySource = object : LibrarySource {
            override val state: Flow<LibraryState> = library.state.onStart { library.start() }
            override suspend fun current(): LibraryState = library.current()
            override fun refresh() = library.refresh()
        }
    }
}
