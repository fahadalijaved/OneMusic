package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Collator
import java.util.Locale

/** What a [LibraryGroup] gathers. */
enum class GroupKind(val word: String) {
    ALBUM("album"),
    ARTIST("artist"),
    FOLDER("folder"),
    GENRE("genre"),
    COMPOSER("composer"),
}

/**
 * An album, an artist, a folder, a genre or a composer of the songs on this phone: what a row of its tab stands for and what a detail page shows. It holds the ids of its songs ([Song.videoId]), in the order its page lists them, not the songs.
 *
 * [key] names it for as long as its songs keep their tags and places ([LibraryGroups.key]); it is what a page is opened by and what
 * a queue played from it names as its source.
 */
data class LibraryGroup(
    val key: String,
    val kind: GroupKind,
    val title: String,
    /** An album's artist; a folder's path as a person reads it ("/Music/Rock"); null for the others. */
    val subtitle: String?,
    /** The cover: an album's first track's, an artist's first album's, a folder's first song's. */
    val artUri: String?,
    val songIds: List<String>,
    /** An album's newest year among its tracks; null when none says. */
    val year: Int? = null,
    val durationMs: Long = 0L,
    /** An artist's number of albums; 0 for the others. */
    val albumCount: Int = 0,
    /** The newest date added (seconds) among its songs, for the Date added sort. */
    val dateAddedSeconds: Long = 0L,
    /** A folder's full path; null for the others. */
    val path: String? = null,
    /**
     * An album or artist saved on the signed-in YouTube Music account, listed among the phone's own: its page's browse id there. It has
     * no songs here ([songIds] is empty) and opens its YouTube Music page. Null for a group of the phone's songs.
     */
    val online: String? = null,
) {
    val songCount: Int get() = songIds.size
}

/**
 * How the songs on this phone group into albums, artists, folders, genres and composers, and how a group's key is written and read back.
 *
 * - An album is its name together with its album artist (the track's lead artist when the file names no album artist), so two
 *   albums called "Greatest Hits" stay two, and one album MediaStore split by folder stays one. Songs with no album tag are in no
 *   album: they are the Tracks tab's.
 * - An artist is a song's lead artist ([ArtistCredit.primary]): "A feat. B" is A's.
 * - A folder is the directory a file is in. A song with no path is in none.
 * - A genre is what the file's own tag says ([genresOf]); a tag may name several, and a song is then in each. A song with none is in none.
 * - A composer likewise ([composersOf]).
 *
 * Keys are `lib:<kind>:<part>[:<part>]`, each part URL-encoded, so names holding `:` read back whole. An album's and an artist's
 * parts (and a genre's and a composer's) are in lower case: "ABBA" and "Abba" are one artist.
 */
object LibraryGroups {

    const val PREFIX = "lib:"

    /** The key of the album [name] by [artist]. */
    fun albumKey(name: String, artist: String): String =
        key(GroupKind.ALBUM, name.lowercase(Locale.ROOT), artist.lowercase(Locale.ROOT))

    /** The key of [artist]. */
    fun artistKey(artist: String): String = key(GroupKind.ARTIST, artist.lowercase(Locale.ROOT))

    /** The key of the folder at [path]. */
    fun folderKey(path: String): String = key(GroupKind.FOLDER, LocalTracks.normalizedPath(path))

    /** The key of the genre [name]. */
    fun genreKey(name: String): String = key(GroupKind.GENRE, name.lowercase(Locale.ROOT))

    /** The key of the composer [name]. */
    fun composerKey(name: String): String = key(GroupKind.COMPOSER, name.lowercase(Locale.ROOT))

    private fun key(kind: GroupKind, vararg parts: String) =
        PREFIX + kind.word + parts.joinToString("") { ":" + URLEncoder.encode(it, "UTF-8") }

    /** A group key read back: its kind and parts. Null for anything that is not one. */
    data class Parsed(val kind: GroupKind, val parts: List<String>)

    fun parse(key: String?): Parsed? {
        if (key == null || !key.startsWith(PREFIX)) return null
        val pieces = key.removePrefix(PREFIX).split(':')
        val kind = GroupKind.entries.firstOrNull { it.word == pieces.first() } ?: return null
        val parts = pieces.drop(1).map { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() ?: return null }
        val expected = if (kind == GroupKind.ALBUM) 2 else 1
        if (parts.size != expected || parts.any { it.isEmpty() }) return null
        return Parsed(kind, parts)
    }

