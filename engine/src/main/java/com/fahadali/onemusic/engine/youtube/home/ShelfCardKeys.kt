package com.fahadali.onemusic.engine.youtube.home

import com.fahadali.onemusic.engine.youtube.model.ShelfItem

/**
 * One key per card in a shelf, unique however the cards repeat: `card:` and the browse id, else the video id, else the title,
 * with `#2`, `#3`… on a repeat. Two cards can share a browse id (a shelf that lists one twice) or, with none, a title, and a list
 * keyed by these (stable ids, diffs, saved scroll) needs every key once. The prefix keeps a card's key apart from a row's own keys.
 */
fun shelfCardKeys(items: List<ShelfItem>): List<String> {
    val seen = HashMap<String, Int>()
    return items.map { item ->
        val base = "card:" + (item.browseId ?: item.videoId ?: item.title)
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        if (count == 1) base else "$base#$count"
    }
}
