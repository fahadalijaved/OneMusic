package com.fahadali.onemusic.engine.youtube.library

import com.fahadali.onemusic.engine.youtube.model.HomeShelf

/** How the library's shelves are put in order for the screens. */
object LibraryShelves {
    /**
     * [shelves] with the cards named in [pinned] (browse ids, in the order pinned) leading their shelf, and every other card in
     * the order YouTube sent. A pinned id no shelf holds is ignored; with nothing pinned, the shelves are returned as they are.
     */
    fun order(shelves: List<HomeShelf>, pinned: List<String>): List<HomeShelf> {
        if (pinned.isEmpty()) return shelves
        return shelves.map { shelf ->
            val byId = shelf.items.filter { it.browseId != null }.associateBy { it.browseId }
            val lead = pinned.mapNotNull { byId[it] }.distinct()
            if (lead.isEmpty()) {
                shelf
            } else {
                val leading = lead.toSet()
                shelf.copy(items = lead + shelf.items.filterNot { it in leading })
            }
        }
    }
}