    /** What kind of group [key] names; null if it names none. */
    fun kindOf(key: String?): GroupKind? = parse(key)?.kind

    /** The album [song] is in, as a key; null when its file names no album. */
    fun albumKeyOf(song: Song): String? {
        val name = song.albumName ?: return null
        return albumKey(name, albumArtistOf(song))
    }

    /** Who an album is by: the album artist tag, else the track's lead artist. */
    fun albumArtistOf(song: Song): String = song.albumArtist ?: ArtistCredit.primary(song.artist) ?: song.artist

    /** Who [song] is filed under in the Artists tab. */
    fun artistOf(song: Song): String = ArtistCredit.primary(song.artist) ?: song.artist

    /** The directory [song]'s file is in, or null when its path is not known. */
    fun directoryOf(song: Song): String? =
        song.localPath?.replace('\\', '/')?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }?.let(LocalTracks::normalizedPath)

    /** The genres [song]'s tag names: "Rock; Pop" is two. "Hip-Hop/Rap" is one, as the shops that sell it write it. */
    fun genresOf(song: Song): List<String> =
        names(song.genre?.split(';', '\u0000'))

    /** The composers [song]'s tag names: "Lennon, McCartney" and "Lennon/McCartney" are two; "Sammy Davis, Jr." is one. */
    fun composersOf(song: Song): List<String> = names(song.composer?.split(COMPOSER_BREAK))

    private fun names(parts: List<String>?): List<String> =
        parts?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinctBy { it.lowercase(Locale.ROOT) }.orEmpty()

    private val COMPOSER_BREAK = Regex("[;/\\x00]|,(?!\\s*(?:Jr|Sr|II|III|IV)\\b)", RegexOption.IGNORE_CASE)

    /** The songs of [songs] the group [key] names, in the order its page lists them. [songs] come in the library's (title) order. */
    fun songsOf(key: String, songs: List<Song>): List<Song> {
        val parsed = parse(key) ?: return emptyList()
        return when (parsed.kind) {
            GroupKind.ALBUM -> songs.filter { albumKeyOf(it) == key }.sortedForAlbum()
            GroupKind.ARTIST -> songs.filter { artistOf(it).lowercase(Locale.ROOT) == parsed.parts[0] }
            GroupKind.FOLDER -> songs.filter { directoryOf(it) == parsed.parts[0] }
            GroupKind.GENRE -> songs.filter { song -> genresOf(song).any { it.lowercase(Locale.ROOT) == parsed.parts[0] } }
            GroupKind.COMPOSER -> songs.filter { song -> composersOf(song).any { it.lowercase(Locale.ROOT) == parsed.parts[0] } }
        }
    }

    /** The group [key] names, rebuilt from [songs]; null when it names none or none of [songs] is in it. */
    fun groupOf(key: String, songs: List<Song>, locale: Locale = Locale.getDefault()): LibraryGroup? {
        val parsed = parse(key) ?: return null
        val members = songsOf(key, songs).takeIf { it.isNotEmpty() } ?: return null
        return when (parsed.kind) {
            GroupKind.ALBUM -> album(key, members)
            GroupKind.ARTIST -> {
                val albums = albumsOf(members, locale)
                artist(key, members, albums)
            }
            GroupKind.FOLDER -> folder(key, parsed.parts[0], members)
            GroupKind.GENRE -> named(key, parsed.kind, genresOf(members.first()).first { it.lowercase(Locale.ROOT) == parsed.parts[0] }, members)
            GroupKind.COMPOSER -> named(key, parsed.kind, composersOf(members.first()).first { it.lowercase(Locale.ROOT) == parsed.parts[0] }, members)
        }
    }

    /** The Albums tab's groups, by name. [songs] come in the library's (title) order. */
    fun albumsOf(songs: List<Song>, locale: Locale = Locale.getDefault()): List<LibraryGroup> {
        val byKey = LinkedHashMap<String, MutableList<Song>>()
        for (song in songs) {
            val key = albumKeyOf(song) ?: continue
            byKey.getOrPut(key, ::ArrayList) += song
        }
        val collator = collator(locale)
        return byKey.map { (key, members) -> album(key, members.sortedForAlbum()) }.sortedWith { a, b -> collator.compare(a.title, b.title) }
    }

    /** The Artists tab's groups, by name, each with its albums counted and its first album's cover. */
    fun artistsOf(songs: List<Song>, albums: List<LibraryGroup>, locale: Locale = Locale.getDefault()): List<LibraryGroup> {
        val byKey = LinkedHashMap<String, MutableList<Song>>()
        for (song in songs) byKey.getOrPut(artistKey(artistOf(song)), ::ArrayList) += song
        val albumsByKey = albums.associateBy { it.key }
        val collator = collator(locale)
        return byKey.map { (key, members) ->
            val own = members.mapNotNullTo(LinkedHashSet()) { albumKeyOf(it) }.mapNotNull { albumsByKey[it] }
            artist(key, members, own.sortedWith { a, b -> collator.compare(a.title, b.title) })
        }.sortedWith { a, b -> collator.compare(a.title, b.title) }
    }

    /** The Folders tab's groups, by name and then path. Songs with no path are in none. */
    fun foldersOf(songs: List<Song>, locale: Locale = Locale.getDefault()): List<LibraryGroup> {
        val byPath = LinkedHashMap<String, MutableList<Song>>()
        for (song in songs) {
            val directory = directoryOf(song) ?: continue
            byPath.getOrPut(directory, ::ArrayList) += song
        }
        val collator = collator(locale)
        return byPath.map { (path, members) -> folder(folderKey(path), path, members) }
            .sortedWith { a, b -> collator.compare(a.title, b.title).takeIf { it != 0 } ?: a.path.orEmpty().compareTo(b.path.orEmpty()) }
    }

    /** The Genres tab's groups, by name. */
    fun genresOf(songs: List<Song>, locale: Locale = Locale.getDefault()): List<LibraryGroup> =
        byName(songs, locale, GroupKind.GENRE, ::genreKey) { genresOf(it) }

    /** The Composers tab's groups, by name. */
    fun composersOf(songs: List<Song>, locale: Locale = Locale.getDefault()): List<LibraryGroup> =
        byName(songs, locale, GroupKind.COMPOSER, ::composerKey) { composersOf(it) }

    /** A group for every name the songs' tags have in one field, each song in all of those it names. */
    private fun byName(songs: List<Song>, locale: Locale, kind: GroupKind, key: (String) -> String, namesOf: (Song) -> List<String>): List<LibraryGroup> {
        val byName = LinkedHashMap<String, Pair<String, MutableList<Song>>>()
        for (song in songs) for (name in namesOf(song)) byName.getOrPut(name.lowercase(Locale.ROOT)) { name to ArrayList() }.second += song
        val collator = collator(locale)
        return byName.values.map { (name, members) -> named(key(name), kind, name, members) }.sortedWith { a, b -> collator.compare(a.title, b.title) }
    }

    /**
     * The folders of [folders] shown inside the folder at [path]: those below it with no other listed folder between (a folder
     * page lists them before its own songs).
     */
    fun childFolders(path: String, folders: List<LibraryGroup>): List<LibraryGroup> {
        val parent = LocalTracks.normalizedPath(path)
        val below = folders.filter { it.path != null && it.path.startsWith("$parent/") }
        return below.filter { child ->
            below.none { other -> other !== child && child.path!!.startsWith(other.path + "/") }
        }
    }

    /**
     * [folders] as a tree: every folder with songs, and every one that only holds several of those ("Music" with a folder for each
     * artist in it), each counting all the songs below it. The storage itself is not a folder of the tree.
     */
    fun folderTree(folders: List<LibraryGroup>, locale: Locale = Locale.getDefault()): List<LibraryGroup> {
        val byPath = LinkedHashMap<String, LibraryGroup>()
        for (folder in folders) folder.path?.let { byPath[it] = folder }
        // The folders right inside each, on the way to a folder with songs.
        val inside = HashMap<String, MutableSet<String>>()
        for (path in byPath.keys) {
            val root = storageOf(path)
            var at = path
            while (at != root && at.isNotEmpty()) {
                val parent = at.substringBeforeLast('/', "")
                if (inside.getOrPut(parent, ::LinkedHashSet).add(at).not()) break
                at = parent
            }
        }
        val holders = inside.filter { (path, children) -> children.size > 1 && path !in byPath && path.isNotEmpty() && path != storageOf(path) }.keys
        val collator = collator(locale)
        return (byPath.keys + holders).map { path ->
            val below = byPath.values.filter { it.path == path || it.path!!.startsWith("$path/") && path != storageOf(path) }
            LibraryGroup(
                key = folderKey(path),
                kind = GroupKind.FOLDER,
                title = path.substringAfterLast('/').ifBlank { path },
                subtitle = readablePath(path),
                artUri = below.firstNotNullOfOrNull { it.artUri },
                songIds = below.flatMap { it.songIds },
                durationMs = below.sumOf { it.durationMs },
                dateAddedSeconds = below.maxOf { it.dateAddedSeconds },
                path = path,
            )
        }.sortedWith { a, b -> collator.compare(a.title, b.title).takeIf { it != 0 } ?: a.path.orEmpty().compareTo(b.path.orEmpty()) }
    }

    /** The folders of a [tree] that lie in no other of it. */
    fun topFolders(tree: List<LibraryGroup>): List<LibraryGroup> =
        tree.filter { folder -> tree.none { it !== folder && it.path != storageOf(it.path!!) && folder.path!!.startsWith(it.path + "/") } }

    /** The phone's storage or the memory card [path] is on. */
    private fun storageOf(path: String): String = when {
        path == EMULATED || path.startsWith("$EMULATED/") -> EMULATED
        path.startsWith("/storage/") -> path.split('/').take(3).joinToString("/")
        else -> ""
    }

    private const val EMULATED = "/storage/emulated/0"

    /**
     * `/storage/emulated/0/Music/Rock` as `/Music/Rock`: the phone's own storage is where nearly everything is and reads as noise.
     * A memory card keeps its name (`1A2B-3C4D/Music`), which is what tells its folders apart.
     */
    fun readablePath(path: String): String = when {
        path == "/storage/emulated/0" -> "/"
        path.startsWith("/storage/emulated/0/") -> path.removePrefix("/storage/emulated/0")
        path.startsWith("/storage/") -> path.removePrefix("/storage/")
        else -> path
    }

    private fun album(key: String, ordered: List<Song>): LibraryGroup {
        val first = ordered.first()
        return LibraryGroup(
            key = key,
            kind = GroupKind.ALBUM,
            title = first.albumName ?: first.title,
            subtitle = albumArtistOf(first),
            artUri = first.thumbnailUrl,
            songIds = ordered.map { it.videoId },
            year = ordered.mapNotNull { it.year }.maxOrNull(),
            durationMs = ordered.sumOf { it.durationMillis() },
            dateAddedSeconds = ordered.maxOf { it.localDateAddedSeconds ?: 0L },
        )
    }

    private fun artist(key: String, members: List<Song>, albums: List<LibraryGroup>) = LibraryGroup(
        key = key,
        kind = GroupKind.ARTIST,
        title = artistOf(members.first()),
        subtitle = null,
        artUri = albums.firstNotNullOfOrNull { it.artUri },
        songIds = members.map { it.videoId },
        durationMs = members.sumOf { it.durationMillis() },
        albumCount = albums.size,
        dateAddedSeconds = members.maxOf { it.localDateAddedSeconds ?: 0L },
    )

    private fun folder(key: String, path: String, members: List<Song>) = LibraryGroup(
        key = key,
        kind = GroupKind.FOLDER,
        title = path.substringAfterLast('/').ifBlank { path },
        subtitle = readablePath(path),
        artUri = members.firstNotNullOfOrNull { it.thumbnailUrl },
        songIds = members.map { it.videoId },
        durationMs = members.sumOf { it.durationMillis() },
        dateAddedSeconds = members.maxOf { it.localDateAddedSeconds ?: 0L },
        path = path,
    )

    /** A genre or a composer. */
    private fun named(key: String, kind: GroupKind, name: String, members: List<Song>) = LibraryGroup(
        key = key,
        kind = kind,
        title = name,
        subtitle = null,
        artUri = members.firstNotNullOfOrNull { it.thumbnailUrl },
        songIds = members.map { it.videoId },
        durationMs = members.sumOf { it.durationMillis() },
        dateAddedSeconds = members.maxOf { it.localDateAddedSeconds ?: 0L },
    )

    private fun collator(locale: Locale) = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
}

/**
 * One album's running order: by disc, then by the file's own track number; songs whose tags give no number come after those that
 * do, in the order they came. With no numbers at all the order stays as it came (the library's, by title).
 */
fun List<Song>.sortedForAlbum(): List<Song> {
    if (none { it.trackNumber != null }) return this
    return sortedWith(
        compareBy<Song> { if (it.trackNumber == null) 1 else 0 }
            .thenBy { if (it.trackNumber == null) 0 else it.discNumber ?: 1 }
            .thenBy { it.trackNumber ?: 0 },
    )
}

/** The discs an album's songs are on, in order, when there is more than one (a page shows "Disc 2" headers only then). */
fun List<Song>.discs(): List<Int> = mapNotNull { it.discNumber }.distinct().sorted().takeIf { it.size > 1 } ?: emptyList()
