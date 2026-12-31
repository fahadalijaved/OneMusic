package com.fahadali.onemusic.ui.search

import com.fahadali.onemusic.engine.search.SearchEntry
import com.fahadali.onemusic.engine.search.SearchHistoryStore
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** The search page's recent searches: the app's search history file ([of]); tests make theirs on a file of their own. */
interface SearchRecents {
    /** Newest first; empty until read ([load]). */
    val entries: StateFlow<List<SearchEntry>>

    /** Whether new searches are kept (Settings > Storage and data). */
    val enabled: Flow<Boolean>

    suspend fun load()

    suspend fun record(entry: SearchEntry)

    suspend fun recordQuery(text: String)

    suspend fun remove(entry: SearchEntry)

    suspend fun clear()

    companion object {
        fun of(store: SearchHistoryStore, settings: SettingsStore): SearchRecents = object : SearchRecents {
            override val entries: StateFlow<List<SearchEntry>> = store.entries
            override val enabled: Flow<Boolean> = settings.flow(Keys.SEARCH_HISTORY_ENABLED)
            override suspend fun load() {
                store.load()
            }

            override suspend fun record(entry: SearchEntry) {
                store.record(entry)
            }

            override suspend fun recordQuery(text: String) {
                store.recordQuery(text)
            }

            override suspend fun remove(entry: SearchEntry) = store.remove(entry.kind, entry.key)
            override suspend fun clear() = store.clear()
        }
    }
}
