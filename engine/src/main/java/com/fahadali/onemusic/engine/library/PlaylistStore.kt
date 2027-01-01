package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID
import kotlin.random.Random

/** One song in a playlist. [entryId] tells two copies of one song apart and keeps a reorder stable. */
@Serializable
data class PlaylistEntry(
    @SerialName("e") val entryId: String,
    val added: Long,
    val song: StoredSong,
)

/** One of the user's playlists; [entries] in the playlist's own order. */
@Serializable
data class Playlist(
    val id: String,
    val title: String,
    val created: Long,
    val modified: Long,
    val entries: List<PlaylistEntry> = emptyList(),
    /** What a playlist that fills itself takes; its [entries] are what that came to last ([PlaylistStore.fill]). Null: the listener's own hand. */
    val rules: SmartRules? = null,
    /** The page of YouTube Music it was saved from (its browse id); null for one made here. Its songs are the listener's from then on. */
    val source: String? = null,
    /** The picture that page had, which stays the playlist's own; null: its songs' covers stand for it. */
    val cover: String? = null,
    /** Spotify playlist selected for manual, add-only updates. No account or tracking parameters. */
    val spotifyId: String? = null,
)

/** The playlists file: the playlists in the user's custom order. */
@Serializable
data class PlaylistsFile(val playlists: List<Playlist> = emptyList())

/** What adding songs to a playlist did, for the snackbar ("Added 3 songs · 1 already there"). */
data class AddResult(val added: Int, val alreadyThere: Int)

/**
 * The user's playlists, in `playlists.json` ([FILE_NAME]) under the app's files folder ([JsonFileStore]: schema version, atomic
 * writes, an unreadable file kept aside). Every edit bumps the playlist's modified time.
 *
 * Each call is one edit and returns once it is in memory; the file is written right after, bursts as one write.
 */
