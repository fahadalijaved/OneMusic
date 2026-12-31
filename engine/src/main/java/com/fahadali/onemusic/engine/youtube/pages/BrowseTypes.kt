package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType

/**
 * What a YouTube Music browse id opens, read off its prefix. Home and Explore cards do not say what they point at, and an artist
 * fetched as an album yields only the few songs on its landing page, so the id's own kind decides which loader a page uses.
 *
 * `UC…` is an artist's channel; `MPREb…` an album, and `OLAK…` (with or without the `VL` page prefix) the playlist behind one;
 * any other `VL…` or `PL…` a playlist. Anything else is [fallback].
 */
fun browseTypeOf(browseId: String, fallback: BrowseType = BrowseType.OTHER): BrowseType = when {
    browseId.startsWith("UC") -> BrowseType.ARTIST
    browseId.startsWith("MPREb") || browseId.startsWith("VLOLAK") || browseId.startsWith("OLAK") -> BrowseType.ALBUM
    browseId.startsWith("VL") || browseId.startsWith("PL") -> BrowseType.PLAYLIST
    else -> fallback
}
