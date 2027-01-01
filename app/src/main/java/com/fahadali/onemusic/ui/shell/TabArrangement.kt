package com.fahadali.onemusic.ui.shell

/**
 * The tabs in the user's order ([order], every tab exactly once) and which of them are off ([hidden]). At least one tab is always on.
 * Built from the two stored lists by [resolve]; [storedOrder] and [storedHidden] are what goes back into the settings.
 */
data class TabArrangement(val order: List<MainTab>, val hidden: Set<MainTab>) {

    init {
        require(order.toSet() == MainTab.entries.toSet() && order.size == MainTab.entries.size) { "order must hold every tab once" }
        require(order.any { it !in hidden }) { "at least one tab must be on" }
    }

    /** The tabs the main screen shows, in order. Never empty. */
    val visible: List<MainTab> get() = order.filter { it !in hidden }

    fun isOn(tab: MainTab) = tab !in hidden

    /** Whether [tab] is the only tab still on, which cannot be turned off. */
    fun isLastOn(tab: MainTab) = visible == listOf(tab)

    /** [tab] turned on or off. Turning off the last tab that is on changes nothing. */
    fun withTab(tab: MainTab, on: Boolean): TabArrangement = when {
        on -> copy(hidden = hidden - tab)
        isLastOn(tab) -> this
        else -> copy(hidden = hidden + tab)
    }

    /** The tab at [from] moved to [to] (both positions in [order]). */
    fun moved(from: Int, to: Int): TabArrangement {
        if (from == to || from !in order.indices || to !in order.indices) return this
        val list = order.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(order = list)
    }

    val storedOrder: List<String> get() = order.map { it.id }
    val storedHidden: List<String> get() = order.filter { it in hidden }.map { it.id }

    companion object {
        val DEFAULT = resolve(emptyList(), emptyList())

        /**
         * The arrangement for the stored lists. Unknown ids (a tab that no longer exists) are skipped. A tab the stored order does not
         * name is new to this install: it goes where it sits in the default order, after the tab before it there, and is on only if
         * it is [MainTab.visibleByDefault]. If every tab ends up off, the first one in the order is turned on.
         */
        fun resolve(storedOrder: List<String>, storedHidden: List<String>): TabArrangement {
            val known = storedOrder.mapNotNull { MainTab.byId(it) }.distinct()
            val order = known.toMutableList()
            val hidden = storedHidden.mapNotNull { MainTab.byId(it) }.toMutableSet()
            for ((index, tab) in MainTab.defaultOrder.withIndex()) {
                if (tab in order) continue
                val before = MainTab.defaultOrder.subList(0, index).lastOrNull { it in order }
                order.add(if (before == null) 0 else order.indexOf(before) + 1, tab)
                if (!tab.visibleByDefault) hidden += tab
            }
            if (order.all { it in hidden }) hidden -= order.first()
            return TabArrangement(order, hidden)
        }
    }
}