class PlaylistStore(
    file: File,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
) {
    private val store = JsonFileStore(file, PlaylistsFile.serializer(), SCHEMA_VERSION, ::PlaylistsFile, scope, io)

    /** The playlists in custom order; null until the file has been read. */
    val playlists: StateFlow<List<Playlist>?> = store.value.map { it?.playlists }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The file is from a newer version of the app: shown, never written. */
    val readOnly: StateFlow<Boolean> = store.readOnly

    /** Reads the file if it has not been read yet. */
    suspend fun load(): List<Playlist> = store.load().playlists

    /** The playlist [id], as it stands. */
    suspend fun get(id: String): Playlist? = load().firstOrNull { it.id == id }

    /**
     * A new playlist named [title] (trimmed), holding [songs]; added at the top of the custom order. [source]: the page of YouTube Music it
     * is saved from, and [cover] that page's picture. Its id; null if refused.
     */
    suspend fun create(title: String, songs: List<Song> = emptyList(), source: String? = null, cover: String? = null): String? {
        val now = clock()
        val id = ID_PREFIX + UUID.randomUUID().toString()
        val name = title.trim()
        if (name.isEmpty()) return null
        return store.edit { file ->
            val entries = ArrayList<PlaylistEntry>(songs.size)
            val used = HashSet<String>()
            for (song in songs) entries += PlaylistEntry(newEntryId(used), now, StoredSong.of(song))
            file.copy(playlists = listOf(Playlist(id, name, now, now, entries, source = source, cover = cover?.ifBlank { null })) + file.playlists) to id
        }
    }

    /** Compare against the preview under the edit lock. Never replace local edits or recreate a deleted list. */
    suspend fun importSpotify(spotifyId: String, title: String, previous: Playlist?, songs: List<Song>): Int? {
        if (songs.isEmpty() || title.isBlank() || !spotifyId.matches(Regex("liked|[a-zA-Z0-9]{22}"))) return null
        return store.edit { file ->
            val current = file.playlists.firstOrNull { it.spotifyId == spotifyId }
            if (current != previous || current?.rules != null) return@edit file to null
            val now = clock()
            val playlist = current ?: Playlist(ID_PREFIX + UUID.randomUUID(), title.trim(), now, now, spotifyId = spotifyId)
            val have = playlist.entries.mapTo(HashSet()) { it.song.key }
            val used = playlist.entries.mapTo(HashSet()) { it.entryId }
            val added = songs.filter { have.add(it.storeKey) }.map { PlaylistEntry(newEntryId(used), now, StoredSong.of(it)) }
            if (added.isEmpty()) return@edit file to 0
            val changed = playlist.copy(entries = playlist.entries + added, modified = now)
            val updated = if (current == null) listOf(changed) + file.playlists
                else file.playlists.map { if (it.id == current.id) changed else it }
            file.copy(playlists = updated) to added.size
        }
    }

    /** A new playlist named [title] that fills itself by [rules]: empty until the first [fill]. Its id; null if refused. */
    suspend fun createSmart(title: String, rules: SmartRules): String? {
        val now = clock()
        val id = ID_PREFIX + UUID.randomUUID().toString()
        val name = title.trim()
        if (name.isEmpty()) return null
        return store.edit { file -> file.copy(playlists = listOf(Playlist(id, name, now, now, rules = rules)) + file.playlists) to id }
    }

    /** Other rules for the playlist [id]; the listener's own cannot become one that fills itself. */
    suspend fun setRules(id: String, rules: SmartRules): Boolean = change(id) { if (it.rules == null || it.rules == rules) it else it.copy(rules = rules) }

    /**
     * What the rules of playlists come to now ([picked], by id). No edit of the listener's: their times stay. A song that was in keeps its
     * entry. Whether anything changed.
     */
    suspend fun fill(picked: Map<String, List<Song>>): Boolean = store.edit { file ->
        var changed = false
        val now = clock()
        val playlists = file.playlists.map { playlist ->
            val songs = picked[playlist.id]
            if (playlist.rules == null || songs == null) return@map playlist
            val kept = playlist.entries.associateBy { it.song.key }
            val used = playlist.entries.mapTo(HashSet()) { it.entryId }
            val entries = songs.distinctBy { it.storeKey }.map { song -> kept[song.storeKey] ?: PlaylistEntry(newEntryId(used), now, StoredSong.of(song)) }
            if (entries.map { it.entryId } == playlist.entries.map { it.entryId }) return@map playlist
            changed = true
            playlist.copy(entries = entries)
        }
        (if (changed) file.copy(playlists = playlists) else file) to changed
    } ?: false

    suspend fun rename(id: String, title: String): Boolean {
        val name = title.trim()
        if (name.isEmpty()) return false
        return change(id) { it.copy(title = name) }
    }

    /** Deletes the playlists [ids]; returns them with their places, for [restore] (Undo). */
    suspend fun delete(ids: Collection<String>): List<IndexedValue<Playlist>> = store.edit { file ->
        val removed = file.playlists.withIndex().filter { it.value.id in ids }
        if (removed.isEmpty()) file to emptyList() else file.copy(playlists = file.playlists.filterNot { it.id in ids }) to removed
    } ?: emptyList()

    /** Puts deleted playlists back where they were. */
    suspend fun restore(removed: List<IndexedValue<Playlist>>) {
        if (removed.isEmpty()) return
        store.update { file ->
            val list = file.playlists.filterNot { kept -> removed.any { it.value.id == kept.id } }.toMutableList()
            for ((index, playlist) in removed.sortedBy { it.index }) list.add(index.coerceIn(0, list.size), playlist)
            file.copy(playlists = list)
        }
    }

    /**
     * Adds [songs] at the end of playlist [id]. With [allowDuplicates] off (the setting's default), a song already there, or
     * listed twice in [songs], is counted as already there instead.
     */
    suspend fun add(id: String, songs: List<Song>, allowDuplicates: Boolean = false): AddResult = store.edit { file ->
        val index = file.playlists.indexOfFirst { it.id == id }
        if (index < 0 || songs.isEmpty()) return@edit file to AddResult(0, 0)
        val playlist = file.playlists[index]
        val now = clock()
        val have = playlist.entries.mapTo(HashSet()) { it.song.key }
        val used = playlist.entries.mapTo(HashSet()) { it.entryId }
        val added = ArrayList<PlaylistEntry>()
        var already = 0
        for (song in songs) {
            val stored = StoredSong.of(song)
            if (!allowDuplicates && !have.add(stored.key)) {
                already++
                continue
            }
            added += PlaylistEntry(newEntryId(used), now, stored)
        }
        if (added.isEmpty()) return@edit file to AddResult(0, already)
        val changed = playlist.copy(entries = playlist.entries + added, modified = now)
        file.copy(playlists = file.playlists.toMutableList().also { it[index] = changed }) to AddResult(added.size, already)
    } ?: AddResult(0, 0)

    /** Removes the entries [entryIds] (each one copy); returns them with their places, for [restoreEntries] (Undo). */
    suspend fun removeEntries(id: String, entryIds: Collection<String>): List<IndexedValue<PlaylistEntry>> {
        var removed: List<IndexedValue<PlaylistEntry>> = emptyList()
        change(id) { playlist ->
            removed = playlist.entries.withIndex().filter { it.value.entryId in entryIds }
            if (removed.isEmpty()) playlist else playlist.copy(entries = playlist.entries.filterNot { it.entryId in entryIds })
        }
        return removed
    }

    /** Removes one copy of [song] from playlist [id] (the first), keeping the rest in order. False when it is not there. */
    suspend fun removeSong(id: String, song: Song): Boolean {
        val key = song.storeKey
        val entry = get(id)?.entries?.firstOrNull { it.song.key == key } ?: return false
        return removeEntries(id, listOf(entry.entryId)).isNotEmpty()
    }

    /** Puts removed entries back where they were. */
    suspend fun restoreEntries(id: String, removed: List<IndexedValue<PlaylistEntry>>) {
        if (removed.isEmpty()) return
        change(id) { playlist ->
            val list = playlist.entries.filterNot { kept -> removed.any { it.value.entryId == kept.entryId } }.toMutableList()
            for ((index, entry) in removed.sortedBy { it.index }) list.add(index.coerceIn(0, list.size), entry)
            playlist.copy(entries = list)
        }
    }

    /** Moves the entry at [from] to [to]. */
    suspend fun move(id: String, from: Int, to: Int): Boolean = change(id) { playlist ->
        if (from !in playlist.entries.indices || to !in playlist.entries.indices || from == to) return@change playlist
        val list = playlist.entries.toMutableList()
        list.add(to, list.removeAt(from))
        playlist.copy(entries = list)
    }

    /**
     * Puts the entries in the order of [entryIds] (a drag dropped). Entries it does not name keep their order after the named ones;
     * names of entries that are gone are passed over.
     */
    suspend fun replaceOrder(id: String, entryIds: List<String>): Boolean = change(id) { playlist ->
        val byId = playlist.entries.associateBy { it.entryId }
        val named = entryIds.distinct().mapNotNull(byId::get)
        val rest = playlist.entries.filterNot { it.entryId in entryIds }
        val ordered = named + rest
        if (ordered == playlist.entries) playlist else playlist.copy(entries = ordered)
    }

    /** Puts the playlists in the order of [ids] (the Playlists tab's custom order); others follow in their order. */
    suspend fun reorder(ids: List<String>) {
        store.update { file ->
            val byId = file.playlists.associateBy { it.id }
            val ordered = ids.distinct().mapNotNull(byId::get) + file.playlists.filterNot { it.id in ids }
            if (ordered == file.playlists) file else file.copy(playlists = ordered)
        }
    }

    /**
     * Keeps every entry [library] finds under another URI (MediaStore renumbered it, the file moved, a backup came from another
     * phone) under the URI it has now, so "no duplicates" and the pages go by the song on the phone. Entries not found are left as
     * they are; no playlist's modified time changes. Whether anything changed.
     */
    suspend fun follow(library: LibraryState.Ready): Boolean = store.edit { file ->
        var changed = false
        val playlists = file.playlists.map { playlist ->
            var moved = false
            val entries = playlist.entries.map { entry ->
                val found = library.resolve(entry.song)
                if (found != null && found.storeKey != entry.song.key) {
                    moved = true
                    entry.copy(song = StoredSong.of(found))
                } else {
                    entry
                }
            }
            if (moved) {
                changed = true
                playlist.copy(entries = entries)
            } else {
                playlist
            }
        }
        (if (changed) file.copy(playlists = playlists) else file) to changed
    } ?: false

    /** Everything, for a backup. */
    suspend fun export(): PlaylistsFile = store.load()

    /** Replaces everything with [file] (a restore) and writes it before returning. */
    suspend fun import(file: PlaylistsFile): Boolean = store.replace(file)

    /** Waits until every edit is on disk. */
    suspend fun flush(): Boolean = store.flush()

    /** Applies [transform] to playlist [id], bumping its modified time if it changed. False when there is no such playlist. */
    private suspend fun change(id: String, transform: (Playlist) -> Playlist): Boolean = store.edit { file ->
        val index = file.playlists.indexOfFirst { it.id == id }
        if (index < 0) return@edit file to false
        val before = file.playlists[index]
        val after = transform(before)
        if (after == before) return@edit file to true
        file.copy(playlists = file.playlists.toMutableList().also { it[index] = after.copy(modified = clock()) }) to true
    } ?: false

    /** An entry id not in [used] (and adds it there): [ENTRY_ID_LENGTH] letters and digits. */
    private fun newEntryId(used: MutableSet<String>): String {
        while (true) {
            val id = String(CharArray(ENTRY_ID_LENGTH) { ENTRY_ALPHABET[random.nextInt(ENTRY_ALPHABET.length)] })
            if (used.add(id)) return id
        }
    }

    companion object {
        const val FILE_NAME = "playlists.json"
        const val SCHEMA_VERSION = 1
        const val ID_PREFIX = "pl_"
        const val ENTRY_ID_LENGTH = 8
        private const val ENTRY_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

        /** A name for a new playlist: "[base] 1", or the next number no playlist in [titles] has. */
        fun nextDefaultName(titles: Collection<String>, base: String): String {
            val taken = titles.mapNotNullTo(HashSet()) { title ->
                title.removePrefix("$base ").takeIf { it != title }?.toIntOrNull()
            }
            var n = 1
            while (n in taken) n++
            return "$base $n"
        }
    }
}
